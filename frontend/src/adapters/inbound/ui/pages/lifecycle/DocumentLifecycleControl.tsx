import { useState } from 'react';
import type {
  DocumentLifecycle,
  LifecycleDefinition,
  LifecycleUseCases,
} from '../../../../../application/lifecycle/lifecycleUseCases';
import { isApiError, isNotVisible } from '../../../../../application/shared/ports/errors';
import { libraryLabel } from '../../../../../domain/library/libraryScope';
import { useServices } from '../../../../../config/ServicesContext';
import { Dialog } from '../../common/Dialog';
import { EmptyState, ErrorBox, Loading } from '../../common/States';
import { useToast } from '../../common/Toast';
import { useLoad } from '../../hooks/useLoad';
import { StateChoices, startState, useLifecycleOperationId } from './LifecycleControls';
import { LifecycleMoveDialog, type LifecycleMoveTarget } from './LifecycleMoveDialog';
import './lifecycle.css';

type DocumentLifecycleControlProps = {
  documentId: string;
  spaceSlug: string;
  title: string;
  editable: boolean;
  refreshVersion: number;
  prepareAttach: () => Promise<number | null>;
  refreshDocument: () => Promise<void>;
  onError: (error: unknown) => boolean;
};

async function readCurrent(
  service: LifecycleUseCases,
  spaceSlug: string,
  documentId: string,
  editable: boolean,
): Promise<LifecycleMoveTarget | null> {
  const current = await service.getDocumentLifecycle(documentId);
  if (!current) return null;
  const definition = current.definition ?? (await service.getDefinition(spaceSlug, current.definitionId));
  return { current, definition, editable };
}

export function DocumentLifecycleControl(props: DocumentLifecycleControlProps) {
  const { lifecycle } = useServices();
  return lifecycle ? <LoadedControl {...props} lifecycle={lifecycle} /> : null;
}

function LoadedControl({
  lifecycle,
  documentId,
  spaceSlug,
  title,
  editable,
  refreshVersion,
  prepareAttach,
  refreshDocument,
  onError,
}: DocumentLifecycleControlProps & { lifecycle: LifecycleUseCases }) {
  const loaded = useLoad(`document-lifecycle:${documentId}:${spaceSlug}:${refreshVersion}`, () =>
    readCurrent(lifecycle, spaceSlug, documentId, editable),
  );
  const [attach, setAttach] = useState(false);
  const [move, setMove] = useState<LifecycleMoveTarget | null>(null);
  const current = loaded.data;
  const state = current?.definition.states.find((item) => item.id === current.current.stateId);

  async function refresh() {
    try {
      const fresh = await readCurrent(lifecycle, spaceSlug, documentId, editable);
      loaded.setData(() => fresh);
      return fresh;
    } catch (failure) {
      onError(failure);
      throw failure;
    }
  }

  return (
    <>
      {loaded.state === 'error' && (
        <button type="button" className="btn btn-small" onClick={loaded.reload}>
          라이프사이클 다시 조회
        </button>
      )}
      {current && state && (
        <button
          type="button"
          className="btn btn-small lifecycle-document-state"
          title={state.meaning}
          onClick={() => setMove({ ...current, editable })}
        >
          {current.definition.name} · {state.name}
        </button>
      )}
      {loaded.state === 'ready' && editable && (
        <button type="button" className="btn btn-small btn-ghost" onClick={() => setAttach(true)}>
          {current ? '라이프사이클 변경' : '라이프사이클 연결'}
        </button>
      )}
      {attach && (
        <AttachDialog
          lifecycle={lifecycle}
          documentId={documentId}
          spaceSlug={spaceSlug}
          title={title}
          editable={editable}
          current={current?.current ?? null}
          prepareAttach={prepareAttach}
          refreshDocument={refreshDocument}
          refresh={refresh}
          onError={onError}
          onClose={() => setAttach(false)}
        />
      )}
      {move && (
        <LifecycleMoveDialog
          documentId={documentId}
          title={title}
          target={move}
          refresh={refresh}
          mayMove={editable}
          onClose={() => setMove(null)}
        />
      )}
    </>
  );
}

type AttachDialogProps = Omit<DocumentLifecycleControlProps, 'refreshVersion'> & {
  lifecycle: LifecycleUseCases;
  current: DocumentLifecycle | null;
  refresh: () => Promise<LifecycleMoveTarget | null>;
  onClose: () => void;
};

