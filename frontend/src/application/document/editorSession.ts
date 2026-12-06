import type { InputTraceBatch } from '../../domain/statistics/statistics';
import type { Block } from '../../domain/document/block';
import { blocksEqual, withoutHash } from '../../domain/document/block';
import type { AgentDocument, DocumentMeta, SaveConflict } from '../../domain/document/document';
import type { ConflictChoice } from '../../domain/document/merge';
import { conflictingBlocks, hasOrderConflict, mergeAfterConflict } from '../../domain/document/merge';
import type { Clock } from '../shared/ports/Clock';
import { isApiError, isNotVisible } from '../shared/ports/errors';
import { StaleDocumentError } from './ports/DocumentGateway';
import type { CurrentDocument, DocumentGateway, MetaPatch, SaveWarning } from './ports/DocumentGateway';
import type { RevocationReason } from '../../domain/document/documentEvents';
import { canEdit, type Permission } from '../../domain/space/permission';

export type InputBatch = { readonly trace: InputTraceBatch; accepted(): void; unchanged(): void };
export type InputKind = 'body' | keyof DocumentMeta;

/**
 * 사용자가 저장을 누른 순간 고정한 그리기 입력이다. 그 그림을 담은 본문 저장과 그 재시도에만 함께 보내고, 그 뒤에
 * 그린 입력은 다음 그림 저장 때 보낸다.
 */
export type InputReservation = { readonly id: string };

/** 예약된 입력이 만든 그림 블록으로, 블록 ID와 그 블록이 받은 첨부 쌍(SVG와 장면)을 담는다. */
export type DrawingPlacement = {
  readonly blockId: string;
  readonly svgAssetId: string;
  readonly sceneAssetId: string;
};

/** 열려 있는 그리기 창 하나의 입력이다. 먼저 나간 본문 저장이 이 입력을 가져가지 않도록 본문과 따로 둔다. */
export type DrawingInputRecorder = {
  /**
   * `at` 시각에 일어난 실제 장면 변경을 기록한다. 화면 이동, 확대·축소, 선택, 처음의 정규화는 입력으로 치지 않는다.
   */
  mark(drawingKey: string, at: Date): void;
  /** 지금까지 기록한 입력을 고정한다. 기록이 없으면 null을 돌려준다. */
  reserve(drawingKey: string): InputReservation | null;
  /** 그 창의 입력 가운데 저장에 성공하지 못한 것을 버린다. */
  discard(drawingKey: string): void;
};

/**
 * 그림 블록 하나에 묶어 고정한 그리기 입력이다. 보내는 본문에 그 블록이 같은 첨부 쌍으로 있을 때만 본문 저장에 함께
 * 싣는다. 그래서 지워졌거나 충돌에서 상대편 내용으로 바뀐 그림의 입력 시간은 저장에 실리지 않는다.
 */
export type DrawingInput = { readonly reservation: InputReservation; readonly placement: DrawingPlacement };

export type ContentSaveOptions = { readonly drawingInput?: DrawingInput };

/**
 * 호출자가 먼저 읽어서 넘긴 문서다. 앞선 저장들 뒤에서 대기열을 기다리므로, 실제로 상태를 바꿀 차례가 됐을 때
 * 호출자가 더는 원하지 않으면(권한 철회, 새 요청 시작) 버린다. 그사이 이 탭이 같은 버전의 더 뒤 리비전을 확인했을
 * 때도 버린다.
 */
export type RemoteRead = { readonly document: AgentDocument; readonly current: () => boolean };

export type SaveStatus = 'saved' | 'pending' | 'saving' | 'conflict' | 'error';

/**
 * 대기열의 마지막 저장이 어떻게 끝났는지 알려 준다. 저장되지 않은 내용으로 다음 단계를 진행하면 안 되는 호출자가
 * 쓴다.
 */
export type SaveOutcome = 'saved' | 'conflict' | 'error';

export type EditorSessionState = {
  readonly version: number;
  readonly revision: number;
  readonly meta: DocumentMeta;
  readonly status: SaveStatus;
  readonly conflicts: readonly SaveConflict[];
  readonly orderConflict: readonly Block[] | null;
  readonly errorMessage: string | null;
  readonly saveWarnings: readonly SaveWarning[];
  readonly lastSavedAt: Date | null;
  readonly revisionNameSuggestion: number | null;
};

