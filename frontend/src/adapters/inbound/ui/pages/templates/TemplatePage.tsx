import { useLayoutEffect, useRef, useState } from 'react';
import { useParams } from 'react-router';
import type {
  DocumentTemplate,
  TemplateSummary,
} from '../../../../../application/template/ports/TemplateGateway';
import { useServices } from '../../../../../config/ServicesContext';
import { canEditLibraryEntry, libraryLabel } from '../../../../../domain/library/libraryScope';
import { canEdit, effectivePermission } from '../../../../../domain/space/permission';
import type { Space } from '../../../../../domain/space/space';
import { useSession } from '../../app/SessionContext';
import { useShell } from '../../app/ShellContext';
import { Dialog } from '../../common/Dialog';
import { ErrorBox, Loading, LoadError } from '../../common/States';
import { useLoad } from '../../hooks/useLoad';
import { usePageTitle } from '../../hooks/usePageTitle';
import { useSpace } from '../../hooks/useSpace';
import { TemplateEditor } from './TemplateEditor';
import { TemplatePreviewDialog } from './TemplatePreview';

type TemplateAction =
  { readonly kind: 'new' } | { readonly kind: 'view' | 'copy' | 'edit'; readonly template: TemplateSummary };

function TemplateSection({
  title,
  templates,
  editable,
  manageGlobal,
  onSelect,
  onCreateDocument,
}: {
  title: string;
  templates: readonly TemplateSummary[];
  editable: boolean;
  manageGlobal: boolean;
  onSelect: (action: TemplateAction) => void;
  onCreateDocument: (id: string) => void;
}) {
  return (
    <section className="template-list-section">
      <h2>{title}</h2>
      {templates.length === 0 ? (
        <p className="muted">표시할 템플릿이 없습니다.</p>
      ) : (
        <div className="template-list">
          {templates.map((template) => (
            <div className="template-list-row" key={template.id}>
              <div>
                <strong>{template.name}</strong>
                <div className="muted small">{libraryLabel(template)}</div>
              </div>
              <div className="template-list-actions">
                <button
                  className="btn btn-small"
                  type="button"
                  onClick={() => onSelect({ kind: 'view', template })}
                >
                  본문 보기
                </button>
                {editable && (
                  <>
                    {canEditLibraryEntry(template, manageGlobal) && (
                      <button
                        className="btn btn-small"
                        type="button"
                        onClick={() => onSelect({ kind: 'edit', template })}
                      >
                        본문 편집
                      </button>
                    )}
                    <button
                      className="btn btn-small"
                      type="button"
                      onClick={() => onSelect({ kind: 'copy', template })}
                    >
                      이 템플릿 복제
                    </button>
                    <button
                      className="btn btn-small"
                      type="button"
                      onClick={() => onCreateDocument(template.id)}
                    >
                      이 템플릿으로 새 문서
                    </button>
                  </>
                )}
              </div>
            </div>
          ))}
        </div>
      )}
    </section>
  );
}

function TemplateDetails({
  space,
  action,
  editable,
  manageGlobal,
  onClose,
  onSaved,
}: {
  space: Space;
  action: Exclude<TemplateAction, { kind: 'new' }>;
  editable: boolean;
  manageGlobal: boolean;
  onClose: () => void;
  onSaved: (template: DocumentTemplate) => void;
}) {
  const { templates } = useServices();
  const { id, version } = action.template;
  const body = useLoad(`template:${space.slug}:${id}:${version}`, () =>
    templates.get(space.slug, id, version),
  );
  if (body.state !== 'ready') {
    return (
      <Dialog dismissOnBackdrop open title="템플릿 본문" onClose={onClose}>
        {body.state === 'loading' ? <Loading /> : <ErrorBox error={body.error} onRetry={body.reload} />}
      </Dialog>
    );
  }
  if (
    action.kind === 'view' ||
    !editable ||
    (action.kind === 'edit' && !canEditLibraryEntry(body.data, manageGlobal))
  ) {
    return (
      <TemplatePreviewDialog
        name={body.data.name}
        blocks={body.data.blocks}
        onClose={onClose}
        returnLabel="목록으로 돌아가기"
      />
    );
  }
  return (
    <TemplateEditor
      space={space}
      source={body.data}
      copy={action.kind === 'copy'}
      manageGlobal={manageGlobal}
      onClose={onClose}
      onSaved={onSaved}
    />
  );
}

