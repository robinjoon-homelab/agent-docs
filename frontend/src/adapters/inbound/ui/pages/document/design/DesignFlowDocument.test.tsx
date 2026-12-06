// @vitest-environment jsdom
import { act, cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import { afterEach, describe, expect, it } from 'vitest';
import { MemoryRouter } from 'react-router';
import { ServicesProvider, type Services } from '../../../../../../config/ServicesContext';
import { DocumentEditorSession } from '../../../../../../application/document/editorSession';
import type {
  DocumentGateway,
  SaveContentResult,
  SaveWarning,
} from '../../../../../../application/document/ports/DocumentGateway';
import type { Block } from '../../../../../../domain/document/block';
import type { FlowDesignBlock } from '../../../../../../domain/document/designBlock';
import { document as fixture, stored } from '../../../../../../test-support/fixtures';
import { DesignFlowDocument } from './DesignFlowDocument';
afterEach(cleanup);
const models: FlowDesignBlock[] = [
  {
    id: 'set0000001',
    type: 'flowDesign',
    design: { id: 'cfg', kind: 'settings', modelVersion: 4, idPrefix: 'A', nextScreen: 2, frame: 'desktop' },
  },
  {
    id: 'scr0000001',
    type: 'flowDesign',
    design: {
      id: 'form',
      kind: 'screen',
      name: '입력 폼',
      code: 'A-01',
      entry: '사이드바에서 열기',
      root: {
        id: 'root',
        kind: 'box',
        layout: { mode: 'column', gap: 8 },
        children: [{ id: 'label', kind: 'text', alias: '라벨', text: '원래 문구' }],
      },
    },
  },
  {
    id: 'stt0000001',
    type: 'flowDesign',
    design: { id: 'working', kind: 'state', name: '저장 중', screen: 'form', changes: [] },
  },
  {
    id: 'ann0000001',
    type: 'flowDesign',
    design: {
      id: 'annot',
      kind: 'annotation',
      name: '라벨 설명',
      screen: 'form',
      target: { owner: 'form', node: 'label' },
      description: '표시할 이름',
    },
  },
];
class Server {
  doc;
  warnings: readonly SaveWarning[] = [];
  constructor(blocks = models) {
    this.doc = fixture({ type: 'flow', blocks: blocks.map((b) => stored(b)) });
  }
  saveContent(_id: string, _base: number, blocks: readonly Block[]): Promise<SaveContentResult> {
    this.doc = { ...this.doc, version: this.doc.version + 1, blocks: blocks.map((b) => stored(b)) };
    return Promise.resolve({
      kind: 'saved',
      version: this.doc.version,
      revision: this.doc.revision,
      blocks: this.doc.blocks,
      warnings: this.warnings,
    });
  }
}
const services = { assets: { contentUrl: (id: string) => '/assets/' + id } } as unknown as Services;
function open(path: string, editable: boolean, server = new Server(), request?: (id: string) => void) {
  const session = new DocumentEditorSession(
    server as unknown as DocumentGateway,
    { now: () => new Date() },
    server.doc,
  );
  const result = render(
    <ServicesProvider services={services}>
      <MemoryRouter initialEntries={[path]}>
        <DesignFlowDocument
          session={session}
          editable={editable}
          onInput={() => undefined}
          onRequestComment={request ? (a) => request(a.kind === 'block' ? a.blockId : '') : undefined}
        />
      </MemoryRouter>
    </ServicesProvider>,
  );
  return { session, server, ...result };
}

const panel = () => within(screen.getByRole('complementary', { name: '설명과 댓글' }));
const preview = () => within(screen.getByRole('region', { name: '화면 미리보기' }));

function referencedScreens(): FlowDesignBlock[] {
  const via = [{ owner: 'policy', instance: 'second', component: 'card' }];
  const linkedQuery =
    '?flowScreen=scr0000002&flowState=stt0000002&flowOwner=card&flowElement=copy&flowVia=' +
    encodeURIComponent(JSON.stringify(via));
  return [
    ...models.map((block) =>
      block.design.kind === 'screen'
        ? {
            ...block,
            design: {
              ...block.design,
              description: [
                `**처리 정책**은 [알림 **설명**](${window.location.origin}/s/test/d/doc${linkedQuery})에서 확인합니다.`,
                '[정책 화면](?flowScreen=scr0000002)',
                '[사라진 상태](?flowScreen=scr0000001&flowState=stt0000002)',
                '[사라진 요소](?flowScreen=scr0000002&flowElement=missing)',
                '[다른 인스턴스](?flowScreen=scr0000002&flowState=stt0000002&flowOwner=card&flowElement=copy)',
                '[겹치는 대상](?flowScreen=scr0000002&flowScreen=scr0000001)',
                '[외부](https://docs.example/s/test/d/doc?flowScreen=scr0000002)',
                '[다른 문서](/s/test/d/other?flowScreen=scr0000002)',
                '[문서 링크](doc:other)',
                '[첨부](asset:abc)',
              ].join('\n'),
            },
          }
        : block,
    ),
    {
      id: 'cmp0000001',
      type: 'flowDesign',
      design: {
        kind: 'component',
        id: 'card',
        name: '카드',
        props: [],
        root: {
          id: 'component-root',
          kind: 'box',
          children: [{ id: 'copy', kind: 'text', text: '안내 문구' }],
        },
      },
    },
    {
      id: 'scr0000002',
      type: 'flowDesign',
      design: {
        kind: 'screen',
        id: 'policy',
        name: '알림 정책',
        code: 'A-02',
        root: {
          id: 'root',
          kind: 'box',
          layout: { mode: 'column' },
          children: [
            { id: 'first', kind: 'instance', component: 'card' },
            { id: 'second', kind: 'instance', component: 'card' },
          ],
        },
      },
    },
    {
      id: 'stt0000002',
      type: 'flowDesign',
      design: {
        kind: 'state',
        id: 'sent',
        name: '발송됨',
        screen: 'policy',
        changes: [],
        description: '처리 후 [입력 폼](?flowScreen=scr0000001)으로 돌아갑니다.',
      },
    },
    {
      id: 'ann0000002',
      type: 'flowDesign',
      design: {
        kind: 'annotation',
        id: 'second-card-note',
        name: '두 번째 카드 설명',
        description: '발송 후 안내',
        screen: 'policy',
        state: 'sent',
        target: { owner: 'card', node: 'copy', via },
      },
    },
  ];
}

describe('v4 디자인 문서 보기·편집', () => {
  it('다른 세션에 복사한 화면·상태·요소 링크를 재현하고 읽기 권한에 맞게 편집을 숨긴다', async () => {
    const clipboard = {
      content: '',
      writeText(v: string) {
        this.content = v;
        return Promise.resolve();
      },
    };
    const existing = Object.getOwnPropertyDescriptor(navigator, 'clipboard');
    Object.defineProperty(navigator, 'clipboard', { value: clipboard, configurable: true });
    try {
      const first = open('/s/test/d/doc', true);
      fireEvent.change(screen.getByLabelText('상태'), { target: { value: 'stt0000001' } });
      expect(screen.queryByRole('heading', { name: '레이어' })).toBeNull();
      fireEvent.click(
        within(screen.getByRole('complementary', { name: '설명과 댓글' })).getByRole('button', {
          name: '라벨 설명',
        }),
      );
      fireEvent.click(screen.getByRole('button', { name: '요소 링크 복사' }));
      await waitFor(() => expect(clipboard.content).toContain('flowElement=label'));
      const url = new URL(clipboard.content);
      expect(url.searchParams.get('flowScreen')).toBe('scr0000001');
      expect(url.searchParams.get('flowState')).toBe('stt0000001');
      fireEvent.click(screen.getByRole('button', { name: '설명 참조 복사' }));
      await waitFor(() => expect(clipboard.content).toBe(`[설명 보기](${url.search})`));
      first.unmount();
      open(url.pathname + url.search, false);
      expect(screen.getByRole('heading', { name: '라벨 설명' })).toBeDefined();
      expect(screen.getByLabelText<HTMLSelectElement>('상태').value).toBe('stt0000001');
      expect(screen.queryByRole('button', { name: '편집' })).toBeNull();
      expect(screen.queryByRole('button', { name: '마크업 가져오기' })).toBeNull();
    } finally {
      if (existing) Object.defineProperty(navigator, 'clipboard', existing);
      else Reflect.deleteProperty(navigator, 'clipboard');
    }
  });
  it('화면 버튼과 요소 설명이 같은 화면·상태를 가리키며 패널을 다시 여는 동안 문서를 수정하지 않는다', () => {
    const { server } = open('/doc', true);
    const originalVersion = server.doc.version;
    const strip = screen.getByRole('navigation', { name: '화면 목록' });
    expect(within(strip).getByRole('button', { name: /A-01.*입력 폼/, pressed: true })).toBeDefined();
    expect(screen.queryByRole('combobox', { name: '화면' })).toBeNull();
    fireEvent.click(screen.getByRole('button', { name: '패널 접기' }));
    expect(screen.queryByRole('complementary', { name: '설명과 댓글' })).toBeNull();
    expect(screen.getByRole('button', { name: '설명·댓글' })).toBeDefined();
    fireEvent.click(screen.getByRole('button', { name: '설명·댓글' }));
    fireEvent.click(
      within(screen.getByRole('complementary', { name: '설명과 댓글' })).getByRole('button', {
        name: '라벨 설명',
      }),
    );
    expect(screen.getByRole('heading', { name: '라벨 설명' })).toBeDefined();
    fireEvent.click(screen.getByRole('button', { name: /화면 설명으로/ }));
    expect(screen.getByRole('heading', { name: '주요 요소 1' })).toBeDefined();
    expect(server.doc.version).toBe(originalVersion);
  });
  it('상태의 텍스트를 편집한 뒤 새 세션에서 기본값과 상태값을 각각 읽는다', async () => {
    const path = '/s/test/d/doc?flowScreen=scr0000001&flowState=stt0000001&flowElement=label';
    const first = open(path, true);
    fireEvent.click(screen.getByRole('button', { name: '편집' }));
    const field = screen.getByLabelText('텍스트');
    fireEvent.change(field, { target: { value: '상태의 문구' } });
    const form = field.closest('form');
    if (!form) throw Error('텍스트 입력 폼이 없습니다.');
    fireEvent.click(within(form).getByRole('button', { name: '적용' }));
    await act(async () => {
      await first.session.idle();
    });
    const saved = first.server.doc.blocks.filter((b) => b.type === 'flowDesign');
    expect(saved[1]?.design).toEqual(models[1]?.design);
    expect(saved[2]?.design.changes).toEqual([
      { op: 'leaf', path: 'text', value: '상태의 문구', target: { owner: 'form', node: 'label' } },
    ]);
    first.unmount();
    open(path, false, first.server);
    expect(screen.getByText('상태의 문구')).toBeDefined();
    fireEvent.change(screen.getByLabelText('상태'), { target: { value: '' } });
    expect(screen.getByText('원래 문구')).toBeDefined();
  });

  it('재사용 경고를 받은 저장을 완료하고 다음 저장 결과로 경고를 갱신한다', async () => {
    const { session, server } = open('/s/test/d/doc', true);
    const updated = (name: string) =>
      models.map((b) => (b.design.kind === 'screen' ? { ...b, design: { ...b.design, name } } : b));
    server.warnings = [
      { blockId: 'scr0000001', code: 'useComponent', detail: '부품 원본 card/root를 재사용하세요.' },
    ];

    await act(async () => expect(await session.saveContent(updated('수정한 폼'))).toBe('saved'));
    fireEvent.click(screen.getByText('저장 경고 1건'));
    expect(screen.getByText('부품 원본 card/root를 재사용하세요.')).toBeDefined();

    server.warnings = [];
    await act(async () => expect(await session.saveContent(updated('다시 수정한 폼'))).toBe('saved'));
    expect(screen.queryByText('저장 경고 1건')).toBeNull();
  });

  it('같은 상태의 요소 설명을 뒤로와 앞으로 복원하고 보기의 Esc로 상태 설명에 돌아간다', () => {
    const { server } = open(
      '/doc?flowScreen=scr0000001&flowState=stt0000001',
      false,
      new Server([
        ...models.map((b) =>
          b.design.kind === 'screen'
            ? {
                ...b,
                design: {
                  ...b.design,
                  root: {
                    id: 'root',
                    kind: 'box',
                    children: [
                      { id: 'label', kind: 'text', text: '라벨' },
                      { id: 'hint', kind: 'text', text: '힌트' },
                    ],
                  },
                },
              }
            : b,
        ),
        {
          id: 'ann0000003',
          type: 'flowDesign',
          design: {
            kind: 'annotation',
            id: 'hint-note',
            name: '힌트 설명',
            screen: 'form',
            target: { owner: 'form', node: 'hint' },
          },
        },
      ]),
    );
    const version = server.doc.version;
    const back = () => preview().getByRole<HTMLButtonElement>('button', { name: '뒤로' });
    const label = preview().getByRole('button', { name: '라벨 설명' });
    fireEvent.mouseOver(label);
    fireEvent.pointerDown(label, { clientX: 10, clientY: 10, buttons: 1 });
    fireEvent.pointerMove(label, { clientX: 30, clientY: 10, buttons: 1 });
    fireEvent.click(label, { detail: 1, clientX: 30, clientY: 10 });
    expect(panel().getByRole('heading', { name: '저장 중' })).toBeDefined();
    expect(back().disabled).toBe(true);
    fireEvent.pointerDown(label, { clientX: 10, clientY: 10, buttons: 1 });
    fireEvent.click(label);
    fireEvent.click(preview().getByRole('button', { name: '힌트 설명' }));
    expect(panel().getByRole('heading', { name: '힌트 설명' })).toBeDefined();
    fireEvent.click(back());
    expect(panel().getByRole('heading', { name: '라벨 설명' })).toBeDefined();
    fireEvent.click(preview().getByRole('button', { name: '앞으로' }));
    const statePicker = screen.getByLabelText<HTMLSelectElement>('상태');
    fireEvent.keyDown(statePicker, { key: 'Escape' });
    expect(panel().getByRole('heading', { name: '힌트 설명' })).toBeDefined();
    fireEvent.click(panel().getByRole('button', { name: '댓글 0' }));
    fireEvent.keyDown(document.body, { key: 'Escape' });
    expect(panel().getByRole('heading', { name: '저장 중' })).toBeDefined();
    fireEvent.keyDown(document.body, { key: 'Escape' });
    fireEvent.click(back());
    expect(panel().getByRole('heading', { name: '힌트 설명' })).toBeDefined();
    expect(statePicker.value).toBe('stt0000001');
    expect(server.doc.version).toBe(version);
  });

  it('같은 문서만 설명 버튼으로 열고 정확한 상태의 인스턴스와 출발 설명을 복원한다', () => {
    const { server } = open('/s/test/d/doc', false, new Server(referencedScreens()));
    const version = server.doc.version;
    const reference = panel().getByRole('button', { name: '알림 설명' });
    expect(within(reference).getByText('설명').tagName).toBe('STRONG');
    for (const name of ['사라진 상태', '사라진 요소', '다른 인스턴스', '겹치는 대상'])
      expect(panel().getByRole<HTMLButtonElement>('button', { name }).disabled).toBe(true);
    for (const name of ['외부', '다른 문서'])
      expect(panel().getByRole('link', { name }).getAttribute('target')).toBe('_blank');
    expect(panel().getByRole('link', { name: '문서 링크' }).getAttribute('href')).toBe('/d/other');
    expect(panel().getByRole('link', { name: '첨부' }).getAttribute('href')).toBe('/assets/abc');
    fireEvent.click(reference);
    const heading = panel().getByRole('heading', { name: '두 번째 카드 설명' });
    expect(document.activeElement).toBe(heading);
    expect(screen.getByLabelText<HTMLSelectElement>('상태').value).toBe('stt0000002');
    fireEvent.click(preview().getByRole('button', { name: '뒤로' }));
    expect(panel().getByRole('heading', { name: '입력 폼' })).toBeDefined();
    fireEvent.click(preview().getByRole('button', { name: '앞으로' }));
    expect(panel().getByRole('heading', { name: '두 번째 카드 설명' })).toBeDefined();
    fireEvent.click(panel().getByRole('button', { name: /화면 설명으로/ }));
    fireEvent.click(panel().getByRole('button', { name: '입력 폼' }));
    fireEvent.click(panel().getByRole('button', { name: '정책 화면' }));
    expect(panel().getByRole('heading', { name: '알림 정책' })).toBeDefined();
    fireEvent.click(preview().getByRole('button', { name: '뒤로' }));
    expect(panel().getByRole('heading', { name: '입력 폼' })).toBeDefined();
    expect(server.doc.version).toBe(version);
  });

  it('상태 진입을 저장하고 비우면 기본 화면의 진입으로 복귀한다', async () => {
    const path = '/doc?flowScreen=scr0000001&flowState=stt0000001';
    const first = open(path, true);
    expect(panel().getByText(/기본 화면 따름/).parentElement?.textContent).toBe(
      '사이드바에서 열기 (기본 화면 따름)',
    );
    async function applyEntry(value: string, session: DocumentEditorSession) {
      const field = panel().getByLabelText('상태 진입 경로');
      const form = field.closest('form');
      if (!form) throw Error('상태 진입 경로 입력 폼이 없습니다.');
      fireEvent.change(field, { target: { value } });
      fireEvent.click(within(form).getByRole('button', { name: '적용' }));
      await act(async () => session.idle());
    }
    fireEvent.click(screen.getByRole('button', { name: '편집' }));
    await applyEntry('저장 버튼 누르기', first.session);
    first.unmount();
    const second = open(path, true, first.server);
    expect(panel().getByText('저장 버튼 누르기')).toBeDefined();
    expect(panel().queryByText(/기본 화면 따름/)).toBeNull();
    fireEvent.click(screen.getByRole('button', { name: '편집' }));
    await applyEntry('', second.session);
    fireEvent.click(screen.getByRole('button', { name: '보기' }));
    expect(panel().getByText(/기본 화면 따름/).parentElement?.textContent).toBe(
      '사이드바에서 열기 (기본 화면 따름)',
    );
    expect(
      second.server.doc.blocks.find((b) => b.type === 'flowDesign' && b.design.kind === 'state'),
    ).toEqual(expect.objectContaining({ design: models[2]?.design }));
    fireEvent.change(screen.getByLabelText('상태'), { target: { value: '' } });
    expect(panel().getByText('사이드바에서 열기')).toBeDefined();
    expect(panel().queryByText(/기본 화면 따름/)).toBeNull();
  });
  it('저장 블록 ID로 댓글을 열고 잘못된 상태 링크는 다른 상태를 대신 보여주지 않는다', () => {
    let anchor = '';
    const view = open('/doc?flowScreen=scr0000001&flowElement=label', false, new Server(), (id) => {
      anchor = id;
    });
    fireEvent.click(screen.getByRole('button', { name: '요소에 댓글 달기' }));
    expect(anchor).toBe('ann0000001');
    view.unmount();
    open('/doc?flowScreen=scr0000001&flowState=wrong', false);
    expect(screen.getByRole('alert').textContent).toContain('찾을 수 없습니다');
    expect(screen.queryByText('원래 문구')).toBeNull();
  });
});