/** 새 기준 위에 다시 얹어 편집기에 넘기는 본문이다. `submitted` 이후 바뀌지 않은 블록에만 적용한다. */
export type ServerMerge = { readonly submitted: readonly Block[]; readonly server: readonly Block[] };

type WriteAccessChange = { revoked: RevocationReason } | { permission: Permission };

function metaOf(document: CurrentDocument): DocumentMeta {
  return {
    title: document.title,
    path: document.path,
    status: document.status,
    tags: document.tags,
    assignee: document.assignee,
  };
}

function sameBlocks(a: readonly Block[], b: readonly Block[]): boolean {
  return a.length === b.length && a.every((block, index) => blocksEqual(block, b[index] as Block));
}

function holds(blocks: readonly Block[], placement: DrawingPlacement): boolean {
  return blocks.some(
    (block) =>
      block.type === 'drawing' &&
      block.id === placement.blockId &&
      block.svgAssetId === placement.svgAssetId &&
      block.sceneAssetId === placement.sceneAssetId,
  );
}

function sameReservations(a: readonly InputReservation[], b: readonly InputReservation[]): boolean {
  return a.length === b.length && a.every((reservation, index) => reservation === b[index]);
}

const WRITES_CLOSED = '편집 권한을 확인하는 동안에는 저장하지 않습니다.';

function errorText(error: unknown, fallback: string): string {
  if (isApiError(error, 'conflict'))
    return '다른 변경과 겹쳐 저장하지 못했습니다. 새로고침 후 다시 시도하세요.';
  if (isApiError(error, 'network')) return '서버에 연결할 수 없습니다. 연결되면 다시 저장합니다.';
  return error instanceof Error && error.message !== '' ? error.message : fallback;
}

/**
 * 열린 문서 하나의 자동 저장 세션이다. 모든 요청은 이 클라이언트가 마지막으로 본 버전을 함께 보내고, 요청은 한 번에
 * 하나씩 실행한다. 본문 저장은 합쳐서 최신 블록 목록만 보낸다. 버전이 뒤처진 쓰기는 재시도하기 전에 여기서 현재
 * 문서와 병합한다. 충돌이 나면 사용자 입력을 지키고, 사용자가 블록마다 어느 쪽을 쓸지 고를 때까지 저장을 멈춘다.
 */
export class DocumentEditorSession {
  private readonly gateway: DocumentGateway;
  private readonly clock: Clock;
  private readonly documentId: string;
  private lastInputAt: Date;
  private finalizableVersion: number | null = null;
  private pendingNameSuggestion: { version: number; revision: number } | null = null;
  private inputBatch:
    ((kinds: readonly InputKind[], reservations: readonly InputReservation[]) => InputBatch | null) | null =
    null;
  private bodyBatch: InputBatch | null = null;
  private bodyBatchReservations: readonly InputReservation[] = [];
  /** 자기 그림 블록을 담은 본문이 저장에 성공하기를 기다리는 그리기 입력이다. */
  private drawingInputs: readonly DrawingInput[] = [];
  /** 호출자가 쓸 수 없는 동안 닫혀 있다. 이때 로컬 입력은 계속 쌓이고 아무것도 보내지 않는다. */
  private writable = true;
  private inputSequence = 0;
  private bodyBatchSequence: number | null = null;
  private readonly metaBases = new Map<keyof DocumentMeta, { value: unknown; version: number }>();
  private pendingMeta: MetaPatch = {};
  private contentBaseVersion: number;
  private state: EditorSessionState;
  private base: readonly Block[];
  private savedMeta: DocumentMeta;
  private latest: readonly Block[] | null = null;
  private contentScheduled = false;
  /** 마지막 요청을 보낸 뒤 사용자가 입력했다는 뜻이다. 편집기의 자동 저장 지연이 아직 진행 중일 수 있다. */
  private editedSinceSend = false;
  private chain: Promise<void> = Promise.resolve();
  private readonly listeners = new Set<() => void>();
  private readonly accessListeners = new Set<(change: WriteAccessChange) => void>();
  private readonly mergeListeners = new Set<(merge: ServerMerge) => void>();

