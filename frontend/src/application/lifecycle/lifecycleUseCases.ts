import type { LifecycleGateway } from './ports/LifecycleGateway';

export type {
  DocumentLifecycle,
  LifecycleBoard,
  LifecycleCard,
  LifecycleDefinition,
  LifecycleDefinitionInput,
  LifecycleMove,
  LifecycleRemoval,
  LifecycleRemovalImpact,
  LifecycleState,
} from './ports/LifecycleGateway';

export type LifecycleUseCases = LifecycleGateway;

export function createLifecycleUseCases(gateway: LifecycleGateway): LifecycleUseCases {
  return {
    listDefinitions: (space, attachable) => gateway.listDefinitions(space, attachable),
    getDefinition: (space, definition) => gateway.getDefinition(space, definition),
    saveDefinition: (space, input) => gateway.saveDefinition(space, input),
    getBoard: (space, definition) => gateway.getBoard(space, definition),
    getRemovalImpact: (space, definition, state, version) =>
      gateway.getRemovalImpact(space, definition, state, version),
    removeState: (space, definition, state, input) => gateway.removeState(space, definition, state, input),
    getDocumentLifecycle: (document) => gateway.getDocumentLifecycle(document),
    attachDocument: (document, input) => gateway.attachDocument(document, input),
    moveDocument: (document, input) => gateway.moveDocument(document, input),
  };
}
