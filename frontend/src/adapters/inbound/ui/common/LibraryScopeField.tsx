import { LIBRARY_SCOPE_LABEL, type LibraryScope } from '../../../../domain/library/libraryScope';

export function LibraryScopeField({
  value,
  onChange,
  disabled = false,
}: {
  value: LibraryScope;
  onChange?: (scope: LibraryScope) => void;
  disabled?: boolean;
}) {
  if (!onChange) {
    return <p className="muted small">사용 범위 · {LIBRARY_SCOPE_LABEL[value]}</p>;
  }
  return (
    <label className="field">
      <span className="field-label">사용 범위</span>
      <select
        className="input"
        value={value}
        disabled={disabled}
        onChange={(event) => onChange(event.target.value === 'global' ? 'global' : 'space')}
      >
        <option value="space">{LIBRARY_SCOPE_LABEL.space}</option>
        <option value="global">{LIBRARY_SCOPE_LABEL.global}</option>
      </select>
    </label>
  );
}