  constructor(gateway: DocumentGateway, clock: Clock, document: AgentDocument) {
    this.gateway = gateway;
    this.clock = clock;
    this.documentId = document.id;
    this.lastInputAt = clock.now();
    this.contentBaseVersion = document.version;
    this.base = document.blocks.map(withoutHash);
    this.savedMeta = metaOf(document);
    this.state = {
      version: document.version,
      revision: document.revision,
      meta: this.savedMeta,
      status: 'saved',
      conflicts: [],
      orderConflict: null,
      errorMessage: null,
      saveWarnings: [],
      lastSavedAt: null,
      revisionNameSuggestion: null,
    };
  }

  readonly getState = (): EditorSessionState => this.state;

  readonly subscribe = (listener: () => void): (() => void) => {
    this.listeners.add(listener);
    return () => this.listeners.delete(listener);
  };

  /** 편집 중에 저장된 본문이 바뀌면 호출한다. 편집기는 바뀐 본문을 손대지 않은 블록에만 적용한다. */
  readonly onServerMerge = (listener: (merge: ServerMerge) => void): (() => void) => {
    this.mergeListeners.add(listener);
    return () => this.mergeListeners.delete(listener);
  };

  readonly onWriteAccess = (listener: (change: WriteAccessChange) => void): (() => void) => {
    this.accessListeners.add(listener);
    return () => this.accessListeners.delete(listener);
  };

  private closeWrites(change: WriteAccessChange): void {
    this.setWritable(false);
    for (const listener of this.accessListeners) listener(change);
  }

  private async keepRejectedDraft(error: unknown): Promise<boolean> {
    if (isApiError(error, 'unauthenticated')) {
      this.closeWrites({ revoked: 'unauthenticated' });
      return true;
    }
    if (!this.isWritable()) return true;
    if (!isNotVisible(error)) return false;
    // 관련 리소스가 없어서 쓰기가 실패했어도 문서는 여전히 편집을 허용할 수 있다.
    try {
      const current = await this.gateway.get(this.documentId);
      if (current.permission !== undefined && !canEdit(current.permission)) {
        this.closeWrites({ permission: current.permission });
        return true;
      }
      return !this.isWritable();
    } catch (failure) {
      if (isApiError(failure, 'unauthenticated')) this.closeWrites({ revoked: 'unauthenticated' });
      else if (isNotVisible(failure)) this.closeWrites({ revoked: 'not_found' });
      // 권한을 확인할 수 없으면 복구나 재시도에 쓸 수 있게 입력을 남겨 둔다.
      return true;
    }
  }

  /** `reservations`는 이 배치와 함께 보낼 그리기 입력이다. 메타데이터나 그림이 없는 본문이면 비어 있다. */
  setInputBatches(
    source: (kinds: readonly InputKind[], reservations: readonly InputReservation[]) => InputBatch | null,
  ): void {
    this.inputBatch = source;
  }

  /**
   * 서버 쓰기를 열거나 닫는다. 예를 들어 편집 권한을 잃으면 닫는다. 닫아도 로컬 입력은 버리지 않는다. 다시 열어도 그
   * 자체로는 아무것도 보내지 않으므로, 호출자가 먼저 새로 읽은 뒤 다음 저장이 평소처럼 나간다.
   */
  setWritable(writable: boolean): void {
    const closing = this.writable && !writable;
    this.writable = writable;
    if (closing && this.metaBases.size > 0) this.update({ meta: { ...this.savedMeta, ...this.pendingMeta } });
  }

  isWritable(): boolean {
    return this.writable;
  }

  private hasUnsavedInput(): boolean {
    return (this.latest !== null && !sameBlocks(this.latest, this.base)) || this.metaBases.size > 0;
  }

  /** 헤더 입력의 디바운스나 포커스 해제보다 먼저 필드의 원래 기준값을 잡아 둔다. */
  markMetaEdited(patch: MetaPatch): void {
    for (const key of Object.keys(patch) as (keyof DocumentMeta)[]) {
      if (!this.metaBases.has(key))
        this.metaBases.set(key, { value: this.savedMeta[key], version: this.state.version });
    }
    this.pendingMeta = { ...this.pendingMeta, ...patch };
    this.lastInputAt = this.clock.now();
    this.update({
      meta: { ...this.state.meta, ...patch },
      status: this.state.status === 'saved' ? 'pending' : this.state.status,
    });
  }

