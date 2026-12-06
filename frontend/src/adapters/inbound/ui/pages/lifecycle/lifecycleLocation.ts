export type LifecycleView = 'detail' | 'board' | 'edit' | 'new' | 'copy';

export function lifecycleHref(
  spaceSlug: string,
  view?: LifecycleView,
  definitionId?: string,
  selected?: { state?: string; card?: string },
): string {
  const params = new URLSearchParams();
  if (view) params.set('view', view);
  if (definitionId) params.set('definition', definitionId);
  if (selected?.state) params.set('state', selected.state);
  if (selected?.card) params.set('card', selected.card);
  const search = params.toString();
  return `/s/${encodeURIComponent(spaceSlug)}/lifecycles${search ? `?${search}` : ''}`;
}

export function lifecycleBoardReturn(routeState: unknown, documentId: string): string | undefined {
  if (typeof routeState !== 'object' || routeState === null || !('lifecycleBoard' in routeState)) return;
  const board = routeState.lifecycleBoard;
  if (typeof board !== 'object' || board === null) return;
  if (!('spaceSlug' in board) || typeof board.spaceSlug !== 'string') return;
  if (!('definitionId' in board) || typeof board.definitionId !== 'string') return;
  return lifecycleHref(board.spaceSlug, 'board', board.definitionId, { card: documentId });
}
