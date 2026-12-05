import { describe, expect, it } from 'vitest';
import type { Block } from '../../domain/document/block';
import { withoutHash } from '../../domain/document/block';
import type { AgentDocument } from '../../domain/document/document';
import type { InputTraceBatch } from '../../domain/statistics/statistics';
import { document, paragraph, stored } from '../../test-support/fixtures';
import type { Clock } from '../shared/ports/Clock';
import { StaleDocumentError } from './ports/DocumentGateway';
import { ApiError } from '../shared/ports/errors';
import type { DocumentGateway, MetaPatch, SavedContent, SaveContentResult } from './ports/DocumentGateway';
import type { ServerMerge } from './editorSession';
import { DocumentEditorSession } from './editorSession';

const clock: Clock = { now: () => new Date('2026-10-18T10:00:00Z') };

class FakeDocumentServer implements Partial<DocumentGateway> {
  doc: AgentDocument;
  failNext = false;
  /** 서버가 받아들인 메타데이터 쓰기의 입력 기록을 서버 통계가 세는 방식대로 모은다. */
  traces: InputTraceBatch[] = [];

  constructor(doc: AgentDocument) {
    this.doc = doc;
  }

  /** 에이전트 편집이 먼저 서버에 반영된 상황을 흉내 낸다. */
  agentWrites(change: Omit<Partial<AgentDocument>, 'blocks'> & { blocks?: Block[] }): void {
    const blocks = change.blocks ?? this.doc.blocks.map(withoutHash);
    this.doc = {
      ...this.doc,
      ...change,
      version: this.doc.version + 1,
      revision: this.doc.revision + 1,
      blocks: blocks.map((block) => stored(block)),
    };
  }

  get = (): Promise<AgentDocument> => Promise.resolve(this.doc);

  saveContent = (_id: string, baseVersion: number, blocks: readonly Block[]): Promise<SaveContentResult> => {
    if (this.failNext) {
      this.failNext = false;
      return Promise.reject(new ApiError('network', 0, 'offline'));
    }
    if (baseVersion !== this.doc.version)
      return Promise.resolve({
        kind: 'conflict',
        currentVersion: this.doc.version,
        currentDocument: this.doc,
      });
    this.doc = { ...this.doc, version: this.doc.version + 1, blocks: blocks.map((block) => stored(block)) };
    return Promise.resolve({
      kind: 'saved',
      version: this.doc.version,
      revision: this.doc.revision,
      blocks: this.doc.blocks,
    });
  };

  /** 버전이 뒤처진 메타데이터 변경은 기준 리비전 이후 같은 필드가 바뀌었을 때만 충돌한다. */
  patch = (
    _id: string,
    baseVersion: number,
    patch: MetaPatch,
    trace?: InputTraceBatch,
  ): Promise<AgentDocument> => {
    if (baseVersion !== this.doc.version) {
      return Promise.reject(new StaleDocumentError(this.doc.version, this.doc));
    }
    this.doc = { ...this.doc, ...patch, version: this.doc.version + 1 };
    if (trace !== undefined) this.traces.push(trace);
    return Promise.resolve(this.doc);
  };

  finalize = (_id: string, baseVersion: number): Promise<SavedContent> => {
    if (baseVersion === this.doc.version) this.doc = { ...this.doc, revision: this.doc.revision + 1 };
    return Promise.resolve({
      kind: 'saved',
      version: this.doc.version,
      revision: this.doc.revision,
      blocks: this.doc.blocks,
    });
  };
}

function open(server: FakeDocumentServer): DocumentEditorSession {
  return new DocumentEditorSession(server as unknown as DocumentGateway, clock, server.doc);
}

const A = 'aaaaaaaaaa';
const B = 'bbbbbbbbbb';