  cancelMetaEdited(key: keyof DocumentMeta): void {
    this.pendingMeta = Object.fromEntries(
      Object.entries(this.pendingMeta).filter(([field]) => field !== key),
    );
    this.metaBases.delete(key);
    this.update({
      meta: { ...this.savedMeta, ...this.pendingMeta },
      status:
        this.metaBases.size === 0 && (this.latest === null || sameBlocks(this.latest, this.base))
          ? 'saved'
          : this.state.status,
    });
  }

  /** 서버가 마지막으로 확인한 블록이다. */
  baseBlocks(): readonly Block[] {
    return this.base;
  }

  /** 사용자가 지금 가진 블록이다. 저장하지 않은 편집도 포함한다. */
  currentBlocks(): readonly Block[] {
    return this.latest ?? this.base;
  }

  /** 대기열의 요청이 모두 끝날 때까지 기다린 뒤 본문이 어떻게 저장됐는지 알려 준다. */
  async idle(): Promise<SaveOutcome> {
    await this.chain;
    if (this.state.status === 'conflict') return 'conflict';
    if (this.state.status === 'error' || (!this.writable && this.hasUnsavedInput())) return 'error';
    return 'saved';
  }

  /** 자동 저장 지연이 끝나기 전이라도 사용자가 입력하는 즉시 문서를 저장 전 상태로 표시한다. */
  markEdited(blocks?: readonly Block[]): void {
    this.inputSequence += 1;
    if (blocks !== undefined) this.latest = blocks;
    this.lastInputAt = this.clock.now();
    this.editedSinceSend = true;
    if (this.state.status === 'saved') this.update({ status: 'pending' });
  }

  saveContent(blocks: readonly Block[], options: ContentSaveOptions = {}): Promise<SaveOutcome> {
    this.latest = blocks;
    const drawing = options.drawingInput;
    if (
      drawing !== undefined &&
      !this.drawingInputs.some((entry) => entry.reservation === drawing.reservation)
    )
      this.drawingInputs = [...this.drawingInputs, drawing];
    if (!this.writable) {
      if (this.state.status === 'saved') this.update({ status: 'pending' });
      return Promise.resolve('error');
    }
    if (this.state.status === 'conflict') return this.idle();
    if (this.state.status !== 'saving') this.update({ status: 'pending' });
    if (!this.contentScheduled) {
      this.contentScheduled = true;
      void this.enqueue(() => this.flushContent());
    }
    return this.idle();
  }

  async flushMeta(): Promise<boolean> {
    if (Object.keys(this.pendingMeta).length === 0) return true;
    return this.patchMeta(this.pendingMeta);
  }

  /** 메타데이터를 낙관적으로 바꾼다. 서버가 거부하면 마지막으로 저장된 값으로 되돌린다. */
  patchMeta(patch: MetaPatch): Promise<boolean> {
    if (!Object.keys(patch).every((key) => this.metaBases.has(key as keyof DocumentMeta)))
      this.markMetaEdited(patch);
    if (!this.writable) {
      this.update({ meta: { ...this.state.meta, ...patch } });
      return Promise.resolve(false);
    }
    // 기준값 객체는 복사하지 않고 공유한다. 앞서 보낸 자기 쓰기가 성공하면 이미 대기열에 있는 쓰기의 기준도 함께
    // 갱신해야 하기 때문이다.
    const baselines = new Map(this.metaBases);
    const batch = this.inputBatch?.(Object.keys(patch) as (keyof DocumentMeta)[], []) ?? null;
    const input = { ...this.pendingMeta };
    this.update({ meta: { ...this.state.meta, ...patch } });
    let saved = false;
    return this.enqueue(async () => {
      if (!this.writable) return;
      try {
        const document = await this.saveMeta(patch, baselines, batch);
        for (const key of Object.keys(patch) as (keyof DocumentMeta)[]) {
          if (JSON.stringify(this.pendingMeta[key]) === JSON.stringify(input[key])) {
            this.pendingMeta = Object.fromEntries(
              Object.entries(this.pendingMeta).filter(([field]) => field !== key),
            );
            this.metaBases.delete(key);
          } else {
            const baseline = this.metaBases.get(key);
            if (baseline !== undefined) {
              baseline.value = document[key];
              baseline.version = document.version;
            }
          }
        }
        this.acceptDocumentBody(document);
        this.savedMeta = metaOf(document);
        this.update({
          version: document.version,
          revision: document.revision,
          meta: { ...this.savedMeta, ...this.pendingMeta },
          status:
            this.getState().status === 'conflict'
              ? 'conflict'
              : (this.latest !== null && !sameBlocks(this.latest, this.base)) || this.metaBases.size > 0
                ? 'pending'
                : 'saved',
          errorMessage: null,
          revisionNameSuggestion:
            this.confirmedName(document.version, document.revision) ?? this.state.revisionNameSuggestion,
        });
        saved = true;
      } catch (error) {
        if (await this.keepRejectedDraft(error)) {
          this.update({
            status: this.getState().status === 'conflict' ? 'conflict' : 'error',
            errorMessage: errorText(error, '문서 정보를 저장하지 못했습니다.'),
          });
          return;
        }
        this.update({
          meta: {
            ...this.savedMeta,
            ...Object.fromEntries(
              Object.entries(this.pendingMeta).filter(
                ([key, value]) => JSON.stringify(value) !== JSON.stringify(input[key as keyof DocumentMeta]),
              ),
            ),
          },
          status: this.getState().status === 'conflict' ? 'conflict' : 'error',
          errorMessage: errorText(error, '문서 정보를 저장하지 못했습니다.'),
        });
      }
    }).then(() => saved);
  }

