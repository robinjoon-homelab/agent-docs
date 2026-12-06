import { Link, useParams, useSearchParams } from 'react-router';
import type { LifecycleDefinition } from '../../../../../application/lifecycle/lifecycleUseCases';
import { isNotVisible } from '../../../../../application/shared/ports/errors';
import { useServices } from '../../../../../config/ServicesContext';
import { canEditLibraryEntry, libraryLabel } from '../../../../../domain/library/libraryScope';
import { canEdit, effectivePermission } from '../../../../../domain/space/permission';
import type { Space } from '../../../../../domain/space/space';
import { useSession } from '../../app/SessionContext';
import { useSpacePermissions } from '../../app/SpacePermissionsContext';
import { EmptyState, ErrorBox, Loading, LoadError } from '../../common/States';
import { useLoad } from '../../hooks/useLoad';
import { usePageTitle } from '../../hooks/usePageTitle';
import { useSpace } from '../../hooks/useSpace';
import { LifecycleBoardPage } from './LifecycleBoardPage';
import { startState } from './LifecycleControls';
import { DefinitionWriteLinks } from './DefinitionWriteLinks';
import { LifecycleEditor } from './LifecycleEditor';
import { lifecycleHref } from './lifecycleLocation';
import './lifecycle.css';

export function LifecyclePage({ spaceSlug }: { spaceSlug?: string } = {}) {
  const params = useParams();
  const space = useSpace(spaceSlug ?? params.spaceSlug ?? params.space ?? '');
  usePageTitle('라이프사이클');
  if (space.state === 'loading') return <Loading />;
  if (space.state === 'error') return <LoadError error={space.error} onRetry={space.reload} />;
  return <LifecycleSpace key={space.data.id} space={space.data} />;
}

function LifecycleSpace({ space }: { space: Space }) {
  const { lifecycle } = useServices();
  const { me } = useSession();
  const { grants } = useSpacePermissions();
  const [params] = useSearchParams();
  const editable = canEdit(grants.get(space.id) ?? effectivePermission(space.permission, me.owner));
  const definitionId = params.get('definition');
  const view = params.get('view');
  const list = useLoad(`lifecycle-definitions:${space.slug}`, () =>
    lifecycle ? lifecycle.listDefinitions(space.slug) : Promise.resolve([]),
  );

  return (
    <div className="page lifecycle-page">
      <nav className="lifecycle-crumbs muted small" aria-label="위치">
        <Link to={`/s/${encodeURIComponent(space.slug)}`}>{space.name}</Link>
        {' / 라이브러리 / '}
        <Link to={lifecycleHref(space.slug)}>라이프사이클</Link>
        {view === 'board'
          ? ' / 문서 보드'
          : view === 'edit' || view === 'new' || view === 'copy'
            ? ' / 정의 편집'
            : ''}
      </nav>
      {view === 'board' && definitionId ? (
        <LifecycleBoardPage
          key={definitionId}
          spaceSlug={space.slug}
          definitionId={definitionId}
          definitions={list}
          editable={editable}
          returnCard={params.get('card')}
        />
      ) : view === 'new' && editable && lifecycle ? (
        <LifecycleEditor key="new" spaceSlug={space.slug} manageGlobal={me.owner} onSaved={list.reload} />
      ) : definitionId ? (
        <DefinitionView
          key={`${definitionId}:${view}`}
          spaceSlug={space.slug}
          definitionId={definitionId}
          editable={editable}
          view={view}
          selectedId={params.get('state')}
          onSaved={list.reload}
        />
      ) : (
        <>
          <header className="page-header">
            <h1>라이프사이클</h1>
            {editable && lifecycle && (
              <Link className="btn btn-primary" to={lifecycleHref(space.slug, 'new')}>
                새 정의 만들기
              </Link>
            )}
          </header>
          {list.state === 'loading' && <Loading />}
          {list.state === 'error' && <ErrorBox error={list.error} onRetry={list.reload} />}
          {list.state === 'ready' && (
            <DefinitionList spaceSlug={space.slug} definitions={list.data} editable={editable} />
          )}
        </>
      )}
    </div>
  );
}