describe('DocumentEditorSession', () => {
  it('includes input inside the debounce window when a delayed 409 arrives', async () => {
    const server = new FakeDocumentServer(
      document({ version: 3, revision: 3, blocks: [stored(paragraph(A, 'A0')), stored(paragraph(B, 'B0'))] }),
    );
    let complete: (value: SaveContentResult) => void = () => {
      throw new Error('not initialized');
    };
    const delayed = new Promise<SaveContentResult>((resolve) => {
      complete = resolve;
    });
    const responses = [delayed];
    const save = server.saveContent;
    server.saveContent = (id, version, blocks) => responses.shift() ?? save(id, version, blocks);
    const session = open(server);
    const saving = session.saveContent([paragraph(A, 'A1'), paragraph(B, 'B0')]);
    await Promise.resolve();
    session.markEdited([paragraph(A, 'A1'), paragraph(B, 'B1')]);
    server.agentWrites({ blocks: [paragraph(A, 'A0'), paragraph(B, 'B2')] });
    complete({ kind: 'conflict', currentVersion: server.doc.version, currentDocument: server.doc });
    expect(await saving).toBe('conflict');
    expect(session.getState().conflicts.map((item) => item.blockId)).toEqual([B]);
    expect(session.currentBlocks()).toEqual([paragraph(A, 'A1'), paragraph(B, 'B1')]);
    expect(await session.saveContent(session.currentBlocks())).toBe('conflict');
    expect(server.doc.blocks.map(withoutHash)).toEqual([paragraph(A, 'A0'), paragraph(B, 'B2')]);
  });

  it('an unedited tab never finalizes another tabs pending input', async () => {
    const server = new FakeDocumentServer(document({ version: 10, revision: 3 }));
    const idleTab = open(server);
    await server.saveContent(server.doc.id, 10, [paragraph(A, 'other tab')]);
    expect(idleTab.hasPendingRevision()).toBe(false);
    await idleTab.finalize();
    expect(server.doc).toMatchObject({ version: 11, revision: 3 });
  });

  it('binds finalization to this tabs successful version and leaves a newer edit pending', async () => {
    const server = new FakeDocumentServer(document({ version: 10, revision: 3 }));
    const session = open(server);
    await session.saveContent([paragraph(A, 'this tab')]);
    await server.saveContent(server.doc.id, 11, [paragraph(A, 'newer tab')]);
    await session.finalize();
    expect(server.doc).toMatchObject({ version: 12, revision: 3 });
    expect(server.doc.blocks.map(withoutHash)).toEqual([paragraph(A, 'newer tab')]);
  });

  it('finalizes only once after this tabs successful save', async () => {
    const server = new FakeDocumentServer(document({ version: 10, revision: 3 }));
    const session = open(server);
    await session.saveContent([paragraph(A, 'this tab')]);
    await session.finalize();
    await session.finalize();
    expect(server.doc).toMatchObject({ version: 11, revision: 4 });
    expect(session.hasPendingRevision()).toBe(false);
  });

  it('sends only the newest blocks when saves pile up and tracks the revision', async () => {
    const server = new FakeDocumentServer(document({ revision: 3, blocks: [stored(paragraph(A, 'hello'))] }));
    const session = open(server);
    void session.saveContent([paragraph(A, 'hello w')]);
    void session.saveContent([paragraph(A, 'hello wo')]);
    expect(await session.saveContent([paragraph(A, 'hello world')])).toBe('saved');
    expect(server.doc.blocks.map(withoutHash)).toEqual([paragraph(A, 'hello world')]);
    expect(session.getState()).toMatchObject({ status: 'saved', revision: server.doc.revision });
  });

  it('does not create a revision when the content equals what the server has', async () => {
    const server = new FakeDocumentServer(document({ revision: 3, blocks: [stored(paragraph(A, 'hello'))] }));
    const session = open(server);
    await session.saveContent([paragraph(A, 'hello')]);
    expect(server.doc.revision).toBe(3);
    expect(session.getState().status).toBe('saved');
  });

  it('takes the path a move elsewhere gave the document and keeps unsent typing', async () => {
    const server = new FakeDocumentServer(
      document({ revision: 3, path: 'payments', blocks: [stored(paragraph(A, 'hello'))] }),
    );
    const session = open(server);
    server.agentWrites({ path: 'billing/payments' });
    session.markEdited();
    void session.saveContent([paragraph(A, 'hello there')]);

    await session.refreshMeta();
    await session.idle();

    expect(session.getState().meta.path).toBe('billing/payments');
    expect(server.doc.blocks.map(withoutHash)).toEqual([paragraph(A, 'hello there')]);
  });

  it('marks the document unsaved as soon as the user types', () => {
    const server = new FakeDocumentServer(document({ revision: 1 }));
    const session = open(server);
    session.markEdited();
    expect(session.getState().status).toBe('pending');
  });

  it("adopts the server's merge so the next save keeps the agent's change", async () => {
    const server = new FakeDocumentServer(
      document({ revision: 5, blocks: [stored(paragraph(A, 'one')), stored(paragraph(B, 'two'))] }),
    );
    const session = open(server);
    const merges: ServerMerge[] = [];
    session.onServerMerge((merge) => merges.push(merge));
    server.agentWrites({ blocks: [paragraph(A, 'one'), paragraph(B, 'two by agent')] });

    await session.saveContent([paragraph(A, 'one by me'), paragraph(B, 'two')]);
    expect(session.currentBlocks()).toEqual([paragraph(A, 'one by me'), paragraph(B, 'two by agent')]);
    expect(merges.map((merge) => merge.server)).toEqual([
      [paragraph(A, 'one'), paragraph(B, 'two by agent')],
    ]);

    await session.saveContent([paragraph(A, 'one by me again'), paragraph(B, 'two by agent')]);
    expect(server.doc.blocks.map(withoutHash)).toEqual([
      paragraph(A, 'one by me again'),
      paragraph(B, 'two by agent'),
    ]);
  });

  it('keeps my input on conflict, reports it and saves the merge of my picks', async () => {
    const server = new FakeDocumentServer(
      document({ revision: 3, blocks: [stored(paragraph(A, 'one')), stored(paragraph(B, 'two'))] }),
    );
    const session = open(server);
    server.agentWrites({ blocks: [paragraph(A, 'one by agent'), paragraph(B, 'two')] });

    expect(await session.saveContent([paragraph(A, 'one by me'), paragraph(B, 'two by me')])).toBe(
      'conflict',
    );
    expect(session.getState().conflicts.map((conflict) => conflict.blockId)).toEqual([A]);
    expect(session.currentBlocks()).toEqual([paragraph(A, 'one by me'), paragraph(B, 'two by me')]);

    const resolved = await session.resolveConflicts(new Map([[A, 'theirs' as const]]));
    expect(resolved).toEqual({
      blocks: [paragraph(A, 'one by agent'), paragraph(B, 'two by me')],
      outcome: 'saved',
    });
    expect(server.doc.blocks.map(withoutHash)).toEqual(resolved.blocks);
    expect(session.getState()).toMatchObject({
      status: 'saved',
      conflicts: [],
      revision: server.doc.revision,
    });
  });

  it('reports a failed save and succeeds when the same blocks are sent again', async () => {
    const server = new FakeDocumentServer(document({ revision: 1, blocks: [stored(paragraph(A, 'x'))] }));
    const session = open(server);
    server.failNext = true;
    expect(await session.saveContent([paragraph(A, 'y')])).toBe('error');
    expect(session.getState().errorMessage).toContain('서버에 연결할 수 없습니다');
    expect(await session.saveContent([paragraph(A, 'y')])).toBe('saved');
    expect(session.getState()).toMatchObject({ status: 'saved', errorMessage: null });
    expect(server.doc.blocks.map(withoutHash)).toEqual([paragraph(A, 'y')]);
  });

  it('saves metadata on a stale revision when nobody changed the same field', async () => {
    const server = new FakeDocumentServer(document({ revision: 1, title: 'Old' }));
    const session = open(server);
    server.agentWrites({ tags: ['agent'] });
    expect(await session.patchMeta({ title: 'New' })).toBe(true);
    expect(server.doc.title).toBe('New');
    expect(session.getState()).toMatchObject({ revision: server.doc.revision, errorMessage: null });
  });

  it('rolls the title back to the saved one when the server refuses the change', async () => {
    const server = new FakeDocumentServer(document({ revision: 1, title: 'Old' }));
    const session = open(server);
    server.agentWrites({ title: 'Agent title' });
    expect(await session.patchMeta({ title: 'Mine' })).toBe(false);
    expect(session.getState().meta.title).toBe('Old');
    expect(session.getState().errorMessage).not.toBeNull();
  });
  it('keeps the input base when metadata changes before delayed body input is submitted', async () => {
    const server = new FakeDocumentServer(document({ blocks: [stored(paragraph(A, 'old'))] }));
    const session = open(server);
    session.markEdited();
    server.agentWrites({ blocks: [paragraph(A, 'remote')] });
    expect(await session.patchMeta({ title: 'My title' })).toBe(true);
    expect(await session.saveContent([paragraph(A, 'local')])).toBe('conflict');
    expect(server.doc.blocks.map(withoutHash)).toEqual([paragraph(A, 'remote')]);
    expect(session.currentBlocks()).toEqual([paragraph(A, 'local')]);
  });

  it('rejects a concurrent change to tags instead of overwriting that field', async () => {
    const server = new FakeDocumentServer(document({ tags: ['old'] }));
    const session = open(server);
    server.agentWrites({ tags: ['remote'] });
    expect(await session.patchMeta({ tags: ['mine'] })).toBe(false);
    expect(server.doc.tags).toEqual(['remote']);
  });
  it('does not finalize while newer local input remains unsaved', async () => {
    const server = new FakeDocumentServer(document({ version: 10, revision: 3 }));
    const session = open(server);
    await session.saveContent([paragraph(A, 'saved body')]);
    session.markEdited();
    await session.finalize();
    expect(session.getState()).toMatchObject({ version: 11, revision: 3, status: 'pending' });
    expect(server.doc.blocks.map(withoutHash)).toEqual([paragraph(A, 'saved body')]);
  });
  it('offers the confirmed revision when a stream refresh beats manual finalization', async () => {
    const server = new FakeDocumentServer(document({ version: 3, revision: 2, status: 'draft' }));
    const session = open(server);
    expect(await session.patchMeta({ status: 'confirmed' })).toBe(true);
    await server.finalize(server.doc.id, server.doc.version);
    await session.refreshRemote();

    expect(session.getState().revisionNameSuggestion).toBe(3);
    expect(session.hasPendingRevision()).toBe(false);
    session.dismissRevisionNameSuggestion();
    await session.finalize();
    expect(session.getState().revisionNameSuggestion).toBeNull();
  });

  it.each(['unauthenticated', 'not_found'] as const)(
    'retains optimistic metadata and body on %s before a stream signal',
    async (code) => {
      const server = new FakeDocumentServer(document({ title: 'Saved', version: 1 }));
      const session = open(server);
      const failure = new ApiError(code, code === 'unauthenticated' ? 401 : 404, 'Unavailable');
      server.patch = () => Promise.reject(failure);
      server.get = () => Promise.reject(failure);
      const mine = [paragraph(A, 'unsaved body')];
      session.markEdited(mine);

      expect(await session.patchMeta({ title: 'Unsaved title' })).toBe(false);

      expect(session.getState()).toMatchObject({
        version: 1,
        status: 'error',
        meta: { title: 'Unsaved title' },
      });
      expect(session.isWritable()).toBe(false);
      expect(session.currentBlocks()).toEqual(mine);
    },
  );

  it('keeps ordinary missing-resource errors retryable when the open document still permits writes', async () => {
    const server = new FakeDocumentServer(document({ title: 'Saved', permission: 'edit' }));
    const session = open(server);
    const patch = server.patch;
    server.patch = () => Promise.reject(new ApiError('not_found', 404, 'Related resource missing'));

    expect(await session.patchMeta({ title: 'Retryable' })).toBe(false);
    expect(session.getState().meta.title).toBe('Saved');
    expect(session.isWritable()).toBe(true);
    server.patch = patch;
    expect(await session.flushMeta()).toBe(true);
    expect(server.doc.title).toBe('Retryable');
  });

  it('suggests a revision name only after a confirmed status change has a confirmed revision', async () => {
    const server = new FakeDocumentServer(document({ version: 3, revision: 2, status: 'draft' }));
    const session = open(server);
    expect(await session.patchMeta({ status: 'confirmed' })).toBe(true);
    expect(session.getState().revisionNameSuggestion).toBeNull();
    await session.finalize();
    expect(session.getState().revisionNameSuggestion).toBe(3);
    session.dismissRevisionNameSuggestion();
    expect(session.getState().revisionNameSuggestion).toBeNull();
  });
});