  /**
   * 다른 곳에서 문서를 바꾼 뒤에 호출하며, 저장된 헤더를 다시 읽는다. 사이드바에서 다른 문서를 옮기면서 이 문서도
   * 따라 옮겨진 경우가 그 예다. 저장된 본문이 다르면 병합된 저장처럼 그 본문을 새 기준으로 삼는다. 충돌 중에는
   * 아무것도 읽지 않는다. 충돌을 해결할 때 어차피 현재 문서를 읽기 때문이다.
   */
  async refreshMeta(): Promise<void> {
    try {
      await this.refreshRemote();
    } catch (error) {
      this.update({ errorMessage: errorText(error, '문서 정보를 다시 읽지 못했습니다.') });
    }
  }

  /**
   * 저장된 문서를 이 세션에 병합한다. 방금 문서를 읽은 호출자는 두 번 읽지 않도록 그 문서를 넘긴다. 넘긴 문서를
   * 병합하지 않고 버리는 경우는 RemoteRead에 적어 두었다.
   */
  refreshRemote(read?: RemoteRead): Promise<void> {
    return this.enqueue(async () => {
      if (this.state.status === 'conflict') return;
      const document = read?.document ?? (await this.gateway.get(this.documentId));
      if (
        document.id !== this.documentId ||
        document.version < this.state.version ||
        this.getState().status === 'conflict' ||
        (read !== undefined && this.outlived(read))
      )
        return;
      const previousBase = this.base;
      const theirs = document.blocks.map(withoutHash);
      const name = this.confirmedName(document.version, document.revision);
      if (
        document.version > this.state.version ||
        (document.version === this.finalizableVersion && document.revision > this.state.revision)
      )
        this.finalizableVersion = null;
      if (this.recordConflicts(previousBase, document, theirs)) {
        if (name !== null) this.update({ revisionNameSuggestion: name });
        return;
      }
      this.adopt(previousBase, theirs);
      this.contentBaseVersion = document.version;
      this.savedMeta = metaOf(document);
      this.update({
        version: document.version,
        revision: document.revision,
        meta: { ...this.savedMeta, ...this.pendingMeta },
        revisionNameSuggestion: name ?? this.state.revisionNameSuggestion,
      });
    });
  }