function DefinitionList({
  spaceSlug,
  definitions,
  editable,
}: {
  spaceSlug: string;
  definitions: readonly LifecycleDefinition[];
  editable: boolean;
}) {
  const { me } = useSession();
  if (definitions.length === 0) return <EmptyState title="라이프사이클 정의가 없습니다." />;
  return (
    <ul className="lifecycle-definition-list">
      {definitions.map((definition) => (
        <li className="card lifecycle-definition-row" key={definition.id}>
          <div>
            <h2>
              <Link to={lifecycleHref(spaceSlug, 'detail', definition.id)}>{definition.name}</Link>
            </h2>
            <p className="muted">
              {libraryLabel(definition)} · 시작 상태 · {startState(definition)?.name}
            </p>
            <ul className="lifecycle-state-links" aria-label={`${definition.name} 상태`}>
              {definition.states.map((state) => (
                <li key={state.id}>
                  <Link to={lifecycleHref(spaceSlug, 'detail', definition.id, { state: state.id })}>
                    {state.name}
                  </Link>
                </li>
              ))}
            </ul>
          </div>
          <div className="lifecycle-actions">
            <Link className="btn" to={lifecycleHref(spaceSlug, 'board', definition.id)}>
              보드 열기
            </Link>
            {editable && (
              <DefinitionWriteLinks spaceSlug={spaceSlug} definition={definition} owner={me.owner} />
            )}
          </div>
        </li>
      ))}
    </ul>
  );
}

function DefinitionView({
  spaceSlug,
  definitionId,
  editable,
  view,
  selectedId,
  onSaved,
}: {
  spaceSlug: string;
  definitionId: string;
  editable: boolean;
  view: string | null;
  selectedId: string | null;
  onSaved: () => void;
}) {
  const { lifecycle } = useServices();
  const { me } = useSession();
  const loaded = useLoad(`lifecycle-definition:${spaceSlug}:${definitionId}`, () => {
    if (!lifecycle) return Promise.reject(new Error('라이프사이클을 불러올 수 없습니다.'));
    return lifecycle.getDefinition(spaceSlug, definitionId);
  });
  const back = (
    <Link className="btn" to={lifecycleHref(spaceSlug)}>
      ‹ 정의 목록
    </Link>
  );
  if (loaded.state === 'loading') return <Loading />;
  if (loaded.state === 'error')
    return (
      <>
        {back}
        {isNotVisible(loaded.error) ? (
          <EmptyState title="이 정의를 볼 수 없습니다." />
        ) : (
          <ErrorBox error={loaded.error} onRetry={loaded.reload} />
        )}
      </>
    );
  const definition = loaded.data;
  if (editable && (view === 'copy' || (view === 'edit' && canEditLibraryEntry(definition, me.owner)))) {
    return (
      <LifecycleEditor
        spaceSlug={spaceSlug}
        definition={definition}
        copy={view === 'copy'}
        manageGlobal={me.owner}
        selectedId={selectedId}
        onSaved={onSaved}
      />
    );
  }
  const selected = definition.states.find((state) => state.id === selectedId);

  return (
    <>
      <div className="lifecycle-detail-back">{back}</div>
      <header className="page-header">
        <h1>{definition.name}</h1>
        <div className="lifecycle-actions">
          <Link className="btn" to={lifecycleHref(spaceSlug, 'board', definition.id)}>
            문서 보드
          </Link>
          {editable && (
            <DefinitionWriteLinks
              spaceSlug={spaceSlug}
              definition={definition}
              owner={me.owner}
              stateId={selected?.id}
            />
          )}
        </div>
      </header>
      <p className="lifecycle-start-summary">
        {libraryLabel(definition)} · 시작 상태 · {startState(definition)?.name}
      </p>
      <ul className="lifecycle-definition-list lifecycle-detail-states">
        {definition.states.map((state) => (
          <li key={state.id}>
            <Link
              className="lifecycle-choice lifecycle-detail-choice"
              to={lifecycleHref(spaceSlug, 'detail', definition.id, { state: state.id })}
              aria-current={(selected?.id ?? definition.startStateId) === state.id ? 'true' : undefined}
              replace
            >
              <strong>
                {state.name}
                {state.id === definition.startStateId && ' · 시작'}
              </strong>
              <span className="muted">{state.meaning}</span>
            </Link>
          </li>
        ))}
      </ul>
    </>
  );
}