describe('remote refresh preserves debounce input', () => {
  it('merges untouched blocks while retaining body input inside the autosave delay', async () => {
    const server = new FakeDocumentServer(
      document({ blocks: [stored(paragraph(A, 'A0')), stored(paragraph(B, 'B0'))] }),
    );
    const session = open(server);
    session.markEdited([paragraph(A, 'mine'), paragraph(B, 'B0')]);
    server.agentWrites({ blocks: [paragraph(A, 'A0'), paragraph(B, 'remote')] });
    await session.refreshRemote();
    expect(session.currentBlocks()).toEqual([paragraph(A, 'mine'), paragraph(B, 'remote')]);
    expect(session.getState().status).toBe('pending');
    expect(server.doc.blocks.map(withoutHash)).toEqual([paragraph(A, 'A0'), paragraph(B, 'remote')]);
    expect(await session.saveContent(session.currentBlocks())).toBe('saved');
    expect(server.doc.blocks.map(withoutHash)).toEqual([paragraph(A, 'mine'), paragraph(B, 'remote')]);
  });

  it('does not retry an incompatible move until the author chooses an order', async () => {
    const a = paragraph(A, 'A');
    const b = paragraph(B, 'B');
    const c = paragraph('cccccccccc', 'C');
    const server = new FakeDocumentServer(document({ blocks: [stored(a), stored(b), stored(c)] }));
    const session = open(server);
    const mine = [b, a, c];
    const theirs = [a, c, b];
    server.agentWrites({ blocks: theirs });

    expect(await session.saveContent(mine)).toBe('conflict');
    expect(session.getState().orderConflict).toEqual(theirs);
    expect((await session.resolveConflicts(new Map())).outcome).toBe('conflict');
    expect(session.currentBlocks()).toEqual(mine);
    expect(server.doc.blocks.map(withoutHash)).toEqual(theirs);

    expect((await session.resolveConflicts(new Map(), 'mine')).outcome).toBe('saved');
    expect(server.doc.blocks.map(withoutHash)).toEqual(mine);
  });

  it('keeps a same-block conflict and its original choices across later signals', async () => {
    const server = new FakeDocumentServer(document({ blocks: [stored(paragraph(A, 'base'))] }));
    const session = open(server);
    session.markEdited([paragraph(A, 'mine')]);
    server.agentWrites({ blocks: [paragraph(A, 'remote')] });
    await session.refreshRemote();
    const conflict = session.getState();
    server.agentWrites({ blocks: [paragraph(A, 'later')] });
    await session.refreshRemote();
    expect(session.getState()).toEqual(conflict);
    expect(session.currentBlocks()).toEqual([paragraph(A, 'mine')]);
    expect(session.getState().conflicts[0]?.current).toEqual(paragraph(A, 'remote'));
  });

  it('reads the latest body input after an in-flight remote query completes', async () => {
    const server = new FakeDocumentServer(document({ blocks: [stored(paragraph(A, 'base'))] }));
    const session = open(server);
    server.agentWrites({ blocks: [paragraph(A, 'remote')] });
    let complete: (value: AgentDocument) => void = () => {
      throw new Error('not ready');
    };
    server.get = () =>
      new Promise((resolve) => {
        complete = resolve;
      });
    const refreshing = session.refreshRemote();
    await Promise.resolve();
    session.markEdited([paragraph(A, 'newest input')]);
    complete(server.doc);
    await refreshing;
    expect(session.getState().status).toBe('conflict');
    expect(session.currentBlocks()).toEqual([paragraph(A, 'newest input')]);
  });

  it('preserves the first title baseline across SSE during the 800ms debounce', async () => {
    const server = new FakeDocumentServer(document({ title: 'base' }));
    const session = open(server);
    session.markMetaEdited({ title: 'mine' });
    server.agentWrites({ title: 'remote' });
    await session.refreshRemote();
    expect(session.getState().meta.title).toBe('mine');
    expect(await session.patchMeta({ title: 'mine' })).toBe(false);
    expect(server.doc.title).toBe('remote');
    expect(session.getState().errorMessage).not.toBeNull();
  });

  it('safely retries title input when SSE changes another metadata field', async () => {
    const server = new FakeDocumentServer(document({ title: 'base' }));
    const session = open(server);
    session.markMetaEdited({ title: 'mine' });
    server.agentWrites({ tags: ['remote'] });
    await session.refreshRemote();
    expect(await session.patchMeta({ title: 'mine' })).toBe(true);
    expect(server.doc).toMatchObject({ title: 'mine', tags: ['remote'] });
  });

  it('ignores stale and different-document responses', async () => {
    const server = new FakeDocumentServer(document({ version: 10 }));
    const session = open(server);
    const initial = session.getState();
    server.get = () => Promise.resolve(document({ version: 9, title: 'stale' }));
    await session.refreshRemote();
    expect(session.getState()).toEqual(initial);
    server.get = () => Promise.resolve(document({ id: 'different', version: 20, title: 'wrong' }));
    await session.refreshRemote();
    expect(session.getState()).toEqual(initial);
  });

  it('merges a document its caller already read and drops one the session has moved past', async () => {
    const server = new FakeDocumentServer(document({ blocks: [stored(paragraph(A, 'base'))] }));
    const session = open(server);
    server.agentWrites({ blocks: [paragraph(A, 'remote')] });
    const read = server.doc;
    server.get = () =>
      Promise.reject(new ApiError('network', 0, 'a read document is merged without asking again'));
    await session.refreshRemote({ document: read, current: () => true });
    expect(session.currentBlocks()).toEqual([paragraph(A, 'remote')]);
    expect(session.getState()).toMatchObject({
      version: read.version,
      revision: read.revision,
      errorMessage: null,
    });

    await session.saveContent([paragraph(A, 'own')]);
    const unconfirmed = server.doc;
    await session.finalize();
    const confirmed = session.getState();
    expect(confirmed.revision).toBe(unconfirmed.revision + 1);
    await session.refreshRemote({ document: unconfirmed, current: () => true });
    await session.refreshRemote({ document: read, current: () => true });
    expect(session.getState()).toEqual(confirmed);
    expect(session.currentBlocks()).toEqual([paragraph(A, 'own')]);

    server.agentWrites({ blocks: [paragraph(A, 'later remote')] });
    await session.refreshRemote({ document: server.doc, current: () => false });
    expect(session.getState()).toEqual(confirmed);
    expect(session.currentBlocks()).toEqual([paragraph(A, 'own')]);
  });

  it('never makes a remote version eligible for this tabs finalization', async () => {
    const server = new FakeDocumentServer(document());
    const session = open(server);
    await session.saveContent([paragraph(A, 'own')]);
    server.agentWrites({ blocks: [paragraph(A, 'remote')] });
    await session.refreshRemote();
    const remote = server.doc;
    expect(session.hasPendingRevision()).toBe(false);
    await session.finalize();
    expect(server.doc).toEqual(remote);
  });
});

