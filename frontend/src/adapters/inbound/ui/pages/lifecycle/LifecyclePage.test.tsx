// @vitest-environment jsdom
import { cleanup, fireEvent, render, screen, within } from '@testing-library/react';
import { MemoryRouter, Route, Routes } from 'react-router';
import { afterEach, beforeEach, describe, expect, it } from 'vitest';
import type {
  LifecycleBoard,
  LifecycleDefinition,
} from '../../../../../application/lifecycle/lifecycleUseCases';
import type { LifecycleGateway } from '../../../../../application/lifecycle/ports/LifecycleGateway';
import { ApiError } from '../../../../../application/shared/ports/errors';
import { fakeServicesOf } from '../../../../../config/fakeServices';
import { ServicesProvider } from '../../../../../config/ServicesContext';
import { MemoryStore } from '../../../../outbound/memory/shared/store';
import { SessionProvider } from '../../app/SessionContext';
import { LifecyclePage } from './LifecyclePage';

const stored: LifecycleDefinition = {
  id: 'definition',
  version: 8,
  name: '기사 준비',
  builtIn: false,
  startStateId: 'collect',
  states: [
    { id: 'collect', name: '수집', meaning: '취재 자료를 모은다.' },
    { id: 'fact-check', name: '사실 확인', meaning: '출처별로 교차 검증한다.' },
    { id: 'release', name: '발행', meaning: '검증한 내용을 공개한다.' },
  ],
};

const card = { id: 'article', stateId: 'fact-check', title: '인터뷰 원고', version: 2, editable: true };
const me = { userId: 'editor', login: 'editor', name: '편집자', avatarUrl: '', owner: false };

function setup(view: string, overrides: Partial<LifecycleGateway> = {}) {
  const store = new MemoryStore(me);
  store.spaces = [
    {
      id: 'space',
      slug: 'editorial',
      name: '편집부',
      description: '',
      links: [],
      createdAt: '2026-01-01T00:00:00Z',
      archivedAt: null,
      lastActivityAt: null,
      documentCount: 1,
      permission: 'edit',
    },
  ];
  const lifecycle: LifecycleGateway = {
    listDefinitions: () => Promise.resolve([stored]),
    getDefinition: () => Promise.resolve(stored),
    getBoard: () => Promise.resolve({ definition: stored, cards: [card] }),
    getDocumentLifecycle: () => Promise.resolve(null),
    getRemovalImpact: () => Promise.resolve({ affectedCount: 1, impactToken: 'preview-token' }),
    saveDefinition: () => Promise.resolve(stored),
    removeState: () => Promise.resolve(stored),
    attachDocument: () => Promise.resolve(),
    moveDocument: () => Promise.resolve(),
    ...overrides,
  };
  render(
    <ServicesProvider services={{ ...fakeServicesOf(store, 'UTC'), lifecycle }}>
      <SessionProvider session={{ me, inboxVersion: 0, refreshInbox: () => undefined }}>
        <MemoryRouter initialEntries={[`/s/editorial/lifecycles?${view}`]}>
          <Routes>
            <Route path="/s/:space/lifecycles" element={<LifecyclePage />} />
          </Routes>
        </MemoryRouter>
      </SessionProvider>
    </ServicesProvider>,
  );
}

beforeEach(() => {
  if (typeof HTMLDialogElement.prototype.showModal !== 'function') {
    HTMLDialogElement.prototype.showModal = function showModal() {
      this.setAttribute('open', '');
    };
  }
  if (typeof HTMLDialogElement.prototype.close !== 'function') {
    HTMLDialogElement.prototype.close = function close() {
      this.removeAttribute('open');
    };
  }
});
afterEach(cleanup);

