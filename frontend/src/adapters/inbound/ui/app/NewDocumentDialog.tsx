import { useRef, useState } from 'react';
import { useNavigate } from 'react-router';
import { NEW_DOCUMENT_ERROR_TEXT } from '../../../../application/document/documentUseCases';
import type { LifecycleDefinition } from '../../../../application/lifecycle/lifecycleUseCases';
import { isApiError, isNotVisible } from '../../../../application/shared/ports/errors';
import type { TemplateSummary } from '../../../../application/template/ports/TemplateGateway';
import { libraryLabel } from '../../../../domain/library/libraryScope';
import { useServices } from '../../../../config/ServicesContext';
import type { FlowFrame } from '../../../../domain/document/block';
import { documentHref, normalizePath } from '../../../../domain/document/document';
import { FRAMES } from '../../../../domain/flow/flow';
import { newDesignFlow } from '../../../../domain/flow/newDesignFlow';
import { Dialog } from '../common/Dialog';
import { ErrorBox, errorMessage, Loading } from '../common/States';
import { randomBlockId } from '../editor/ids';
import { useLoad } from '../hooks/useLoad';
import { startState } from '../pages/lifecycle/LifecycleControls';
import { ReviewTemplate, TemplateChoices } from '../pages/templates/TemplateChoices';
import { TemplatePreview, TemplatePreviewDialog } from '../pages/templates/TemplatePreview';
import { useShell } from './ShellContext';
import './newDocument.css';

type FlowDraft = { path: string; title: string; frame: FlowFrame; idPrefix: string };

function FlowFields({ draft, onChange }: { draft: FlowDraft; onChange: (next: FlowDraft) => void }) {
  return (
    <>
      <div className="field">
        <label htmlFor="new-document-title">제목</label>
        <input
          id="new-document-title"
          className="input"
          value={draft.title}
          onChange={(event) => onChange({ ...draft, title: event.target.value })}
        />
      </div>
      <div className="field">
        <label htmlFor="new-document-path">경로</label>
        <input
          id="new-document-path"
          className="input mono"
          value={draft.path}
          placeholder="guides/setup"
          onChange={(event) => onChange({ ...draft, path: event.target.value })}
        />
        <span className="field-hint">
          슬래시 앞부분은 상위 문서입니다. 예: guides/setup은 guides 문서 아래에 놓이고, 없는 상위 문서는 빈
          문서로 함께 만듭니다.
        </span>
      </div>
      <div className="new-flow-settings">
        <label>
          문서 기본 틀
          <select
            value={draft.frame}
            onChange={(event) => onChange({ ...draft, frame: event.target.value as FlowFrame })}
          >
            {Object.entries(FRAMES).map(([key, value]) => (
              <option key={key} value={key}>
                {value[0]} {value[1]}×{value[2]}
              </option>
            ))}
          </select>
        </label>
        <label>
          화면 ID 접두어
          <input
            value={draft.idPrefix}
            maxLength={4}
            onChange={(event) =>
              onChange({ ...draft, idPrefix: event.target.value.toUpperCase().replace(/[^A-Z0-9]/g, '') })
            }
          />
        </label>
        <span>만들면 편집 모드에서 빈 화면 {draft.idPrefix || 'S'}-01을 엽니다.</span>
      </div>
    </>
  );
}

function LifecycleChoice({
  definition,
  onOpen,
  onReset,
}: {
  definition: LifecycleDefinition | null;
  onOpen: () => void;
  onReset: () => void;
}) {
  const start = definition === null ? undefined : startState(definition);
  return (
    <section className="new-document-lifecycle">
      <h3>라이프사이클 · 선택 사항</h3>
      <div className="new-document-lifecycle-selection">
        <p>{definition === null ? '연결 안 함' : `${definition.name} · ${start?.name ?? ''}에서 시작`}</p>
        <div className="new-document-lifecycle-actions">
          {definition && (
            <button className="btn btn-small" type="button" onClick={onReset}>
              선택 해제
            </button>
          )}
          <button className="btn btn-small" type="button" onClick={onOpen}>
            {definition ? '선택 변경' : '라이프사이클 선택'}
          </button>
        </div>
      </div>
      <p className="muted">
        {definition === null ? '지금 선택하거나 문서를 만든 뒤에 연결할 수 있습니다.' : start?.meaning}
      </p>
    </section>
  );
}

