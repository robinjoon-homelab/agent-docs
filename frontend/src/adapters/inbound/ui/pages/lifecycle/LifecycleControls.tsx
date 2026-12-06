import { useId, useRef } from 'react';
import type {
  LifecycleDefinition,
  LifecycleState,
} from '../../../../../application/lifecycle/lifecycleUseCases';

export function startState(definition: LifecycleDefinition): LifecycleState | undefined {
  return definition.states.find((state) => state.id === definition.startStateId);
}

export function StateChoices({
  label,
  states,
  startId,
  currentId,
  selectedId,
  disabled,
  onChange,
}: {
  label: string;
  states: readonly LifecycleState[];
  startId?: string;
  currentId?: string;
  selectedId: string | null;
  disabled?: boolean;
  onChange: (id: string) => void;
}) {
  const groupId = useId();
  return (
    <fieldset className="lifecycle-choices" disabled={disabled}>
      <legend className="field-label">{label}</legend>
      {states.map((state) => (
        <label className="lifecycle-choice" key={state.id}>
          <input
            type="radio"
            name={groupId}
            checked={state.id === selectedId}
            onChange={() => onChange(state.id)}
          />
          <span>
            <strong>
              {state.name}
              {state.id === startId && ' · 시작'}
              {state.id === currentId && ' · 현재'}
            </strong>
            <span className="muted">{state.meaning}</span>
          </span>
        </label>
      ))}
    </fieldset>
  );
}

/** Retries for the same request reuse its key, including when the server committed before the response was lost. */
export function useLifecycleOperationId() {
  const request = useRef<{ fingerprint: string; id: string } | null>(null);
  return (payload: object) => {
    const fingerprint = JSON.stringify(payload);
    if (request.current?.fingerprint !== fingerprint) {
      request.current = { fingerprint, id: crypto.randomUUID() };
    }
    return request.current.id;
  };
}
