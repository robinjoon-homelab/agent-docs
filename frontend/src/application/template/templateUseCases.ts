import { ApiError } from '../shared/ports/errors';
import type { TemplateGateway } from './ports/TemplateGateway';

export type TemplateUseCases = TemplateGateway;

export function createTemplateUseCases(gateway: TemplateGateway): TemplateUseCases {
  return {
    list: (spaceSlug) => gateway.list(spaceSlug),
    get: (spaceSlug, id, version) => gateway.get(spaceSlug, id, version),
    save: (spaceSlug, draft) => {
      const name = draft.name.trim();
      if (name === '') return Promise.reject(new ApiError('invalid', 400, '템플릿 이름을 입력하세요.'));
      return gateway.save(spaceSlug, { ...draft, name });
    },
  };
}