function LifecycleDialog({
  spaceSlug,
  selected,
  onSelect,
  onClose,
}: {
  spaceSlug: string;
  selected: LifecycleDefinition | null;
  onSelect: (definition: LifecycleDefinition) => void;
  onClose: () => void;
}) {
  const services = useServices();
  const [screen, setScreen] = useState<{ step: 'list' | 'detail'; id?: string }>({ step: 'list' });
  const definitions = useLoad(
    `new-document-lifecycles:${spaceSlug}`,
    () => services.lifecycle?.listDefinitions(spaceSlug, true) ?? Promise.resolve([]),
  );
  const detail =
    definitions.state === 'ready' && screen.step === 'detail'
      ? definitions.data.find((definition) => definition.id === screen.id)
      : undefined;
  return (
    <Dialog
      dismissOnBackdrop
      open
      title="라이프사이클 선택"
      onClose={onClose}
      footer={
        <>
          <button className="btn" type="button" onClick={onClose}>
            취소
          </button>
          {detail && (
            <button
              className="btn btn-primary"
              type="button"
              disabled={startState(detail) === undefined}
              onClick={() => onSelect(detail)}
            >
              이 정의로 시작
            </button>
          )}
        </>
      }
    >
      <div className="new-document-lifecycle-dialog">
        {definitions.state === 'loading' && <Loading />}
        {definitions.state === 'error' && <ErrorBox error={definitions.error} onRetry={definitions.reload} />}
        {definitions.state === 'ready' &&
          (detail ? (
            <>
              <button
                className="btn btn-small"
                type="button"
                autoFocus
                onClick={() => setScreen({ step: 'list', id: detail.id })}
              >
                ‹ 정의 목록으로
              </button>
              <section className="new-document-lifecycle-definition" aria-label={detail.name}>
                <h3>{detail.name}</h3>
                <dl>
                  {detail.states.map((state) => (
                    <div key={state.id}>
                      <dt>
                        {state.name}
                        {state.id === detail.startStateId ? ' · 시작 상태' : ''}
                      </dt>
                      <dd>{state.meaning}</dd>
                    </div>
                  ))}
                </dl>
              </section>
            </>
          ) : definitions.data.length === 0 ? (
            <p className="muted">저장된 정의가 없습니다. 연결 없이 문서를 만들 수 있습니다.</p>
          ) : (
            <div className="new-document-lifecycle-definitions" aria-label="저장된 정의">
              {definitions.data.map((definition) => (
                <button
                  className="btn"
                  key={definition.id}
                  type="button"
                  autoFocus={screen.id === definition.id}
                  aria-label={[definition.name, libraryLabel(definition)].join(' · ')}
                  aria-current={selected?.id === definition.id ? 'true' : undefined}
                  onClick={() => setScreen({ step: 'detail', id: definition.id })}
                >
                  <strong>{definition.name}</strong>
                  <span className="muted small">{libraryLabel(definition)}</span>
                  {selected?.id === definition.id && (
                    <span className="muted" aria-hidden="true">
                      현재 선택
                    </span>
                  )}
                </button>
              ))}
            </div>
          ))}
      </div>
    </Dialog>
  );
}

