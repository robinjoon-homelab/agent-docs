import { describe, expect, it } from 'vitest';
import { HttpClient } from '../shared/httpClient';
import { HttpTemplateGateway } from './HttpTemplateGateway';

const template = {
  id: 'template/id',
  name: '비교표',
  version: 4,
  builtIn: false,
  blocks: [
    {
      id: 'table',
      type: 'table',
      columns: [
        { id: 'a', align: 'none' },
        { id: 'b', align: 'none' },
      ],
      rows: [
        { id: 'header', cells: ['이름', '비고'] },
        { id: 'empty', cells: ['', ''] },
      ],
    },
    { id: 'after', type: 'paragraph', text: '**다음 항목**' },
  ],
};

describe('HttpTemplateGateway', () => {
  it('reads a specified version and preserves the order, formatting and empty cells', async () => {
    const fetch = (path: string) =>
      Promise.resolve(
        path === '/api/spaces/team/templates/template%2Fid?version=4'
          ? Response.json(template)
          : new Response(null, { status: 404 }),
      );
    const gateway = new HttpTemplateGateway(new HttpClient({ fetch, cookies: () => '' }));
    expect(await gateway.get('team', template.id, 4)).toEqual(template);
  });

  it('saves the requested base version and leaves a stale write as a conflict', async () => {
    const draft = { id: template.id, baseVersion: 3, name: '편집 중', blocks: [], opId: 'op' };
    const fetch = (path: string, init?: RequestInit) =>
      Promise.resolve(
        path === '/api/spaces/team/templates' && init?.method === 'PUT' && init.body === JSON.stringify(draft)
          ? Response.json({ detail: '판본이 바뀌었습니다.' }, { status: 409 })
          : new Response(null, { status: 400 }),
      );
    const gateway = new HttpTemplateGateway(new HttpClient({ fetch, cookies: () => '' }));
    await expect(gateway.save('team', draft)).rejects.toMatchObject({ code: 'conflict', status: 409 });
  });
});
