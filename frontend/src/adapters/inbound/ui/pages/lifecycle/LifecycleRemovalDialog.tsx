import { useState } from 'react';
import type { DefinitionDraft } from '../../../../../application/lifecycle/definitionDraft';
import type {
  LifecycleDefinition,
  LifecycleState,
} from '../../../../../application/lifecycle/lifecycleUseCases';
import { isApiError } from '../../../../../application/shared/ports/errors';
import { useServices } from '../../../../../config/ServicesContext';
import { Dialog } from '../../common/Dialog';
import { ErrorBox, Loading } from '../../common/States';
import { useLoad } from '../../hooks/useLoad';
import { StateChoices, useLifecycleOperationId } from './LifecycleControls';

export function LifecycleRemovalDialog({
  spaceSlug,
  base,
  draft,
  state,
  onClose,
  onRemoval,
  onConflict,
}: {
  spaceSlug: string;
  base?: LifecycleDefinition;
  draft: DefinitionDraft;
  state: LifecycleState;
  onClose: () => void;
  onRemoval: (id: string, destination?: string, saved?: LifecycleDefinition) => void;
  onConflict: (latest: LifecycleDefinition) => void;
}) {
  const { lifecycle } = useServices();
  const [destination, setDestination] = useState<string | null>(null);
  const [pending, setPending] = useState(false);
  const [error, setError] = useState<unknown>(null);
  const [notice, setNotice] = useState('');
  const [stale, setStale] = useState(false);
  const opIdFor = useLifecycleOperationId();
  const impact = useLoad(
    `lifecycle-removal:${spaceSlug}:${base?.id}:${base?.version}:${state.id}`,
    async () => {
      if (!base) return null;
      if (!lifecycle) throw new Error('제거 영향을 확인할 수 없습니다.');
      return lifecycle.getRemovalImpact(spaceSlug, base.id, state.id, base.version);
    },
  );
  const count = impact.data?.affectedCount ?? 0;
  const definition = impact.data?.definition ?? base;
  const remaining =
    impact.data?.destinations ?? (definition?.states ?? draft.states).filter((item) => item.id !== state.id);
  const needsStart = definition?.startStateId === state.id || draft.startStateId === state.id;
  const needsDestination = count > 0 || needsStart;
  const chosen = remaining.find((item) => item.id === destination);
  const impactToken = impact.data?.impactToken;
  const allowed =
    !stale &&
    impact.state === 'ready' &&
    (!base || Boolean(impactToken)) &&
    (!needsDestination || chosen !== undefined) &&
    remaining.length > 0;
  const resetPreview = () => {
    setDestination(null);
    impact.reload();
  };

  async function reviewLatest() {
    if (!base || !lifecycle) return;
    const latest = await lifecycle.getDefinition(spaceSlug, base.id);
    if (latest.version !== base.version) {
      onConflict(latest);
      return;
    }
    resetPreview();
    setStale(false);
  }

  async function retryPreview() {
    if (pending) return;
    setPending(true);
    setError(null);
    try {
      await reviewLatest();
    } catch (failure) {
      setError(failure);
    } finally {
      setPending(false);
    }
  }

  async function confirm() {
    if (!allowed || pending) return;
    if (!base) {
      onRemoval(state.id, chosen?.id);
      return;
    }
    if (!lifecycle || !impactToken) return;
    const input = {
      version: base.version,
      destinationId: chosen?.id,
      expectedAffectedCount: count,
      impactToken,
    };
    setPending(true);
    setError(null);
    setNotice('');
    try {
      const result = await lifecycle.removeState(spaceSlug, base.id, state.id, {
        ...input,
        opId: opIdFor(input),
      });
      const saved = result ?? (await lifecycle.getDefinition(spaceSlug, base.id));
      onRemoval(state.id, chosen?.id, saved);
    } catch (failure) {
      if (isApiError(failure, 'conflict')) {
        setNotice('제거 조건이 바뀌었습니다. 최신 영향을 확인하고 다시 선택하세요.');
        setStale(true);
        await reviewLatest().catch(setError);
      } else {
        setError(failure);
        if (isApiError(failure, 'forbidden') || isApiError(failure, 'not_found')) resetPreview();
      }
    } finally {
      setPending(false);
    }
  }

  const close = () => {
    if (!pending) onClose();
  };
  let action = '문서 이동 없이 상태 제거';
  if (impact.state !== 'ready' || stale) action = '상태 제거';
  else if (count > 0)
    action = chosen ? `${count}개 문서를 ${chosen.name}(으)로 옮기고 상태 제거` : '목적지를 선택하세요';
  else if (needsStart)
    action = chosen ? `${chosen.name}에서 시작하도록 상태 제거` : '새 시작 상태를 선택하세요';
  return (
    <Dialog
      dismissOnBackdrop
      open
      title={`‘${state.name.trim() || '이름 없는 상태'}’ 상태 제거`}
      onClose={close}
      footer={
        <>
          <button type="button" className="btn" disabled={pending} onClick={close}>
            취소
          </button>
          <button
            type="button"
            className="btn btn-danger lifecycle-remove-submit"
            disabled={!allowed || pending}
            onClick={() => void confirm()}
          >
            {action}
          </button>
        </>
      }
    >
      <div className="lifecycle-dialog-body lifecycle-removal">
        {notice && <p role="status">{notice}</p>}
        {error !== null && <ErrorBox error={error} />}
        {stale && (
          <button type="button" className="btn" disabled={pending} onClick={() => void retryPreview()}>
            제거 영향 다시 조회
          </button>
        )}
        {impact.state === 'loading' && <Loading label="제거 영향을 확인하는 중…" />}
        {impact.state === 'error' && (
          <ErrorBox error={impact.error} onRetry={pending ? undefined : () => void retryPreview()} />
        )}
        {!stale && impact.state === 'ready' && (
          <>
            <strong>
              {!base
                ? '편집 중인 작업본에서 상태를 제거합니다.'
                : count > 0
                  ? `이 상태의 문서 ${count}개를 모두 옮깁니다.`
                  : '이 상태에 연결된 문서가 없습니다.'}
            </strong>
            <p className="muted">
              {!base
                ? '정의를 저장할 때 반영됩니다.'
                : count > 0
                  ? '같은 정의에 남아 있는 상태 하나를 고르세요. 모든 문서가 그 상태로 함께 이동합니다.'
                  : '연결 문서의 이동 없이 상태를 제거합니다.'}
              {needsStart && ' 지정한 목적지가 새 시작 상태가 됩니다.'}
            </p>
            {needsDestination && (
              <StateChoices
                label={count > 0 ? '전체 문서의 목적지' : '새 시작 상태'}
                states={remaining}
                selectedId={destination}
                disabled={pending}
                onChange={setDestination}
              />
            )}
          </>
        )}
      </div>
    </Dialog>
  );
}