function AttachDialog({
  lifecycle,
  documentId,
  spaceSlug,
  title,
  editable,
  current,
  prepareAttach,
  refreshDocument,
  refresh,
  onError,
  onClose,
}: AttachDialogProps) {
  const [definitionId, setDefinitionId] = useState<string | null>(null);
  const [stateId, setStateId] = useState<string | null>(null);
  const [expected, setExpected] = useState(current);
  const [pending, setPending] = useState(false);
  const [error, setError] = useState<unknown>(null);
  const [needsRefresh, setNeedsRefresh] = useState(false);
  const toast = useToast();
  const opIdFor = useLifecycleOperationId();
  const definitions = useLoad(`document-lifecycle-choices:${spaceSlug}`, () =>
    lifecycle.listDefinitions(spaceSlug, true),
  );
  const definition = definitions.data?.find((item) => item.id === definitionId);
  const target = definition?.states.find((state) => state.id === stateId);

  function select(item: LifecycleDefinition) {
    setDefinitionId(item.id);
    setStateId(expected?.definitionId === item.id ? expected.stateId : item.startStateId);
    setError(null);
  }

  async function reload() {
    setPending(true);
    try {
      await refreshDocument();
      setExpected((await refresh())?.current ?? null);
      definitions.reload();
      setNeedsRefresh(false);
    } catch (failure) {
      setError(failure);
    } finally {
      setPending(false);
    }
  }

  async function apply() {
    if (!definition || !target || !editable || pending || needsRefresh) return;
    if (expected?.definitionId === definition.id && expected.stateId === target.id) {
      onClose();
      return;
    }
    setPending(true);
    setError(null);
    try {
      const documentVersion = await prepareAttach();
      if (documentVersion === null) return;
      const input = {
        definitionId: definition.id,
        stateId: target.id,
        definitionVersion: definition.version,
        documentVersion,
        expectedVersion: expected?.version,
      };
      await lifecycle.attachDocument(documentId, { ...input, opId: opIdFor(input) });
      await refresh();
      toast('라이프사이클을 연결했습니다');
      onClose();
    } catch (failure) {
      if (isApiError(failure, 'conflict') || isNotVisible(failure)) {
        setNeedsRefresh(true);
        setError(new Error('연결 조건이 바뀌었습니다. 현재 연결과 정의를 다시 확인하세요.'));
      } else {
        setError(failure);
      }
      onError(failure);
    } finally {
      setPending(false);
    }
  }

  const close = () => {
    if (!pending) onClose();
  };
  return (
    <Dialog
      dismissOnBackdrop
      open
      title={current ? '라이프사이클 변경' : '라이프사이클 연결'}
      onClose={close}
      footer={
        <>
          <button type="button" className="btn" disabled={pending} onClick={close}>
            문서로 돌아가기
          </button>
          {definition && (
            <button
              type="button"
              className="btn btn-primary"
              disabled={!editable || pending || !target || needsRefresh}
              onClick={() => void apply()}
            >
              이 문서에 연결
            </button>
          )}
        </>
      }
    >
      <div className="lifecycle-dialog-body">
        <strong>{title || '제목 없는 문서'}</strong>
        {error !== null && <ErrorBox error={error} />}
        {needsRefresh && (
          <button type="button" className="btn" disabled={pending} onClick={() => void reload()}>
            현재 연결과 정의 다시 조회
          </button>
        )}
        {definitions.state === 'loading' && <Loading />}
        {definitions.state === 'error' && <ErrorBox error={definitions.error} onRetry={definitions.reload} />}
        {definitions.state === 'ready' && definitions.data.length === 0 && (
          <EmptyState title="연결할 수 있는 정의가 없습니다." />
        )}
        {definitions.state === 'ready' &&
          definitions.data.length > 0 &&
          (definition ? (
            <>
              <button type="button" className="btn" disabled={pending} onClick={() => setDefinitionId(null)}>
                ‹ 정의 다시 선택
              </button>
              <p>시작 상태 · {startState(definition)?.name}</p>
              <StateChoices
                label={definition.name}
                states={definition.states}
                startId={definition.startStateId}
                currentId={expected?.definitionId === definition.id ? expected.stateId : undefined}
                selectedId={stateId}
                disabled={pending}
                onChange={setStateId}
              />
            </>
          ) : (
            <div className="lifecycle-choice-list" aria-label="라이프사이클 정의">
              {definitions.data.map((item) => (
                <button key={item.id} type="button" className="lifecycle-choice" onClick={() => select(item)}>
                  <strong>{item.name}</strong>
                  <span className="muted">
                    {libraryLabel(item)} · 시작 상태 · {startState(item)?.name}
                  </span>
                </button>
              ))}
            </div>
          ))}
      </div>
    </Dialog>
  );
}