  /** 충돌한 블록마다 사용자가 고른 쪽을 적용하고 병합 결과를 저장한다. */
  async resolveConflicts(
    choices: ReadonlyMap<string, ConflictChoice>,
    orderChoice?: ConflictChoice,
  ): Promise<{ readonly blocks: readonly Block[]; readonly outcome: SaveOutcome }> {
    if (!this.writable) return { blocks: this.currentBlocks(), outcome: 'error' };
    const resolution: { merged: readonly Block[] | null; needsChoice: boolean } = {
      merged: null,
      needsChoice: false,
    };
    await this.enqueue(async () => {
      // 호출한 뒤 대기열이 여기 오기 전에, 또는 저장된 본문을 읽는 동안 쓰기가 닫힐 수 있다. 그러면 아무것도 읽거나
      // 바꾸지 않고, 충돌과 그 블록, 기준을 그대로 둔다.
      if (!this.isWritable()) return;
      const current = await this.gateway.get(this.documentId);
      if (!this.isWritable()) return;
      const theirs = current.blocks.map(withoutHash);
      const submitted = this.currentBlocks();
      const previousOrder = this.state.orderConflict;
      const orderChanged =
        previousOrder === null ||
        previousOrder.length !== theirs.length ||
        previousOrder.some((block, index) => block.id !== theirs[index]?.id);
      const newOrderConflict =
        hasOrderConflict(this.base, submitted, theirs) && (orderChoice === undefined || orderChanged);
      const newBlockConflict = conflictingBlocks(this.base, submitted, theirs).some((id) => !choices.has(id));
      if (newOrderConflict || newBlockConflict) {
        this.recordConflicts(this.base, current, theirs);
        resolution.needsChoice = true;
        return;
      }
      const merged = mergeAfterConflict(this.base, submitted, theirs, choices, orderChoice);
      resolution.merged = merged;
      for (const listener of this.mergeListeners) listener({ submitted, server: merged });
      this.base = theirs;
      this.contentBaseVersion = current.version;
      this.savedMeta = metaOf(current);
      this.update({
        version: current.version,
        revision: current.revision,
        meta: { ...this.savedMeta, ...this.pendingMeta },
        status: 'pending',
        conflicts: [],
        orderConflict: null,
        revisionNameSuggestion:
          this.confirmedName(current.version, current.revision) ?? this.state.revisionNameSuggestion,
      });
    });
    const merged = resolution.merged;
    if (merged === null)
      return { blocks: this.currentBlocks(), outcome: resolution.needsChoice ? 'conflict' : 'error' };
    const outcome = await this.saveContent(merged);
    return { blocks: merged, outcome };
  }

  /** 저장된 본문을 새 기준으로 삼고, 아직 보내지 않은 편집을 그 위에 다시 얹는다. */
  private adopt(submitted: readonly Block[], server: readonly Block[]): void {
    this.base = server;
    const latest = this.latest;
    this.latest =
      latest === null || latest === submitted
        ? server
        : mergeAfterConflict(submitted, latest, server, new Map());
    for (const listener of this.mergeListeners) listener({ submitted, server });
  }

  private recordConflicts(
    base: readonly Block[],
    document: CurrentDocument,
    theirs: readonly Block[],
  ): boolean {
    const mine = this.currentBlocks();
    const ids = conflictingBlocks(base, mine, theirs);
    const orderConflict = hasOrderConflict(base, mine, theirs) ? theirs : null;
    if (ids.length === 0 && orderConflict === null) return false;
    const byId = new Map(document.blocks.map((block) => [block.id, block]));
    this.update({
      status: 'conflict',
      orderConflict,
      conflicts: ids.map((blockId) => {
        const current = byId.get(blockId);
        return {
          blockId,
          currentHash: current?.hash ?? null,
          current: current === undefined ? null : withoutHash(current),
          currentMarkdown: null,
        };
      }),
    });
    return true;
  }

