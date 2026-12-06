// @vitest-environment jsdom
import { cleanup, fireEvent, render, screen, within } from '@testing-library/react';
import { MemoryRouter, Route, Routes } from 'react-router';
import { afterEach, describe, expect, it } from 'vitest';
import type { LifecycleUseCases } from '../../../../application/lifecycle/lifecycleUseCases';
import { ApiError } from '../../../../application/shared/ports/errors';
import { ok } from '../../../../application/shared/result';
import type { DocumentTemplate } from '../../../../application/template/ports/TemplateGateway';
import type { Services } from '../../../../config/ServicesContext';
import { ServicesProvider } from '../../../../config/ServicesContext';
import { fakeServicesOf } from '../../../../config/fakeServices';
import { document, paragraph } from '../../../../test-support/fixtures';
import type { AgentDocument } from '../../../../domain/document/document';
import { seededStore } from '../../../outbound/memory/shared/seed';
import { NewDocumentDialog } from './NewDocumentDialog';
import { ShellProvider } from './ShellContext';

const template: DocumentTemplate = {
  id: 'starter',
  version: 7,
  name: '기록 양식',
  builtIn: true,
  blocks: [paragraph('template-paragraph', '작성할 내용')],
};

const definition = {
  id: 'review-process',
  version: 3,
  name: '초안 검토',
  builtIn: false,
  startStateId: 'ready',
  states: [{ id: 'ready', name: '준비', meaning: '검토할 내용을 정리합니다.' }],
};
const alternate = {
  ...definition,
  id: 'publish-process',
  name: '발행 검토',
  states: [{ id: 'ready', name: '준비', meaning: '발행할 내용을 정리합니다.' }],
};
const builtIn = { ...definition, id: 'built-in', name: '자료 읽기', builtIn: true };

const ignore = () => undefined;
const unsupported = () => Promise.reject(new Error('지원하지 않는 테스트 경로입니다.'));

const lifecycle: LifecycleUseCases = {
  listDefinitions: (_space, attachable) =>
    Promise.resolve(attachable ? [definition, alternate] : [builtIn, definition, alternate]),
  getDefinition: unsupported,
  saveDefinition: unsupported,
  getBoard: unsupported,
  getRemovalImpact: unsupported,
  removeState: unsupported,
  getDocumentLifecycle: unsupported,
  attachDocument: unsupported,
  moveDocument: unsupported,
};

if (typeof HTMLDialogElement.prototype.showModal !== 'function') {
  HTMLDialogElement.prototype.showModal = function showModal() {
    this.open = true;
  };
}

afterEach(cleanup);

function renderDialog(services: Services, created: AgentDocument) {
  render(
    <ServicesProvider services={services}>
      <ShellProvider
        shell={{
          spaces: [],
          currentSpaceSlug: created.space.slug,
          refreshSpaces: ignore,
          refreshTree: ignore,
          treeVersion: 0,
          openPalette: ignore,
          openNewDocument: ignore,
          railCollapsed: false,
          setRailCollapsed: ignore,
        }}
      >
        <MemoryRouter>
          <Routes>
            <Route
              path="/"
              element={
                <NewDocumentDialog
                  spaceSlug={created.space.slug}
                  initialPath="notes/"
                  onClose={ignore}
                  onCreated={ignore}
                />
              }
            />
            <Route path="/s/:space/d/:id" element={<h1>{created.title}</h1>} />
          </Routes>
        </MemoryRouter>
      </ShellProvider>
    </ServicesProvider>,
  );
}

