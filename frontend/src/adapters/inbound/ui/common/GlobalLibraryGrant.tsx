export function GlobalLibraryGrant({
  checked,
  onChange,
}: {
  checked: boolean;
  onChange: (checked: boolean) => void;
}) {
  return (
    <div className="field">
      <label className="checkbox-row">
        <input type="checkbox" checked={checked} onChange={(event) => onChange(event.target.checked)} />
        전역 라이브러리 관리
      </label>
      <p className="muted small">
        모든 스페이스에서 쓰는 템플릿·라이프사이클 원본을 만들고 수정할 수 있습니다. 문서 접근 범위는
        그대로입니다.
      </p>
    </div>
  );
}
