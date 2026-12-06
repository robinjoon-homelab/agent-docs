// @vitest-environment jsdom
import { cleanup, fireEvent, render, screen, within } from '@testing-library/react';
import { MemoryRouter } from 'react-router';
import { afterEach, describe, expect, it } from 'vitest';
import { ApiError } from '../../../../../application/shared/ports/errors';
import type { DocumentTemplate } from '../../../../../application/template/ports/TemplateGateway';
import { ServicesProvider } from '../../../../../config/ServicesContext';
import { fakeServicesOf } from '../../../../../config/fakeServices';
import { paragraph } from '../../../../../test-support/fixtures';
import { seededStore } from '../../../../outbound/memory/shared/seed';
import { TemplateEditor } from './TemplateEditor';

const source: DocumentTemplate = {
  id: 'custom-template',
  version: 1,
  name: '팀 양식',
  builtIn: false,
  blocks: [paragraph('para', '편집을 시작한 원문')],
};

if (typeof HTMLDialogElement.prototype.showModal !== 'function') {
  HTMLDialogElement.prototype.showModal = function showModal() {
    this.open = true;
  };
}

afterEach(cleanup);

describe('TemplateEditor', () => {
  it('preserves the draft while the latest saved version is inspected after a conflict', async () => {
    const store = seededStore();
    const space = store.spaces[0];
    if (space === undefined) throw new Error('테스트 스페이스가 필요합니다.');
    const fake = fakeServicesOf(store, 'Asia/Seoul');
    const latest = { ...source, version: 2, blocks: [paragraph('para', '다른 곳에서 저장한 원문')] };
    const services = {
      ...fake,
      templates: {
        ...fake.templates,
        get: () => Promise.resolve(latest),
        save: () => Promise.reject(new ApiError('conflict', 409, '판본이 변경되었습니다.')),
      },
    };
    const ignore = () => undefined;
    render(
      <ServicesProvider services={services}>
        <MemoryRouter>
          <TemplateEditor space={space} source={source} onClose={ignore} onSaved={ignore} />
        </MemoryRouter>
      </ServicesProvider>,
    );

    fireEvent.change(screen.getByRole('textbox', { name: '템플릿 이름' }), {
      target: { value: '내 편집 이름' },
    });
    fireEvent.click(screen.getByRole('button', { name: '템플릿 저장' }));
    fireEvent.click(await screen.findByRole('button', { name: '최신 저장본 보기' }));
    const latestBody = await screen.findByText('다른 곳에서 저장한 원문');
    expect(latestBody).toBeDefined();
    const preview = screen.getByRole('dialog', { name: '본문 미리보기' });
    fireEvent.click(within(preview).getByRole('button', { name: '편집으로 돌아가기' }));
    expect(screen.getByDisplayValue('내 편집 이름')).toBeDefined();
    expect(screen.getByText('편집을 시작한 원문')).toBeDefined();
    expect(screen.getByRole<HTMLButtonElement>('button', { name: '템플릿 저장' }).disabled).toBe(true);
  });
});
