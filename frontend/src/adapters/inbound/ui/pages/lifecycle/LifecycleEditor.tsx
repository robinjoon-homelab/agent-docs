import { useState } from 'react';
import { Link, useNavigate } from 'react-router';
import {
  asDraft,
  copyDefinition,
  definitionInput,
  reorderStates,
  withoutState,
  type DefinitionDraft,
} from '../../../../../application/lifecycle/definitionDraft';
import type {
  LifecycleDefinition,
  LifecycleState,
} from '../../../../../application/lifecycle/lifecycleUseCases';
import { isApiError } from '../../../../../application/shared/ports/errors';
import { useServices } from '../../../../../config/ServicesContext';
import { libraryScope, type LibraryScope } from '../../../../../domain/library/libraryScope';
import { LibraryScopeField } from '../../common/LibraryScopeField';
import { ErrorBox, Loading } from '../../common/States';
import { useToast } from '../../common/Toast';
import { useLoad } from '../../hooks/useLoad';
import { useLifecycleOperationId } from './LifecycleControls';
import { LifecycleRemovalDialog } from './LifecycleRemovalDialog';
import { lifecycleHref } from './lifecycleLocation';

export function LifecycleEditor({
  spaceSlug,
  definition,
  copy = false,
  manageGlobal = false,
  selectedId,
  onSaved,
}: {
  spaceSlug: string;
  definition?: LifecycleDefinition;
  copy?: boolean;
  manageGlobal?: boolean;
  selectedId?: string | null;
  onSaved: () => void;
}) {
  const { lifecycle } = useServices();
  const navigate = useNavigate();
  const toast = useToast();
  const [base, setBase] = useState(copy ? undefined : definition);
  const [newScope, setNewScope] = useState<LibraryScope>('space');
  const scope = base ? libraryScope(base) : newScope;
  const [draft, setDraft] = useState<DefinitionDraft>(() => {
    if (!definition) return { name: '', startStateId: '', states: [] };
    return copy ? copyDefinition(definition, () => crypto.randomUUID()) : asDraft(definition);
  });
  const [active, setActive] = useState(selectedId ?? '');
  const [removing, setRemoving] = useState<LifecycleState | null>(null);
  const [pending, setPending] = useState(false);
  const [error, setError] = useState<unknown>(null);
  const [conflict, setConflict] = useState(false);
  const [latest, setLatest] = useState<LifecycleDefinition>();
  const opIdFor = useLifecycleOperationId();
  const selected = draft.states.find((state) => state.id === active) ?? draft.states[0];
  const lastSavedState = base?.states.length === 1 && base.states[0]?.id === selected?.id;
  const input = definitionInput(draft, base);
  const changed = !base || JSON.stringify(asDraft(base)) !== JSON.stringify(draft);

  function addState() {
    const state = { id: crypto.randomUUID(), name: '', meaning: '' };
    setDraft((current) => ({
      ...current,
      states: [...current.states, state],
      startStateId: current.startStateId || state.id,
    }));
    setActive(state.id);
  }

  async function loadLatest() {
    if (!base || !lifecycle || pending) return;
    setPending(true);
    try {
      setLatest(await lifecycle.getDefinition(spaceSlug, base.id));
      setError(null);
    } catch (failure) {
      setError(failure);
    } finally {
      setPending(false);
    }
  }

  async function save() {
    if (!input || !changed || !lifecycle || pending || conflict) return;
    setPending(true);
    setError(null);
    try {
      const request = { ...input, scope };
      const saved = await lifecycle.saveDefinition(spaceSlug, { ...request, opId: opIdFor(request) });
      const selectedIndex = draft.states.findIndex((state) => state.id === selected?.id);
      onSaved();
      toast('정의를 저장했습니다');
      await navigate(
        lifecycleHref(spaceSlug, 'detail', saved.id, { state: saved.states[selectedIndex]?.id }),
        {
          replace: true,
        },
      );
    } catch (failure) {
      setError(failure);
      if (isApiError(failure, 'conflict')) setConflict(true);
    } finally {
      setPending(false);
    }
  }

  function applyRemoval(stateId: string, destination?: string, saved?: LifecycleDefinition) {
    setDraft((current) => withoutState(current, stateId, destination));
    setActive(destination ?? '');
    setRemoving(null);
    if (!saved || !base) return;
    const expected = withoutState(asDraft(base), stateId, destination);
    if (JSON.stringify(asDraft(saved)) === JSON.stringify(expected)) {
      setBase(saved);
      setError(null);
    } else {
      setLatest(saved);
      setConflict(true);
    }
    onSaved();
  }

  return (
    <>
      <header className="page-header">
        <h1>{base ? '라이프사이클 정의 편집' : '새 라이프사이클 정의'}</h1>
        <div className="lifecycle-actions">
          {base && (
            <Link className="btn" to={lifecycleHref(spaceSlug, 'board', base.id)}>
              문서 보드
            </Link>
          )}
          <Link className="btn" to={lifecycleHref(spaceSlug)}>
            정의 목록
          </Link>
        </div>
      </header>
      <p className="muted lifecycle-editor-intro">상태를 선택해 의미와 연결 문서를 확인합니다.</p>
      {error !== null && <ErrorBox error={error} />}
      {conflict && (
        <div className="warning-box lifecycle-conflict" role="status">
          <p>다른 곳에서 정의가 바뀌었습니다. 편집 중인 내용은 아래에 남아 있습니다.</p>
          {latest ? (
            <>
              <strong>최신 판본 · {latest.name}</strong>
              <ul>
                {latest.states.map((state) => (
                  <li key={state.id}>
                    {state.name} · {state.meaning}
                  </li>
                ))}
              </ul>
              <button
                className="btn"
                type="button"
                onClick={() => {
                  setBase(latest);
                  setDraft(asDraft(latest));
                  setConflict(false);
                  setLatest(undefined);
                  setError(null);
                }}
              >
                현재 입력을 버리고 최신 판본 열기
              </button>
            </>
          ) : (
            <button className="btn" type="button" disabled={pending} onClick={() => void loadLatest()}>
              최신 판본 보기
            </button>
          )}
        </div>
      )}
      <form
        onSubmit={(event) => {
          event.preventDefault();
          void save();
        }}
      >
        <label className="field">
          <span className="field-label">정의 이름</span>
          <input
            className="input"
            value={draft.name}
            required
            disabled={pending}
            onChange={(event) => setDraft({ ...draft, name: event.target.value })}
          />
        </label>
        <LibraryScopeField
          value={scope}
          onChange={!base && manageGlobal ? setNewScope : undefined}
          disabled={pending}
        />
        <section className="card lifecycle-editor-card" aria-label="상태 순서와 편집">
          <div className="lifecycle-editor-heading">
            <h2>상태 순서</h2>
            <div className="lifecycle-actions">
              <button className="btn" type="button" disabled={pending} onClick={addState}>
                {selected ? '상태 추가' : '첫 상태 추가'}
              </button>
              {selected && (
                <button
                  className="btn btn-danger"
                  type="button"
                  disabled={draft.states.length <= 1 || lastSavedState || pending || conflict}
                  onClick={() => setRemoving(selected)}
                >
                  상태 제거
                </button>
              )}
            </div>
          </div>
          {selected ? (
            <div className="lifecycle-editor-grid">
              <ol className="lifecycle-editor-states" aria-label="상태 순서">
                {draft.states.map((state) => (
                  <li key={state.id}>
                    <button
                      type="button"
                      className="lifecycle-choice"
                      aria-pressed={selected.id === state.id}
                      onClick={() => setActive(state.id)}
                    >
                      <strong>{state.name.trim() || '이름 없는 상태'}</strong>
                      {state.id === draft.startStateId && <span className="muted small">시작 상태</span>}
                    </button>
                  </li>
                ))}
              </ol>
              <div className="lifecycle-state-editor" key={selected.id}>
                <label className="field">
                  <span className="field-label">상태 이름</span>
                  <input
                    className="input"
                    required
                    disabled={pending}
                    value={selected.name}
                    onChange={(event) =>
                      setDraft({
                        ...draft,
                        states: draft.states.map((state) =>
                          state.id === selected.id ? { ...state, name: event.target.value } : state,
                        ),
                      })
                    }
                  />
                </label>
                <label className="field">
                  <span className="field-label">상태의 의미</span>
                  <textarea
                    className="textarea"
                    required
                    disabled={pending}
                    value={selected.meaning}
                    onChange={(event) =>
                      setDraft({
                        ...draft,
                        states: draft.states.map((state) =>
                          state.id === selected.id ? { ...state, meaning: event.target.value } : state,
                        ),
                      })
                    }
                  />
                </label>
                {base?.states.some((state) => state.id === selected.id) && (
                  <ConnectedCount spaceSlug={spaceSlug} definition={base} stateId={selected.id} />
                )}
                <div className="lifecycle-actions">
                  <button
                    className="btn btn-small"
                    type="button"
                    disabled={pending || selected.id === draft.startStateId}
                    onClick={() => setDraft({ ...draft, startStateId: selected.id })}
                  >
                    시작 상태로 지정
                  </button>
                  <button
                    className="btn btn-small"
                    type="button"
                    disabled={pending || draft.states[0]?.id === selected.id}
                    onClick={() =>
                      setDraft({ ...draft, states: reorderStates(draft.states, selected.id, -1) })
                    }
                  >
                    한 칸 위로
                  </button>
                  <button
                    className="btn btn-small"
                    type="button"
                    disabled={pending || draft.states.at(-1)?.id === selected.id}
                    onClick={() =>
                      setDraft({ ...draft, states: reorderStates(draft.states, selected.id, 1) })
                    }
                  >
                    한 칸 아래로
                  </button>
                </div>
              </div>
            </div>
          ) : (
            <p className="muted">상태를 하나 이상 추가하세요.</p>
          )}
        </section>
        <div className="lifecycle-editor-footer">
          <button
            className="btn btn-primary"
            type="submit"
            disabled={!input || !changed || pending || conflict}
          >
            {pending ? '처리 중…' : '정의 저장'}
          </button>
        </div>
      </form>
      {removing && (
        <LifecycleRemovalDialog
          spaceSlug={spaceSlug}
          base={base?.states.some((state) => state.id === removing.id) ? base : undefined}
          draft={draft}
          state={removing}
          onClose={() => setRemoving(null)}
          onRemoval={applyRemoval}
          onConflict={(latest) => {
            setLatest(latest);
            setConflict(true);
            setRemoving(null);
          }}
        />
      )}
    </>
  );
}

function ConnectedCount({
  spaceSlug,
  definition,
  stateId,
}: {
  spaceSlug: string;
  definition: LifecycleDefinition;
  stateId: string;
}) {
  const { lifecycle } = useServices();
  const board = useLoad(
    `lifecycle-state-count:${spaceSlug}:${definition.id}:${definition.version}`,
    () =>
      lifecycle?.getBoard(spaceSlug, definition.id) ??
      Promise.reject(new Error('연결 문서를 불러올 수 없습니다.')),
  );
  if (board.state === 'loading') return <Loading label="연결 문서를 불러오는 중…" />;
  if (board.state === 'error') return <ErrorBox error={board.error} onRetry={board.reload} />;
  return (
    <p className="muted">
      볼 수 있는 연결 문서 {board.data.cards.filter((card) => card.stateId === stateId).length}개
    </p>
  );
}
