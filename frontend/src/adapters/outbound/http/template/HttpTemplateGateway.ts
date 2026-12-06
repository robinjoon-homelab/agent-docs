import type {
  DocumentTemplate,
  SaveTemplate,
  TemplateGateway,
  TemplateSummary,
} from '../../../../application/template/ports/TemplateGateway';
import type { HttpClient } from '../shared/httpClient';
import { query, segment } from '../shared/httpClient';
import { bool, list, num, obj, str } from '../shared/json';
import { toBlock } from '../shared/mappers';

function templateSummary(value: unknown): TemplateSummary {
  const source = obj(value, 'template');
  return {
    id: str(source, 'id'),
    name: str(source, 'name'),
    version: num(source, 'version'),
    builtIn: bool(source, 'builtIn'),
    scope: source.scope === 'global' || source.scope === 'space' ? source.scope : undefined,
  };
}

function documentTemplate(value: unknown): DocumentTemplate {
  return { ...templateSummary(value), blocks: list(obj(value, 'template').blocks, toBlock) };
}

function templatePath(spaceSlug: string): string {
  return `/api/spaces/${segment(spaceSlug)}/templates`;
}

export class HttpTemplateGateway implements TemplateGateway {
  constructor(private readonly http: HttpClient) {}

  async list(spaceSlug: string): Promise<readonly TemplateSummary[]> {
    return list(await this.http.get(templatePath(spaceSlug)), templateSummary);
  }

  async get(spaceSlug: string, id: string, version?: number): Promise<DocumentTemplate> {
    return documentTemplate(
      await this.http.get(`${templatePath(spaceSlug)}/${segment(id)}${query({ version })}`),
    );
  }

  async save(spaceSlug: string, draft: SaveTemplate): Promise<DocumentTemplate> {
    return documentTemplate(await this.http.put(templatePath(spaceSlug), draft));
  }
}
