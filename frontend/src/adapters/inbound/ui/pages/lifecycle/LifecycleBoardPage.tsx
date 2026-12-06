import { useEffect, useState } from 'react';
import { Link } from 'react-router';
import type {
  LifecycleBoard,
  LifecycleCard,
  LifecycleDefinition,
} from '../../../../../application/lifecycle/lifecycleUseCases';
import { isNotVisible } from '../../../../../application/shared/ports/errors';
import { useServices } from '../../../../../config/ServicesContext';
import { libraryLabel } from '../../../../../domain/library/libraryScope';
import { useSession } from '../../app/SessionContext';
import { documentHref } from '../../../../../domain/document/document';
import { EmptyState, ErrorBox, Loading } from '../../common/States';
import { useLoad, type LoadResult } from '../../hooks/useLoad';
import { DefinitionWriteLinks } from './DefinitionWriteLinks';
import { LifecycleMoveDialog, type LifecycleMoveTarget } from './LifecycleMoveDialog';
import { lifecycleHref } from './lifecycleLocation';

const cardElementId = (id: string) => `lifecycle-card-${id}`;

export function LifecycleBoardPage({
  spaceSlug,
  definitionId,
  definitions,
  editable,
  returnCard,
}: {
  spaceSlug: string;
  definitionId: string;
  definitions: LoadResult<LifecycleDefinition[]>;
  editable: boolean;
  returnCard: string | null;
}) {
  const { lifecycle } = useServices();
  const { me } = useSession();
  const board = useLoad(`lifecycle-board:${spaceSlug}:${definitionId}`, () => {
    if (!lifecycle) return Promise.reject(new Error('문서 보드를 불러올 수 없습니다.'));
    return lifecycle.getBoard(spaceSlug, definitionId);
  });
  const [moving, setMoving] = useState<LifecycleCard | null>(null);
  const returnedCard = board.data?.cards.find((card) => card.id === returnCard)?.id;
  useEffect(() => {
    if (!returnedCard) return;
    const card = document.getElementById(cardElementId(returnedCard));
    card?.focus({ preventScroll: true });
    card?.scrollIntoView({ block: 'nearest', inline: 'nearest' });
  }, [returnedCard]);

  const targetFor = (value: LifecycleBoard, card: LifecycleCard): LifecycleMoveTarget => ({
    current: { definitionId: value.definition.id, stateId: card.stateId, version: card.version },
    definition: value.definition,
    editable: card.editable ?? editable,
  });

  async function refreshMove(): Promise<LifecycleMoveTarget | null> {
    if (!lifecycle || !moving) return null;
    const fresh = await lifecycle.getBoard(spaceSlug, definitionId);
    board.setData(() => fresh);
    const card = fresh.cards.find((card) => card.id === moving.id);
    return card ? targetFor(fresh, card) : null;
  }

  const listLink = (
    <Link className="btn" to={lifecycleHref(spaceSlug)}>
      정의 목록
    </Link>
  );
  if (board.state === 'loading') return <Loading label="문서 보드를 불러오는 중…" />;
  if (board.state === 'error')
    return (
      <>
        {listLink}
        {isNotVisible(board.error) ? (
          <EmptyState title="이 문서 보드를 볼 수 없습니다." />
        ) : (
          <ErrorBox error={board.error} onRetry={board.reload} />
        )}
      </>
    );
  const { definition, cards } = board.data;
  return (
    <>
      <header className="page-header lifecycle-board-header">
        <h1>{definition.name} 문서 보드</h1>
        {editable && (
          <div className="lifecycle-actions">
            <DefinitionWriteLinks spaceSlug={spaceSlug} definition={definition} owner={me.owner} />
          </div>
        )}
      </header>
      <p className="muted lifecycle-board-count">
        이 정의에 연결된 문서 중 내가 볼 수 있는 문서 {cards.length}개
      </p>
      <div className="lifecycle-board-filter">
        <div>
          <div className="field-label">라이프사이클</div>
          {definitions.state === 'loading' && <Loading label="정의 목록을 불러오는 중…" />}
          {definitions.state === 'error' && (
            <ErrorBox error={definitions.error} onRetry={definitions.reload} />
          )}
          <nav className="lifecycle-actions" aria-label="라이프사이클 보드 필터">
            {(definitions.data ?? [definition]).map((entry) => (
              <Link
                key={entry.id}
                className={`btn${entry.id === definitionId ? ' btn-primary' : ''}`}
                aria-current={entry.id === definitionId ? 'page' : undefined}
                to={lifecycleHref(spaceSlug, 'board', entry.id)}
              >
                {entry.name} · {libraryLabel(entry)}
              </Link>
            ))}
          </nav>
        </div>
        {listLink}
      </div>
      <div className="lifecycle-columns" aria-label="상태별 문서" tabIndex={0}>
        {definition.states.map((state) => {
          const column = cards.filter((card) => card.stateId === state.id);
          return (
            <section className="lifecycle-column" key={state.id} aria-label={state.name}>
              <div className="lifecycle-column-header">
                <h2>{state.name}</h2>
                <span className="badge badge-neutral">{column.length}</span>
              </div>
              <p className="muted lifecycle-column-meaning">{state.meaning}</p>
              {column.length === 0 ? (
                <p className="muted">이 상태의 문서가 없습니다.</p>
              ) : (
                <ul className="lifecycle-cards">
                  {column.map((card) => (
                    <li className="lifecycle-card" key={card.id}>
                      <Link
                        id={cardElementId(card.id)}
                        to={documentHref(spaceSlug, card.id)}
                        state={{ lifecycleBoard: { spaceSlug, definitionId } }}
                      >
                        {card.title || '제목 없는 문서'}
                      </Link>
                      {card.excerpt && <p className="muted lifecycle-card-excerpt">{card.excerpt}</p>}
                      {(card.editable ?? editable) && definition.states.length > 1 && (
                        <button
                          type="button"
                          className="btn btn-ghost btn-small"
                          onClick={() => setMoving(card)}
                          aria-label={`${card.title || '제목 없는 문서'} 상태 이동`}
                        >
                          상태 이동
                        </button>
                      )}
                    </li>
                  ))}
                </ul>
              )}
            </section>
          );
        })}
      </div>
      {moving && (
        <LifecycleMoveDialog
          documentId={moving.id}
          title={moving.title || '제목 없는 문서'}
          target={targetFor(board.data, moving)}
          refresh={refreshMove}
          mayMove={moving.editable ?? editable}
          onClose={() => setMoving(null)}
        />
      )}
    </>
  );
}