describe('NewDocumentDialog', () => {
  it('keeps the lifecycle through preview and template changes, then opens the created document', async () => {
    const fake = fakeServicesOf(seededStore(), 'Asia/Seoul');
    const created = document({ id: 'created', title: '제목 없는 문서' });
    const services = {
      ...fake,
      templates: {
        ...fake.templates,
        list: () => Promise.resolve([template]),
        get: () => Promise.resolve(template),
      },
      lifecycle,
      documents: {
        ...fake.documents,
        create: (
          space: string,
          path: unknown,
          title: unknown,
          options?: {
            parentPath?: string;
            lifecycle?: { definitionId: string; version: number };
            template?: unknown;
          },
        ) =>
          space === created.space.slug &&
          path === undefined &&
          title === undefined &&
          options?.parentPath === 'notes' &&
          options.lifecycle?.definitionId === definition.id &&
          options.lifecycle.version === definition.version &&
          options.template === undefined
            ? Promise.resolve(ok(created))
            : Promise.reject(new Error('새 문서 선택값이 전달되지 않았습니다.')),
      },
    };
    renderDialog(services, created);

    await screen.findByText('작성할 내용');
    fireEvent.click(screen.getByRole('button', { name: '라이프사이클 선택' }));
    fireEvent.click(await screen.findByRole('button', { name: '초안 검토 · 사용자 정의 · 현재 스페이스' }));
    expect(screen.getByText('검토할 내용을 정리합니다.')).toBeDefined();
    expect(screen.queryByText('발행할 내용을 정리합니다.')).toBeNull();
    expect(screen.queryByText('자료 읽기')).toBeNull();
    fireEvent.click(screen.getByRole('button', { name: '이 정의로 시작' }));
    fireEvent.click(screen.getByRole('button', { name: '선택 변경' }));
    fireEvent.click(await screen.findByRole('button', { name: '발행 검토 · 사용자 정의 · 현재 스페이스' }));
    expect(screen.getByText('발행할 내용을 정리합니다.')).toBeDefined();
    fireEvent.click(screen.getByRole('button', { name: /정의 목록으로/ }));
    const chooser = screen.getByRole('dialog', { name: '라이프사이클 선택' });
    expect(
      within(chooser)
        .getByRole('button', { name: '초안 검토 · 사용자 정의 · 현재 스페이스' })
        .getAttribute('aria-current'),
    ).toBe('true');
    fireEvent.click(within(chooser).getByRole('button', { name: '취소' }));
    fireEvent.click(screen.getByRole('button', { name: '전체 본문 보기' }));
    const preview = screen.getByRole('dialog', { name: '본문 미리보기' });
    expect(within(preview).getByText('작성할 내용')).toBeDefined();
    expect(within(preview).getByText('라이프사이클 · 초안 검토')).toBeDefined();
    fireEvent.click(within(preview).getByRole('button', { name: '새 문서로 돌아가기' }));
    fireEvent.click(screen.getByRole('radio', { name: /빈 문서/ }));
    expect(screen.getByText('초안 검토 · 준비에서 시작')).toBeDefined();
    fireEvent.click(screen.getByRole('button', { name: '문서 만들기' }));
    expect(await screen.findByRole('heading', { name: '제목 없는 문서' })).toBeDefined();
  });

  it('offers a true empty choice when only the library has a built in definition', async () => {
    const fake = fakeServicesOf(seededStore(), 'Asia/Seoul');
    const created = document({ id: 'created', title: '제목 없는 문서' });
    renderDialog(
      {
        ...fake,
        lifecycle: {
          ...lifecycle,
          listDefinitions: (_space, attachable) => Promise.resolve(attachable ? [] : [builtIn]),
        },
      },
      created,
    );
    fireEvent.click(screen.getByRole('button', { name: '라이프사이클 선택' }));
    expect(
      await screen.findByText('저장된 정의가 없습니다. 연결 없이 문서를 만들 수 있습니다.'),
    ).toBeDefined();
    const chooser = screen.getByRole('dialog', { name: '라이프사이클 선택' });
    expect(within(chooser).queryByText('자료 읽기')).toBeNull();
    expect(within(chooser).queryByRole('button', { name: '이 정의로 시작' })).toBeNull();
  });

  it('requires an explicit selection of a new template version after creation conflicts', async () => {
    const fake = fakeServicesOf(seededStore(), 'Asia/Seoul');
    const latest = { ...template, version: template.version + 1, blocks: [paragraph('p', '새 판본의 본문')] };
    const created = document({ id: 'created', title: '새 기록 양식' });
    const services: Services = {
      ...fake,
      templates: {
        ...fake.templates,
        list: () => Promise.resolve([template]),
        get: (_space, _id, version) => Promise.resolve(version === template.version ? template : latest),
      },
      documents: {
        ...fake.documents,
        create: (_space, _path, _title, options) =>
          options?.template?.version === latest.version
            ? Promise.resolve(ok(created))
            : Promise.reject(new ApiError('conflict', 409, '선택한 템플릿의 판본이 바뀌었습니다.')),
      },
    };
    renderDialog(services, created);
    await screen.findByText('작성할 내용');
    fireEvent.click(screen.getByRole('button', { name: '문서 만들기' }));
    const review = await screen.findByRole('button', { name: '최신 본문 확인' });
    expect(screen.queryByRole('heading', { name: created.title })).toBeNull();
    expect(screen.getByText('작성할 내용')).toBeDefined();
    fireEvent.click(review);
    await screen.findByText('새 판본의 본문');
    fireEvent.click(screen.getByRole('button', { name: '이 본문 사용' }));
    await screen.findByText('새 판본의 본문');
    fireEvent.click(screen.getByRole('button', { name: '문서 만들기' }));
    expect(await screen.findByRole('heading', { name: created.title })).toBeDefined();
  });
});
