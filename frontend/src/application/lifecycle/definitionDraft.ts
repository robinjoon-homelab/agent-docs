import type { LifecycleDefinition, LifecycleDefinitionInput, LifecycleState } from './ports/LifecycleGateway';

export type DefinitionDraft = Pick<LifecycleDefinition, 'name' | 'states' | 'startStateId'>;

export function asDraft(definition: LifecycleDefinition): DefinitionDraft {
  return { name: definition.name, states: definition.states, startStateId: definition.startStateId };
}

export function copyDefinition(definition: LifecycleDefinition, newId: () => string): DefinitionDraft {
  const states = definition.states.map((state) => ({ ...state, id: newId() }));
  const startIndex = definition.states.findIndex((state) => state.id === definition.startStateId);
  return { name: `${definition.name} 사본`, states, startStateId: states[startIndex]?.id ?? '' };
}

export function definitionInput(
  draft: DefinitionDraft,
  base: LifecycleDefinition | undefined,
): Omit<LifecycleDefinitionInput, 'opId'> | null {
  const name = draft.name.trim();
  const states = draft.states.map((state) => ({
    ...state,
    name: state.name.trim(),
    meaning: state.meaning.trim(),
  }));
  if (!name || states.some((state) => !state.name || !state.meaning)) return null;
  if (!states.some((state) => state.id === draft.startStateId)) return null;
  return { id: base?.id, baseVersion: base?.version, name, states, startStateId: draft.startStateId };
}

export function reorderStates(
  states: readonly LifecycleState[],
  stateId: string,
  offset: -1 | 1,
): readonly LifecycleState[] {
  const index = states.findIndex((state) => state.id === stateId);
  const state = states[index];
  const next = states[index + offset];
  if (!state || !next) return states;
  const ordered = states.slice();
  ordered[index] = next;
  ordered[index + offset] = state;
  return ordered;
}

export function withoutState(draft: DefinitionDraft, stateId: string, destination?: string): DefinitionDraft {
  return {
    ...draft,
    states: draft.states.filter((state) => state.id !== stateId),
    startStateId: draft.startStateId === stateId ? (destination ?? '') : draft.startStateId,
  };
}