describe('라이프사이클 화면', () => {
  it('편집자는 전역 원본을 읽고 로컬 사본을 만들 수 있다', async () => {
    const shared: LifecycleDefinition = { ...stored, scope: 'global' };
    setup('view=edit&definition=definition', { getDefinition: () => Promise.resolve(shared) });
    await screen.findByText(/사용자 정의 · 모든 스페이스/);
    expect(screen.queryByRole('link', { name: '정의 편집' })).toBeNull();
    expect(screen.queryByRole('button', { name: '정의 저장' })).toBeNull();
    fireEvent.click(screen.getByRole('link', { name: '정의 복제' }));
    await screen.findByText('사용 범위 · 현재 스페이스');
    expect(screen.queryByRole('combobox', { name: '사용 범위' })).toBeNull();
    expect(screen.getByRole('button', { name: '정의 저장' })).toBeDefined();
  });

  it('일괄 제거를 취소하고 다시 확정해도 편집 중인 이름과 다른 상태의 입력을 보존한다', async () => {
    let saved = stored;
    setup('view=edit&definition=definition&state=fact-check', {
      getDefinition: () => Promise.resolve(saved),
      getBoard: () => Promise.resolve({ definition: saved, cards: [card] }),
      removeState: (_, __, stateId, command) => {
        if (command.destinationId !== 'release' || command.impactToken !== 'preview-token') {
          return Promise.reject(new ApiError('invalid', 400, '제거 조건이 다릅니다.'));
        }
        saved = { ...saved, version: 9, states: saved.states.filter((state) => state.id !== stateId) };
        return Promise.resolve(saved);
      },
    });

    fireEvent.change(await screen.findByRole('textbox', { name: '정의 이름' }), {
      target: { value: '기사 준비 개정' },
    });
    fireEvent.click(screen.getByRole('button', { name: '발행' }));
    fireEvent.change(screen.getByRole('textbox', { name: '상태의 의미' }), {
      target: { value: '교열을 마치고 공개한다.' },
    });
    fireEvent.click(screen.getByRole('button', { name: '사실 확인' }));
    fireEvent.click(screen.getByRole('button', { name: '상태 제거' }));
    await screen.findByText('이 상태의 문서 1개를 모두 옮깁니다.');
    expect(
      within(screen.getByRole('dialog')).getByRole<HTMLButtonElement>('button', {
        name: '목적지를 선택하세요',
      }).disabled,
    ).toBe(true);
    fireEvent.click(screen.getByRole('radio', { name: /발행/ }));
    fireEvent.click(screen.getByRole('button', { name: '취소' }));
    expect(screen.getByRole('button', { name: '사실 확인' })).toBeDefined();
    expect(screen.getByRole<HTMLInputElement>('textbox', { name: '정의 이름' }).value).toBe('기사 준비 개정');

    fireEvent.click(screen.getByRole('button', { name: '상태 제거' }));
    fireEvent.click(await screen.findByRole('radio', { name: /발행/ }));
    fireEvent.click(screen.getByRole('button', { name: /1개 문서를 발행/ }));
    await screen.findByDisplayValue('교열을 마치고 공개한다.');
    expect(screen.queryByRole('button', { name: '사실 확인' })).toBeNull();
    expect(screen.getByRole<HTMLInputElement>('textbox', { name: '정의 이름' }).value).toBe('기사 준비 개정');
  });

  it('오래된 이동을 거절하면 최신 현재점과 모든 목적지를 다시 표시한다', async () => {
    let board: LifecycleBoard = { definition: stored, cards: [card] };
    setup('view=board&definition=definition', {
      getBoard: () => Promise.resolve(board),
      moveDocument: (_, command) => {
        if (command.version === 2) {
          board = { ...board, cards: [{ ...card, stateId: 'collect', version: 3 }] };
          return Promise.reject(new ApiError('conflict', 409, '현재 상태가 다릅니다.'));
        }
        board = { ...board, cards: [{ ...card, stateId: command.destinationId, version: 4 }] };
        return Promise.resolve();
      },
    });

    fireEvent.click(await screen.findByRole('button', { name: '인터뷰 원고 상태 이동' }));
    fireEvent.click(screen.getByRole('radio', { name: /발행/ }));
    fireEvent.click(screen.getByRole('button', { name: '상태 이동' }));
    const latest = await screen.findByRole<HTMLInputElement>('radio', { name: /수집 · 시작 · 현재/ });
    expect(latest.checked).toBe(true);
    expect(screen.getAllByRole('radio')).toHaveLength(3);
    expect(
      within(screen.getByRole('region', { name: '수집' })).getByRole('link', { name: card.title }),
    ).toBeDefined();

    fireEvent.click(screen.getByRole('radio', { name: /발행/ }));
    fireEvent.click(screen.getByRole('button', { name: '상태 이동' }));
    const destination = screen.getByRole('region', { name: '발행' });
    expect(await within(destination).findByRole('link', { name: card.title })).toBeDefined();
    expect(screen.getAllByRole('link', { name: card.title })).toHaveLength(1);
  });
});
