import { Link } from 'react-router';
import type { LifecycleDefinition } from '../../../../../application/lifecycle/lifecycleUseCases';
import { canEditLibraryEntry } from '../../../../../domain/library/libraryScope';
import { lifecycleHref } from './lifecycleLocation';

export function DefinitionWriteLinks({
  definition,
  owner,
  spaceSlug,
  stateId,
}: {
  definition: LifecycleDefinition;
  owner: boolean;
  spaceSlug: string;
  stateId?: string;
}) {
  return (
    <>
      {canEditLibraryEntry(definition, owner) && (
        <Link className="btn" to={lifecycleHref(spaceSlug, 'edit', definition.id, { state: stateId })}>
          정의 편집
        </Link>
      )}
      <Link className="btn" to={lifecycleHref(spaceSlug, 'copy', definition.id)}>
        {definition.builtIn ? '이 예시 복제' : '정의 복제'}
      </Link>
    </>
  );
}