it('keeps newer metadata input and advances its baseline after an earlier own write succeeds', async () => {
  const server = new FakeDocumentServer(document({ title: 'base' }));
  const session = open(server);
  const patch = server.patch;
  let release: () => void = () => undefined;
  const delayed = new Promise<void>((resolve) => {
    release = resolve;
  });
  server.patch = async (...args) => {
    await delayed;
    return patch(...args);
  };
  session.markMetaEdited({ title: 'first input' });
  const saving = session.patchMeta({ title: 'first input' });
  await Promise.resolve();
  session.markMetaEdited({ title: 'later input' });
  release();
  expect(await saving).toBe(true);
  expect(session.getState().meta.title).toBe('later input');
  expect(await session.patchMeta({ title: 'later input' })).toBe(true);
  expect(server.doc.title).toBe('later input');
});

it.each([false, true])(
  'advances queued metadata baselines only for own success, external edit=%s',
  async (external) => {
    const server = new FakeDocumentServer(document({ title: 'A', version: 1, revision: 1 }));
    const session = open(server);
    const patch = server.patch;
    let release: () => void = () => undefined;
    const delayed = new Promise<void>((resolve) => {
      release = resolve;
    });
    server.patch = async (id, version, change) => {
      await delayed;
      const saved = await patch(id, version, change);
      if (external && change.title === 'B') server.agentWrites({ title: 'outside' });
      return saved;
    };
    session.markMetaEdited({ title: 'B' });
    const first = session.patchMeta({ title: 'B' });
    await Promise.resolve();
    session.markMetaEdited({ title: 'C' });
    const second = session.patchMeta({ title: 'C' });
    release();
    expect(await first).toBe(true);
    expect(await second).toBe(!external);
    expect(server.doc).toMatchObject({ title: external ? 'outside' : 'C', version: 3 });
    expect(session.getState().errorMessage === null).toBe(!external);
  },
);