export function NewDocumentDialog({
  spaceSlug,
  initialPath,
  initialTemplateId,
  onClose,
  onCreated,
}: {
  spaceSlug: string;
  initialPath: string;
  initialTemplateId?: string;
  onClose: () => void;
  onCreated: () => void;
}) {
  const services = useServices();
  const { spaces } = useShell();
  const navigate = useNavigate();
  const spaceName = spaces?.find((space) => space.slug === spaceSlug)?.name ?? spaceSlug;
  const [type, setType] = useState<'doc' | 'flow'>('doc');
  const [flow, setFlow] = useState<FlowDraft>({
    path: initialPath,
    title: '',
    frame: 'phone',
    idPrefix: 'M',
  });
  const [selection, setSelection] = useState<string | null | undefined>(initialTemplateId);
  const [lifecycle, setLifecycle] = useState<LifecycleDefinition | null>(null);
  const [view, setView] = useState<'preview' | 'lifecycle' | 'review' | null>(null);
  const [blocked, setBlocked] = useState(false);
  const [errors, setErrors] = useState<readonly string[]>([]);
  const [busy, setBusy] = useState(false);
  const operation = useRef<{
    payload: string;
    opId: string;
    blocks?: ReturnType<typeof newDesignFlow>;
  } | null>(null);
  const templates = useLoad(`new-document-templates:${spaceSlug}`, () => services.templates.list(spaceSlug));
  const selectedId =
    selection === undefined && templates.state === 'ready'
      ? (templates.data.find((item) => item.builtIn)?.id ?? null)
      : selection;
  const template = templates.data?.find((item) => item.id === selectedId);
  const body = useLoad(
    `new-document-template:${spaceSlug}:${template?.id ?? ''}:${template?.version ?? ''}`,
    () =>
      template === undefined
        ? Promise.resolve(null)
        : services.templates.get(spaceSlug, template.id, template.version),
  );
  const parentPath = normalizePath(initialPath) || undefined;
  const templateUnavailable = selectedId != null && template === undefined && templates.state === 'ready';
  const ready =
    type === 'flow' ||
    (!blocked && (selectedId === null || (template !== undefined && body.state === 'ready')));

  const templateNeedsReview = async (chosen: TemplateSummary, error: unknown): Promise<boolean> => {
    if (isNotVisible(error)) return true;
    if (!isApiError(error, 'conflict')) return false;
    try {
      const latest = await services.templates.get(spaceSlug, chosen.id);
      return latest.version !== chosen.version;
    } catch {
      return true;
    }
  };

  const submit = async (): Promise<void> => {
    if (!ready || busy) return;
    const options =
      type === 'flow'
        ? { type, frame: flow.frame, idPrefix: flow.idPrefix }
        : {
            type,
            parentPath,
            template: template ? { id: template.id, version: template.version } : undefined,
            lifecycle: lifecycle ? { definitionId: lifecycle.id, version: lifecycle.version } : undefined,
          };
    const payload = JSON.stringify({ options, flow: type === 'flow' ? flow : undefined });
    if (operation.current?.payload !== payload) {
      operation.current = {
        payload,
        opId: crypto.randomUUID(),
        blocks:
          type === 'flow'
            ? newDesignFlow(randomBlockId(), randomBlockId(), flow.frame, flow.idPrefix)
            : undefined,
      };
    }
    setBusy(true);
    setErrors([]);
    try {
      const result = await services.documents.create(
        spaceSlug,
        type === 'flow' ? flow.path : undefined,
        type === 'flow' ? flow.title : undefined,
        { ...options, opId: operation.current.opId, blocks: operation.current.blocks },
      );
      if (!result.ok) {
        setErrors(result.error.map((error) => NEW_DOCUMENT_ERROR_TEXT[error]));
        return;
      }
      onCreated();
      onClose();
      void navigate(
        documentHref(result.value.space.slug, result.value.id),
        type === 'flow' ? { state: { flowEdit: true } } : undefined,
      );
    } catch (error) {
      if (type === 'doc' && template !== undefined && (await templateNeedsReview(template, error))) {
        setBlocked(true);
      }
      setErrors([
        isNotVisible(error)
          ? '선택한 항목을 사용하거나 여기에 문서를 만들 수 없습니다.'
          : errorMessage(error),
      ]);
    } finally {
      setBusy(false);
    }
  };

  const close = () => {
    if (!busy) onClose();
  };
  const selectTemplate = (id: string | null) => {
    setSelection(id);
    setBlocked(false);
    setErrors([]);
  };
  const selectLifecycle = (definition: LifecycleDefinition | null) => {
    setLifecycle(definition);
    setView(null);
    setErrors([]);
  };
  const documentTemplate = body.state === 'ready' ? body.data : null;
  return (
    <>
      <Dialog
        dismissOnBackdrop
        open
        title="새 문서"
        onClose={close}
        footer={
          <>
            <button type="button" className="btn" disabled={busy} onClick={close}>
              취소
            </button>
            <button type="submit" form="new-document" className="btn btn-primary" disabled={busy || !ready}>
              {busy ? '만드는 중…' : '문서 만들기'}
            </button>
          </>
        }
      >
        <form
          id="new-document"
          onKeyDown={(event) => {
            if (event.key === 'Enter' && event.nativeEvent.isComposing) event.preventDefault();
          }}
          onSubmit={(event) => {
            event.preventDefault();
            void submit();
          }}
        >
          <div className="new-document-context">
            <p className="muted">
              새 문서가 만들어질 스페이스 · {spaceName}
              {parentPath ? ` / ${parentPath}` : ''}
            </p>
            <select
              className="select"
              aria-label="문서 유형"
              value={type}
              disabled={busy}
              onChange={(event) => {
                setType(event.target.value === 'flow' ? 'flow' : 'doc');
                setErrors([]);
              }}
            >
              <option value="doc">일반 문서</option>
              <option value="flow">화면 흐름 문서</option>
            </select>
          </div>
          <fieldset className="new-document-fields" disabled={busy}>
            {type === 'flow' ? (
              <FlowFields draft={flow} onChange={setFlow} />
            ) : (
              <>
                <TemplateChoices
                  templates={templates}
                  selectedId={selectedId}
                  spaceSlug={spaceSlug}
                  disabled={busy}
                  onSelect={selectTemplate}
                  onManage={close}
                />
                {templateUnavailable && (
                  <p role="alert" className="field-error">
                    선택한 템플릿을 사용할 수 없습니다. 다른 템플릿을 선택하세요.
                  </p>
                )}
                <section className="new-document-preview" aria-label="본문 미리보기">
                  <div className="new-document-preview-header">
                    <span className="muted">본문 미리보기</span>
                    <strong>{template?.name ?? (selectedId === null ? '빈 문서' : '')}</strong>
                    {documentTemplate && (
                      <button type="button" className="btn btn-small" onClick={() => setView('preview')}>
                        전체 본문 보기
                      </button>
                    )}
                  </div>
                  <div className="new-document-preview-scroll">
                    {selectedId === null && <TemplatePreview blocks={[]} />}
                    {template && body.state === 'loading' && <Loading label="본문을 불러오는 중…" />}
                    {body.state === 'error' && <ErrorBox error={body.error} onRetry={body.reload} />}
                    {documentTemplate && <TemplatePreview blocks={documentTemplate.blocks} />}
                  </div>
                </section>
                <LifecycleChoice
                  definition={lifecycle}
                  onOpen={() => setView('lifecycle')}
                  onReset={() => selectLifecycle(null)}
                />
                {template && (blocked || body.state === 'error') && (
                  <button type="button" className="btn btn-small" onClick={() => setView('review')}>
                    최신 본문 확인
                  </button>
                )}
              </>
            )}
          </fieldset>
          {errors.map((error) => (
            <p key={error} className="field-error" role="alert">
              {error}
            </p>
          ))}
        </form>
      </Dialog>
      {view === 'preview' && documentTemplate && (
        <TemplatePreviewDialog
          name={documentTemplate.name}
          blocks={documentTemplate.blocks}
          onClose={() => setView(null)}
          returnLabel="새 문서로 돌아가기"
          footerNote={`라이프사이클 · ${lifecycle?.name ?? '연결 안 함'}`}
        />
      )}
      {view === 'lifecycle' && (
        <LifecycleDialog
          spaceSlug={spaceSlug}
          selected={lifecycle}
          onSelect={selectLifecycle}
          onClose={() => setView(null)}
        />
      )}
      {view === 'review' && template && (
        <ReviewTemplate
          spaceSlug={spaceSlug}
          id={template.id}
          onClose={() => setView(null)}
          onConfirm={(latest) => {
            templates.setData((items) => items.map((item) => (item.id === latest.id ? latest : item)));
            body.reload();
            selectTemplate(latest.id);
            setView(null);
          }}
        />
      )}
    </>
  );
}