function TemplateLibrary({ space }: { space: Space }) {
  const { me } = useSession();
  const shell = useShell();
  const services = useServices();
  const templates = useLoad(`templates:${space.slug}`, () => services.templates.list(space.slug));
  const [action, setAction] = useState<TemplateAction | null>(null);
  const [saved, setSaved] = useState<string | null>(null);
  const library = useRef<HTMLDivElement>(null);
  const origin = useRef<{ main: HTMLElement; top: number } | null>(null);
  const editable = canEdit(effectivePermission(space.permission, me.owner));
  const editing = action !== null && action.kind !== 'view' && editable;
  useLayoutEffect(() => {
    if (origin.current === null) return;
    origin.current.main.scrollTop = editing ? 0 : origin.current.top;
    if (!editing) origin.current = null;
  }, [editing]);
  const close = () => setAction(null);
  const open = (next: TemplateAction) => {
    const main = library.current?.closest<HTMLElement>('.app-main');
    if (next.kind !== 'view' && main) origin.current = { main, top: main.scrollTop };
    setSaved(null);
    setAction(next);
  };
  const onSaved = (template: DocumentTemplate) => {
    templates.setData((current) =>
      current.some((item) => item.id === template.id)
        ? current.map((item) => (item.id === template.id ? template : item))
        : [...current, template],
    );
    setSaved(template.name);
    close();
  };
  const createDocument = (id: string) => shell.openNewDocument(space.slug, '', id);
  if (templates.state === 'error') return <LoadError error={templates.error} onRetry={templates.reload} />;
  return (
    <>
      <div className="page template-library" ref={library} hidden={editing}>
        <header className="page-header template-page-heading">
          <div>
            <p className="muted">{space.name} / 라이브러리</p>
            <h1>템플릿</h1>
            <p className="muted">일반 문서처럼 작성한 본문을 템플릿으로 저장해 새 문서에 사용합니다.</p>
          </div>
          {editable && (
            <button className="btn btn-primary" type="button" onClick={() => open({ kind: 'new' })}>
              새 템플릿 만들기
            </button>
          )}
        </header>
        {saved !== null && <p role="status">‘{saved}’ 템플릿을 저장했습니다.</p>}
        {templates.state === 'loading' ? (
          <Loading label="템플릿을 불러오는 중…" />
        ) : (
          <>
            <TemplateSection
              title="기본 제공"
              templates={templates.data.filter((item) => item.builtIn)}
              editable={editable}
              manageGlobal={me.owner}
              onSelect={open}
              onCreateDocument={createDocument}
            />
            <TemplateSection
              title="사용자 정의"
              templates={templates.data.filter((item) => !item.builtIn)}
              editable={editable}
              manageGlobal={me.owner}
              onSelect={open}
              onCreateDocument={createDocument}
            />
          </>
        )}
      </div>
      {action?.kind === 'new' && editable && (
        <TemplateEditor space={space} manageGlobal={me.owner} onClose={close} onSaved={onSaved} />
      )}
      {action && action.kind !== 'new' && (
        <TemplateDetails
          key={`${action.kind}:${action.template.id}`}
          space={space}
          action={action}
          editable={editable}
          manageGlobal={me.owner}
          onClose={close}
          onSaved={onSaved}
        />
      )}
    </>
  );
}

export function TemplatePage({ spaceSlug }: { spaceSlug?: string } = {}) {
  const params = useParams();
  const slug = spaceSlug ?? params.spaceSlug ?? params.space ?? '';
  const space = useSpace(slug);
  usePageTitle('템플릿');
  if (space.state === 'loading') return <Loading />;
  if (space.state === 'error') return <LoadError error={space.error} onRetry={space.reload} />;
  return <TemplateLibrary key={space.data.id} space={space.data} />;
}