  private async flushContent(attempt = 0): Promise<void> {
    if (attempt === 0) this.contentScheduled = false;
    if (!this.writable) {
      // 쓰기가 닫히면 버전이 뒤처져 실패한 저장의 재시도는 보내지 않는다. 입력은 새로 읽은 뒤에 쓰도록 남겨 둔다.
      if (attempt > 0) this.update({ status: 'pending' });
      return;
    }
    if (attempt === 0) this.editedSinceSend = false;
    const blocks = this.latest;
    // 그리기 입력은 그 그림을 저장한 그대로 담은 본문과만 함께 보낸다.
    const reservations =
      blocks === null
        ? []
        : this.drawingInputs
            .filter((entry) => holds(blocks, entry.placement))
            .map((entry) => entry.reservation);
    const batch =
      this.bodyBatchSequence === this.inputSequence &&
      sameReservations(this.bodyBatchReservations, reservations)
        ? this.bodyBatch
        : (this.inputBatch?.(['body'], reservations) ?? null);
    this.bodyBatch = batch;
    this.bodyBatchSequence = this.inputSequence;
    this.bodyBatchReservations = reservations;
    if (blocks === null || this.state.status === 'conflict') return;
    if (sameBlocks(blocks, this.base)) {
      batch?.unchanged();
      this.settleBodyBatch(reservations);
      this.update({ status: this.metaBases.size > 0 ? 'pending' : 'saved', errorMessage: null });
      return;
    }
    this.update({ status: 'saving' });
    try {
      const requestedVersion = this.contentBaseVersion;
      const result = await this.gateway.saveContent(this.documentId, requestedVersion, blocks, batch?.trace);
      if (result.kind === 'conflict') {
        // 요청이 오가는 동안 쓰기가 닫혔다. 입력과 배치를 그대로 두고 호출자가 새로 읽게 한다.
        if (!this.isWritable()) {
          this.update({ status: 'pending' });
          return;
        }
        if (attempt >= 3) throw new Error('문서가 계속 바뀌고 있습니다. 다시 저장하세요.');
        await this.rebaseContent(result.currentDocument, result.currentVersion, attempt + 1);
        return;
      }
      if (result.version > requestedVersion) batch?.accepted();
      else batch?.unchanged();
      this.settleBodyBatch(reservations);
      const server = result.blocks.map(withoutHash);
      this.base = server;
      this.contentBaseVersion = result.version;
      if (result.version > requestedVersion) this.finalizableVersion = result.version;
      this.update({
        revision: result.revision,
        version: result.version,
        status: this.hasUnsentEdits() || this.metaBases.size > 0 ? 'pending' : 'saved',
        errorMessage: null,
        lastSavedAt: this.clock.now(),
        saveWarnings: result.warnings ?? [],
        revisionNameSuggestion:
          this.confirmedName(result.version, result.revision) ?? this.state.revisionNameSuggestion,
      });
    } catch (error) {
      await this.keepRejectedDraft(error);
      this.update({ status: 'error', errorMessage: errorText(error, '저장하지 못했습니다.') });
    }
  }

  /**
   * 서버 응답이 배치를 반영했거나 버렸으므로, 배치에 실려 있던 그리기 입력도 함께 처리가 끝난다. 보내지 않은 그리기
   * 입력은 편집기에 그 그림이 남아 있는 동안 유지하고 다음 저장 때 보낸다. 본문에서도 그림이 사라졌으면 그 그림의
   * 고정된 입력만 버리고, 그 뒤에 그린 입력과 다른 그림의 입력은 남긴다.
   */
  private settleBodyBatch(sent: readonly InputReservation[]): void {
    this.bodyBatch = null;
    this.bodyBatchSequence = null;
    this.bodyBatchReservations = [];
    const current = this.currentBlocks();
    const gone = this.drawingInputs.filter(
      (entry) => !sent.includes(entry.reservation) && !holds(current, entry.placement),
    );
    this.drawingInputs = this.drawingInputs.filter(
      (entry) => !sent.includes(entry.reservation) && !gone.includes(entry),
    );
    if (gone.length > 0)
      this.inputBatch?.(
        [],
        gone.map((entry) => entry.reservation),
      )?.unchanged();
  }

  /** 메타데이터 저장으로 버전이 올라가도 대기 중인 편집기 입력은 여전히 이전 본문을 기준으로 한다. */
  private acceptDocumentBody(document: CurrentDocument): void {
    if (this.state.status !== 'saved') return;
    const server = document.blocks.map(withoutHash);
    if (!sameBlocks(server, this.base)) this.adopt(this.base, server);
    this.contentBaseVersion = document.version;
  }

  private async saveMeta(
    patch: MetaPatch,
    baselines: ReadonlyMap<keyof DocumentMeta, { value: unknown; version: number }>,
    batch: InputBatch | null,
  ): Promise<AgentDocument> {
    const base = this.savedMeta;
    try {
      const version = Math.min(this.state.version, ...[...baselines.values()].map((entry) => entry.version));
      return await this.writeMeta(version, patch, batch);
    } catch (error) {
      if (!(error instanceof StaleDocumentError)) throw error;
      const current = error.currentDocument;
      const keys = Object.keys(patch) as (keyof DocumentMeta)[];
      const safe = keys.every(
        (key) =>
          JSON.stringify(baselines.has(key) ? baselines.get(key)?.value : base[key]) ===
            JSON.stringify(current[key]) || JSON.stringify(patch[key]) === JSON.stringify(current[key]),
      );
      if (!safe) throw error;
      // 재시도하려고 읽었을 뿐이므로 쓰기가 닫혔다면 쓸 이유가 없다. 초안, 기준, 버전을 그대로 둔다.
      if (!this.isWritable()) throw new Error(WRITES_CLOSED, { cause: error });
      this.acceptDocumentBody(current);
      this.savedMeta = metaOf(current);
      this.update({ version: error.currentVersion, revision: current.revision });
      return this.writeMeta(error.currentVersion, patch, batch);
    }
  }

