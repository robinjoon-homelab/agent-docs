import type {
  DocumentLifecycle,
  DocumentLifecycleInput,
  LifecycleBoard,
  LifecycleCard,
  LifecycleDefinition,
  LifecycleDefinitionInput,
  LifecycleGateway,
  LifecycleMove,
  LifecycleRemoval,
  LifecycleRemovalImpact,
  LifecycleState,
} from '../../../../application/lifecycle/ports/LifecycleGateway';
import type { HttpClient } from '../shared/httpClient';
import { query, segment } from '../shared/httpClient';
import { bool, list, num, obj, str } from '../shared/json';

function toState(value: unknown): LifecycleState {
  const state = obj(value, 'lifecycle state');
  return { id: str(state, 'id'), name: str(state, 'name'), meaning: str(state, 'meaning') };
}

function toDefinition(value: unknown): LifecycleDefinition {
  const definition = obj(value, 'lifecycle definition');
  return {
    id: str(definition, 'id'),
    name: str(definition, 'name'),
    version: num(definition, 'version'),
    builtIn: bool(definition, 'builtIn'),
    scope: definition.scope === 'global' || definition.scope === 'space' ? definition.scope : undefined,
    startStateId: str(definition, 'startStateId'),
    states: list(definition.states, toState, 'states'),
  };
}

function toCard(value: unknown): LifecycleCard {
  const card = obj(value, 'lifecycle card');
  return {
    id: str(card, 'id'),
    title: str(card, 'title'),
    stateId: str(card, 'stateId'),
    version: num(card, 'version'),
    editable: typeof card.editable === 'boolean' ? card.editable : undefined,
    excerpt: typeof card.excerpt === 'string' ? card.excerpt : undefined,
  };
}

const definitionsPath = (spaceSlug: string) => `/api/spaces/${segment(spaceSlug)}/lifecycles`;
const definitionPath = (spaceSlug: string, id: string) => `${definitionsPath(spaceSlug)}/${segment(id)}`;
const documentPath = (id: string) => `/api/documents/${segment(id)}/lifecycle`;
const removalPath = (spaceSlug: string, definitionId: string, stateId: string) =>
  `${definitionPath(spaceSlug, definitionId)}/states/${segment(stateId)}/removal`;

export class HttpLifecycleGateway implements LifecycleGateway {
  private readonly http: HttpClient;

  constructor(http: HttpClient) {
    this.http = http;
  }

  async listDefinitions(spaceSlug: string, attachable?: boolean): Promise<LifecycleDefinition[]> {
    const filter = attachable ? query({ attachable: 'true' }) : '';
    return list(await this.http.get(definitionsPath(spaceSlug) + filter), toDefinition);
  }

  async getDefinition(spaceSlug: string, definitionId: string): Promise<LifecycleDefinition> {
    return toDefinition(await this.http.get(definitionPath(spaceSlug, definitionId)));
  }

  async saveDefinition(spaceSlug: string, input: LifecycleDefinitionInput): Promise<LifecycleDefinition> {
    return toDefinition(await this.http.put(definitionsPath(spaceSlug), input));
  }

  async getBoard(spaceSlug: string, definitionId: string): Promise<LifecycleBoard> {
    const board = obj(
      await this.http.get(`${definitionPath(spaceSlug, definitionId)}/board`),
      'lifecycle board',
    );
    return { definition: toDefinition(board.definition), cards: list(board.cards, toCard, 'cards') };
  }

  async getRemovalImpact(
    spaceSlug: string,
    definitionId: string,
    stateId: string,
    version: number,
  ): Promise<LifecycleRemovalImpact> {
    const impact = obj(
      await this.http.get(`${removalPath(spaceSlug, definitionId, stateId)}${query({ version })}`),
      'lifecycle state removal impact',
    );
    return {
      affectedCount: num(impact, 'affectedCount'),
      definition: impact.definition == null ? undefined : toDefinition(impact.definition),
      destinations:
        impact.destinations == null ? undefined : list(impact.destinations, toState, 'destinations'),
      impactToken: str(impact, 'impactToken'),
    };
  }

  async removeState(
    spaceSlug: string,
    definitionId: string,
    stateId: string,
    input: LifecycleRemoval,
  ): Promise<LifecycleDefinition | undefined> {
    const value = await this.http.post(removalPath(spaceSlug, definitionId, stateId), input);
    if (value == null) return;
    const result = obj(value, 'lifecycle state removal');
    if (result.definition != null) return toDefinition(result.definition);
    if ('id' in result) return toDefinition(result);
  }

  async getDocumentLifecycle(documentId: string): Promise<DocumentLifecycle | null> {
    const value = await this.http.get(documentPath(documentId));
    if (value == null) return null;
    const current = obj(value, 'document lifecycle');
    return {
      definitionId: str(current, 'definitionId'),
      stateId: str(current, 'stateId'),
      version: num(current, 'version'),
      definition: current.definition == null ? undefined : toDefinition(current.definition),
    };
  }

  async attachDocument(documentId: string, input: DocumentLifecycleInput): Promise<void> {
    await this.http.put(documentPath(documentId), input);
  }

  async moveDocument(documentId: string, input: LifecycleMove): Promise<void> {
    await this.http.post(`${documentPath(documentId)}/move`, input);
  }
}