describe('closing writes while edit permission changes', () => {
  const edited = () => [paragraph('aaaaaaaaaa', 'mine')];

  it('keeps typed content without sending it and sends it with the next save after reopening', async () => {
    const server = new FakeDocumentServer(document({ version: 1 }));
    const session = open(server);
    session.setWritable(false);

    expect(await session.saveContent(edited())).toBe('error');
    expect(server.doc.version).toBe(1);
    expect(session.getState().status).toBe('pending');
    expect(session.currentBlocks()).toEqual(edited());
    expect(await session.idle()).toBe('error');

    session.setWritable(true);
    expect(await session.saveContent(session.currentBlocks())).toBe('saved');
    expect(server.doc.blocks.map(withoutHash)).toEqual(edited());
  });

  it('keeps a title draft when its delayed request fails after writes close, then saves it once reopened', async () => {
    const server = new FakeDocumentServer(document({ title: 'A', version: 1 }));
    const session = open(server);
    const patch = server.patch;
    let refuse: () => void = () => undefined;
    server.patch = () =>
      new Promise<AgentDocument>((_resolve, reject) => {
        refuse = () => reject(new ApiError('forbidden', 403, 'no edit permission'));
      });
    session.markMetaEdited({ title: 'Draft' });
    const sending = session.patchMeta({ title: 'Draft' });
    await Promise.resolve();
    session.setWritable(false);
    refuse();

    expect(await sending).toBe(false);
    expect(session.getState().meta.title).toBe('Draft');
    expect(await session.flushMeta()).toBe(false);
    expect(server.doc.title).toBe('A');

    server.patch = patch;
    session.setWritable(true);
    expect(await session.flushMeta()).toBe(true);
    expect(server.doc.title).toBe('Draft');
  });

  it('does not resend a stale save once writes close while it is in flight', async () => {
    const server = new FakeDocumentServer(document({ version: 1 }));
    const session = open(server);
    const save = server.saveContent;
    let release: () => void = () => undefined;
    const delayed = new Promise<void>((resolve) => {
      release = resolve;
    });
    server.saveContent = async (...args) => {
      await delayed;
      return save(...args);
    };
    const saving = session.saveContent(edited());
    await Promise.resolve();
    server.agentWrites({ blocks: [paragraph('bbbbbbbbbb', 'agent')] });
    session.setWritable(false);
    release();

    expect(await saving).toBe('error');
    expect(server.doc.blocks.map(withoutHash)).toEqual([paragraph('bbbbbbbbbb', 'agent')]);
    expect(session.currentBlocks()).toEqual(edited());
  });

  it('does not retry a safe stale title save once writes closed while its first request waited', async () => {
    const server = new FakeDocumentServer(document({ title: 'A', version: 1 }));
    const session = open(server);
    const trace: InputTraceBatch = { batchId: 'title-batch', traces: [] };
    session.setInputBatches(() => ({ trace, accepted: () => undefined, unchanged: () => undefined }));
    const patch = server.patch;
    let answer: () => void = () => undefined;
    let first = true;
    server.patch = (...args) => {
      if (!first) return patch(...args);
      first = false;
      return new Promise<AgentDocument>((resolve, reject) => {
        answer = () => {
          patch(...args).then(resolve, reject);
        };
      });
    };
    server.agentWrites({ tags: ['agent'] });
    session.markMetaEdited({ title: 'Draft' });
    const sending = session.patchMeta({ title: 'Draft' });
    await Promise.resolve();
    session.setWritable(false);
    answer();

    expect(await sending).toBe(false);
    expect(session.getState()).toMatchObject({ version: 1, meta: { title: 'Draft' }, status: 'error' });
    expect(server.doc).toMatchObject({ title: 'A', tags: ['agent'], version: 2 });
    expect(server.traces).toEqual([]);

    session.setWritable(true);
    expect(await session.flushMeta()).toBe(true);
    expect(server.doc).toMatchObject({ title: 'Draft', tags: ['agent'] });
    expect(server.traces).toEqual([trace]);
  });

  it('leaves a conflict untouched when writes close before its queued resolution starts', async () => {
    const server = new FakeDocumentServer(document({ version: 1, blocks: [stored(paragraph(A, 'one'))] }));
    const session = open(server);
    server.agentWrites({ blocks: [paragraph(A, 'agent')] });
    expect(await session.saveContent([paragraph(A, 'mine')])).toBe('conflict');
    const conflict = session.getState();

    const resolving = session.resolveConflicts(new Map([[A, 'theirs' as const]]));
    session.setWritable(false);

    expect(await resolving).toEqual({ blocks: [paragraph(A, 'mine')], outcome: 'error' });
    expect(session.getState()).toBe(conflict);
    expect(session.baseBlocks()).toEqual([paragraph(A, 'one')]);
    session.setWritable(true);
    expect(await session.resolveConflicts(new Map([[A, 'theirs' as const]]))).toEqual({
      blocks: [paragraph(A, 'agent')],
      outcome: 'saved',
    });
  });

  it('leaves a conflict untouched when writes close while its resolution reads the stored body', async () => {
    const server = new FakeDocumentServer(document({ version: 1, blocks: [stored(paragraph(A, 'one'))] }));
    const session = open(server);
    server.agentWrites({ blocks: [paragraph(A, 'agent')] });
    expect(await session.saveContent([paragraph(A, 'mine')])).toBe('conflict');
    const conflict = session.getState();
    const get = server.get;
    let reached: () => void = () => undefined;
    const reading = new Promise<void>((resolve) => {
      reached = resolve;
    });
    let answer: () => void = () => undefined;
    server.get = () => {
      reached();
      return new Promise<AgentDocument>((resolve) => {
        answer = () => {
          resolve(server.doc);
        };
      });
    };

    const resolving = session.resolveConflicts(new Map([[A, 'theirs' as const]]));
    await reading;
    session.setWritable(false);
    answer();

    expect(await resolving).toEqual({ blocks: [paragraph(A, 'mine')], outcome: 'error' });
    expect(session.getState()).toBe(conflict);
    expect(session.currentBlocks()).toEqual([paragraph(A, 'mine')]);
    expect(session.baseBlocks()).toEqual([paragraph(A, 'one')]);
    server.get = get;
    session.setWritable(true);
    expect((await session.resolveConflicts(new Map([[A, 'mine' as const]]))).outcome).toBe('saved');
    expect(server.doc.blocks.map(withoutHash)).toEqual([paragraph(A, 'mine')]);
  });

  it('neither finalizes nor resolves a conflict while writes are closed', async () => {
    const server = new FakeDocumentServer(document({ version: 1, revision: 1 }));
    const session = open(server);
    expect(await session.saveContent(edited())).toBe('saved');
    session.setWritable(false);

    await session.finalize();
    const resolved = await session.resolveConflicts(new Map());

    expect(server.doc.revision).toBe(1);
    expect(session.hasPendingRevision()).toBe(true);
    expect(resolved.outcome).toBe('error');
    session.setWritable(true);
    await session.finalize();
    expect(server.doc.revision).toBe(2);
  });
});