  private async writeMeta(
    version: number,
    patch: MetaPatch,
    batch: InputBatch | null,
  ): Promise<AgentDocument> {
    if (!this.isWritable()) throw new Error(WRITES_CLOSED);
    const document = await this.gateway.patch(this.documentId, version, patch, batch?.trace);
    if (document.version > version) {
      this.finalizableVersion = document.version;
      if (
        patch.status === 'confirmed' &&
        this.savedMeta.status !== 'confirmed' &&
        document.status === 'confirmed'
      )
        this.pendingNameSuggestion = { version: document.version, revision: document.revision + 1 };
      if (
        patch.status !== undefined &&
        document.status !== 'confirmed' &&
        this.pendingNameSuggestion !== null &&
        this.pendingNameSuggestion.revision > document.revision
      )
        this.pendingNameSuggestion = null;
      batch?.accepted();
    } else batch?.unchanged();
    return document;
  }

  private async rebaseContent(current: CurrentDocument, version: number, attempt: number): Promise<void> {
    const theirs = current.blocks.map(withoutHash);
    if (this.recordConflicts(this.base, current, theirs)) return;
    this.adopt(this.base, theirs);
    this.savedMeta = metaOf(current);
    this.contentBaseVersion = version;
    this.update({
      version,
      revision: current.revision,
      meta: { ...this.savedMeta, ...this.pendingMeta },
      revisionNameSuggestion:
        this.confirmedName(version, current.revision) ?? this.state.revisionNameSuggestion,
    });
    await this.flushContent(attempt);
  }

  dismissRevisionNameSuggestion(): void {
    this.update({ revisionNameSuggestion: null });
  }

  hasPendingRevision(): boolean {
    return this.finalizableVersion !== null;
  }

  finalizeDelay(): number {
    return Math.max(0, 30_000 - (this.clock.now().getTime() - this.lastInputAt.getTime()));
  }

  /** 본문 요청이 모두 성공한 뒤 대기 중인 웹 입력을 확정한다. */
  finalize(): Promise<void> {
    if (!this.writable) return Promise.resolve();
    return this.enqueue(async () => {
      const version = this.finalizableVersion;
      if (version === null || this.state.status !== 'saved' || !this.writable) return;
      try {
        const current = await this.gateway.finalize(this.documentId, version);
        if (this.finalizableVersion === version) this.finalizableVersion = null;
        const suggestion = this.confirmedName(current.version, current.revision);
        this.update({
          revision: current.revision,
          revisionNameSuggestion: suggestion ?? this.state.revisionNameSuggestion,
        });
      } catch (error) {
        await this.keepRejectedDraft(error);
        this.update({ errorMessage: errorText(error, '변경 기록을 확정하지 못했습니다.') });
      }
    });
  }

  private outlived(read: RemoteRead): boolean {
    const { document } = read;
    return (
      !read.current() || (document.version === this.state.version && document.revision < this.state.revision)
    );
  }

  private confirmedName(version: number, revision: number): number | null {
    const pending = this.pendingNameSuggestion;
    if (pending === null || version < pending.version || revision < pending.revision) return null;
    this.pendingNameSuggestion = null;
    return pending.revision;
  }

  /**
   * 요청이 오가는 동안 편집이 들어왔는지 확인한다. await 뒤에 읽는 값이라 앞선 검사의 타입 좁히기에 걸리지 않게
   * 메서드로 읽는다.
   */
  private hasUnsentEdits(): boolean {
    return this.contentScheduled || this.editedSinceSend;
  }

  private enqueue(task: () => Promise<void>): Promise<void> {
    this.chain = this.chain.then(task, task);
    return this.chain;
  }

  private update(patch: Partial<EditorSessionState>): void {
    this.state = { ...this.state, ...patch };
    for (const listener of this.listeners) listener();
  }
}

export function createEditorSession(
  gateway: DocumentGateway,
  clock: Clock,
  document: AgentDocument,
): DocumentEditorSession {
  return new DocumentEditorSession(gateway, clock, document);
}
