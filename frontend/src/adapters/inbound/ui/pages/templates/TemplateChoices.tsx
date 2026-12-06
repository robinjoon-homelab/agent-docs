import { Link } from 'react-router';
import type { TemplateSummary } from '../../../../../application/template/ports/TemplateGateway';
import { LIBRARY_SCOPE_LABEL, libraryScope } from '../../../../../domain/library/libraryScope';
import { useServices } from '../../../../../config/ServicesContext';
import { Dialog } from '../../common/Dialog';
import { ErrorBox, Loading } from '../../common/States';
import type { LoadResult } from '../../hooks/useLoad';
import { useLoad } from '../../hooks/useLoad';
import { TemplatePreviewDialog } from './TemplatePreview';

export function TemplateChoices({
  templates,
  selectedId,
  spaceSlug,
  disabled,
  onSelect,
  onManage,
}: {
  templates: LoadResult<readonly TemplateSummary[]>;
  selectedId: string | null | undefined;
  spaceSlug: string;
  disabled: boolean;
  onSelect: (id: string | null) => void;
  onManage: () => void;
}) {
  const entries = templates.data ?? [];
  const choice = (id: string | null, name: string, scope?: string) => (
    <label className={id === selectedId ? 'selected' : undefined} key={id ?? 'blank'}>
      <input
        type="radio"
        name="new-document-template"
        aria-label={scope ? [name, scope].join(' · ') : undefined}
        checked={id === selectedId}
        onChange={() => onSelect(id)}
      />
      <span>
        <strong>{name}</strong>
        {id === null && <small>본문 없이 시작</small>}
        {scope && <small>{scope}</small>}
      </span>
    </label>
  );
  return (
    <fieldset className="new-document-templates">
      <legend>템플릿</legend>
      <Link
        className="new-document-template-link"
        to={`/s/${encodeURIComponent(spaceSlug)}/templates`}
        aria-disabled={disabled}
        onClick={(event) => {
          if (disabled) event.preventDefault();
          else onManage();
        }}
      >
        템플릿 편집
      </Link>
      {templates.state === 'loading' && <Loading label="템플릿을 불러오는 중…" />}
      {templates.state === 'error' && <ErrorBox error={templates.error} onRetry={templates.reload} />}
      <div className="new-document-template-groups">
        <div className="new-document-template-group">
          <span className="muted">기본 제공 · 모든 스페이스</span>
          {entries.filter((item) => item.builtIn).map((item) => choice(item.id, item.name))}
          {choice(null, '빈 문서')}
        </div>
        <div className="new-document-template-group">
          <span className="muted">사용자 정의</span>
          {entries
            .filter((item) => !item.builtIn)
            .map((item) => choice(item.id, item.name, LIBRARY_SCOPE_LABEL[libraryScope(item)]))}
        </div>
      </div>
    </fieldset>
  );
}

export function ReviewTemplate({
  spaceSlug,
  id,
  onClose,
  onConfirm,
}: {
  spaceSlug: string;
  id: string;
  onClose: () => void;
  onConfirm: (latest: TemplateSummary) => void;
}) {
  const services = useServices();
  const latest = useLoad(`creation-latest-template:${spaceSlug}:${id}`, () =>
    services.templates.get(spaceSlug, id),
  );
  if (latest.state !== 'ready') {
    return (
      <Dialog dismissOnBackdrop open title="최신 본문 확인" onClose={onClose}>
        {latest.state === 'loading' ? <Loading /> : <ErrorBox error={latest.error} onRetry={latest.reload} />}
      </Dialog>
    );
  }
  return (
    <TemplatePreviewDialog
      name={latest.data.name}
      blocks={latest.data.blocks}
      onClose={onClose}
      returnLabel="새 문서로 돌아가기"
      action={
        <button type="button" className="btn btn-primary" onClick={() => onConfirm(latest.data)}>
          이 본문 사용
        </button>
      }
    />
  );
}
