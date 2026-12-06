import { useState } from 'react';
import type {
  DocumentLifecycle,
  LifecycleDefinition,
} from '../../../../../application/lifecycle/lifecycleUseCases';
import { isApiError } from '../../../../../application/shared/ports/errors';
import { useServices } from '../../../../../config/ServicesContext';
import { Dialog } from '../../common/Dialog';
import { ErrorBox } from '../../common/States';
import { StateChoices, useLifecycleOperationId } from './LifecycleControls';

export type LifecycleMoveTarget = {
  readonly current: DocumentLifecycle;
  readonly definition: LifecycleDefinition;
  readonly editable: boolean;
};

export function LifecycleMoveDialog({
  documentId,
  title,
  target,
  refresh,
  mayMove,
  onClose,
}: {
  documentId: string;
  title: string;
  target: LifecycleMoveTarget;
  refresh: () => Promise<LifecycleMoveTarget | null>;
  mayMove: boolean;
  onClose: () => void;
}) {
  const { lifecycle } = useServices();
  const [latest, setLatest] = useState<LifecycleMoveTarget | null>(target);
  const [selected, setSelected] = useState(target.current.stateId);
  const [pending, setPending] = useState(false);
  const [error, setError] = useState<unknown>(null);
  const [notice, setNotice] = useState('');
  const [needsRefresh, setNeedsRefresh] = useState(false);
  const opIdFor = useLifecycleOperationId();
  const destination = latest?.definition.states.find((state) => state.id === selected);
  const allowed = mayMove && latest?.editable && destination && !needsRefresh;

  async function readLatest(): Promise<boolean> {
    try {
      const fresh = await refresh();
      setLatest(fresh);
      setSelected(fresh?.current.stateId ?? '');
      setError(null);
      setNeedsRefresh(false);
      return true;
    } catch (failure) {
      setError(failure);
      setNeedsRefresh(true);
      return false;
    }
  }

  async function move() {
    if (!allowed || !lifecycle || pending) return;
    const { current } = latest;
    if (selected === current.stateId) {
      onClose();
      return;
    }
    setPending(true);
    setError(null);
    setNotice('');
    const input = {
      definitionId: current.definitionId,
      definitionVersion: latest.definition.version,
      expectedStateId: current.stateId,
      destinationId: selected,
      version: current.version,
    };
    try {
      await lifecycle.moveDocument(documentId, { ...input, opId: opIdFor(input) });
      setNotice('상태를 이동했습니다. 최신 상태를 확인합니다.');
      if (await readLatest()) onClose();
    } catch (failure) {
      if (isApiError(failure, 'conflict')) {
        setNotice('다른 곳에서 상태가 바뀌었습니다. 최신 상태를 확인하고 목적지를 다시 선택하세요.');
        await readLatest();
      } else {
        setError(failure);
        if (isApiError(failure, 'forbidden') || isApiError(failure, 'not_found')) {
          setLatest(null);
          setNeedsRefresh(true);
        }
      }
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
      title={mayMove ? '문서 상태 이동' : '문서의 현재 상태'}
      onClose={close}
      footer={
        <>
          <button type="button" className="btn" disabled={pending} onClick={close}>
            취소
          </button>
          {mayMove && (
            <button
              type="button"
              className="btn btn-primary"
              disabled={!allowed || pending}
              onClick={() => void move()}
            >
              {selected === latest?.current.stateId ? '현재 상태 유지' : '상태 이동'}
            </button>
          )}
        </>
      }
    >
      <div className="lifecycle-dialog-body">
        <strong>{title}</strong>
        {notice && (
          <p role="status" className="muted">
            {notice}
          </p>
        )}
        {error !== null && <ErrorBox error={error} />}
        {needsRefresh && (
          <button type="button" className="btn" disabled={pending} onClick={() => void readLatest()}>
            최신 상태 다시 조회
          </button>
        )}
        {latest ? (
          <StateChoices
            label={latest.definition.name}
            states={latest.definition.states}
            startId={latest.definition.startStateId}
            currentId={latest.current.stateId}
            selectedId={selected}
            disabled={pending || !mayMove || !latest.editable || needsRefresh}
            onChange={setSelected}
          />
        ) : (
          <p className="muted">이 보드에서 문서의 현재 상태를 볼 수 없습니다.</p>
        )}
      </div>
    </Dialog>
  );
}
