import { useRef, useState } from 'react';
import { isApiError } from '../../../../../application/shared/ports/errors';
import type { DocumentTemplate } from '../../../../../application/template/ports/TemplateGateway';
import { useServices } from '../../../../../config/ServicesContext';
import type { Block } from '../../../../../domain/document/block';
import type { AgentDocument } from '../../../../../domain/document/document';
import { libraryScope, type LibraryScope } from '../../../../../domain/library/libraryScope';
import type { Space } from '../../../../../domain/space/space';
import type { Thread } from '../../../../../domain/thread/thread';
import { LibraryScopeField } from '../../common/LibraryScopeField';
import { Dialog } from '../../common/Dialog';
import { ErrorBox, errorMessage, Loading } from '../../common/States';
import { DocumentEditor } from '../../editor/DocumentEditor';
import { useLoad } from '../../hooks/useLoad';
import '../document/document.css';
import { TemplatePreviewDialog } from './TemplatePreview';

const ignore = () => undefined;
const NO_THREADS: readonly Thread[] = [];
const NO_MENTIONS: readonly string[] = [];

function editorDocument(space: Space, blocks: readonly Block[], name: string): AgentDocument {
  return {
    id: crypto.randomUUID(),
    space,
    title: name,
    path: '',
    status: 'draft',
    assignee: null,
    tags: [],
    version: 0,
    revision: 0,
    createdAt: '',
    updatedAt: '',
    trashedAt: null,
    blocks: blocks.map((block) => ({ ...block, hash: '' })),
    blockChanges: [],
  };
}

function LatestTemplateDialog({
  spaceSlug,
  templateId,
  onClose,
  onUseVersion,
}: {
  spaceSlug: string;
  templateId: string;
  onClose: () => void;
  onUseVersion: (version: number) => void;
}) {
  const { templates } = useServices();
  const latest = useLoad(`template-latest:${spaceSlug}:${templateId}`, () =>
    templates.get(spaceSlug, templateId),
  );
  if (latest.state !== 'ready') {
    return (
      <Dialog dismissOnBackdrop open title="최신 저장본" onClose={onClose}>
        {latest.state === 'loading' ? <Loading /> : <ErrorBox error={latest.error} onRetry={latest.reload} />}
      </Dialog>
    );
  }
  return (
    <TemplatePreviewDialog
      name={latest.data.name}
      blocks={latest.data.blocks}
      onClose={onClose}
      returnLabel="편집으로 돌아가기"
      footerNote="이 저장본으로 바뀐 내용을 확인한 뒤 내 편집본을 저장할 수 있습니다."
      action={
        <button className="btn btn-primary" type="button" onClick={() => onUseVersion(latest.data.version)}>
          이 판본을 기준으로 사용
        </button>
      }
    />
  );
}

export function TemplateEditor({
  space,
  source,
  copy = false,
  manageGlobal = false,
  onClose,
  onSaved,
}: {
  space: Space;
  source?: DocumentTemplate;
  copy?: boolean;
  manageGlobal?: boolean;
  onClose: () => void;
  onSaved: (template: DocumentTemplate) => void;
}) {
  const services = useServices();
  const [name, setName] = useState(source === undefined ? '' : copy ? `${source.name} 사본` : source.name);
  const [blocks, setBlocks] = useState<readonly Block[]>(() => structuredClone(source?.blocks ?? []));
  const [document] = useState(() => editorDocument(space, blocks, name));
  const [session] = useState(() => services.openEditor(document));
  const [scope, setScope] = useState<LibraryScope>(source && !copy ? libraryScope(source) : 'space');
  const [baseVersion, setBaseVersion] = useState(copy ? undefined : source?.version);
  const [preview, setPreview] = useState<'draft' | 'latest' | null>(null);
  const [error, setError] = useState<unknown>(null);
  const [message, setMessage] = useState('');
  const [busy, setBusy] = useState(false);
  const operation = useRef<{ payload: string; opId: string } | null>(null);
  const sourceId = copy ? undefined : source?.id;
  const conflict = sourceId !== undefined && isApiError(error, 'conflict');

  const save = async () => {
    if (busy || conflict) return;
    const draft = { id: sourceId, baseVersion, name: name.trim(), blocks, scope };
    const payload = JSON.stringify(draft);
    if (operation.current?.payload !== payload) operation.current = { payload, opId: crypto.randomUUID() };
    setBusy(true);
    setError(null);
    try {
      onSaved(await services.templates.save(space.slug, { ...draft, opId: operation.current.opId }));
    } catch (failure) {
      setError(failure);
    } finally {
      setBusy(false);
    }
  };

  return (
    <div className="doc-layout is-undocked template-editor">
      <div className="doc-main">
        <div className="doc-body">
          <header className="doc-header">
            <div className="doc-topbar">
              <div className="doc-breadcrumb">{space.name} / 라이브러리 / 템플릿 / 본문 편집</div>
              <div className="template-editor-actions">
                <button type="button" className="btn btn-small" disabled={busy} onClick={onClose}>
                  목록
                </button>
                <button type="button" className="btn btn-small" onClick={() => setPreview('draft')}>
                  본문 미리보기
                </button>
                <button
                  type="button"
                  className="btn btn-small btn-primary"
                  disabled={busy || conflict}
                  onClick={() => void save()}
                >
                  {busy ? '저장 중…' : '템플릿 저장'}
                </button>
              </div>
            </div>
            <input
              className="doc-title"
              aria-label="템플릿 이름"
              placeholder="템플릿 이름"
              value={name}
              disabled={busy}
              onChange={(event) => setName(event.target.value)}
            />
            <p className="muted template-editor-caption">템플릿 편집</p>
            <LibraryScopeField
              value={scope}
              onChange={manageGlobal && sourceId === undefined ? setScope : undefined}
              disabled={busy}
            />
            {scope === 'global' && <p className="muted small">공유할 수 없는 첨부나 링크는 교체해 주세요.</p>}
          </header>
          {error !== null && (
            <div className="error-box" role="alert">
              {conflict ? '저장본이 변경되었습니다. 최신 저장본을 확인해 주세요.' : errorMessage(error)}
              {conflict && (
                <button type="button" className="btn btn-small" onClick={() => setPreview('latest')}>
                  최신 저장본 보기
                </button>
              )}
            </div>
          )}
          {message && (
            <p className="muted" role="status">
              {message}
            </p>
          )}
          <DocumentEditor
            document={document}
            session={session}
            editable={!busy}
            onDraftChange={setBlocks}
            threads={NO_THREADS}
            activeThreadId={null}
            reanchoring={false}
            mentionLogins={NO_MENTIONS}
            onActivateThread={ignore}
            onRequestComment={ignore}
            onReanchor={ignore}
            onContentChange={ignore}
            onMessage={setMessage}
          />
        </div>
      </div>
      {preview === 'draft' && (
        <TemplatePreviewDialog
          name={name.trim() || '새 템플릿'}
          blocks={blocks}
          onClose={() => setPreview(null)}
          returnLabel="편집으로 돌아가기"
        />
      )}
      {preview === 'latest' && sourceId !== undefined && (
        <LatestTemplateDialog
          spaceSlug={space.slug}
          templateId={sourceId}
          onClose={() => setPreview(null)}
          onUseVersion={(version) => {
            setBaseVersion(version);
            setError(null);
            setPreview(null);
          }}
        />
      )}
    </div>
  );
}
