import type { LibraryScope } from '../../../domain/library/libraryScope';
export type LifecycleState = {
  readonly id: string;
  readonly name: string;
  readonly meaning: string;
};

export type LifecycleDefinition = {
  readonly id: string;
  readonly name: string;
  readonly version: number;
  readonly builtIn: boolean;
  readonly scope?: LibraryScope;
  readonly startStateId: string;
  readonly states: readonly LifecycleState[];
};

export type LifecycleCard = {
  readonly id: string;
  readonly title: string;
  readonly stateId: string;
  readonly version: number;
  readonly editable?: boolean;
  readonly excerpt?: string;
};

export type LifecycleBoard = {
  readonly definition: LifecycleDefinition;
  readonly cards: readonly LifecycleCard[];
};

export type DocumentLifecycle = {
  readonly definitionId: string;
  readonly stateId: string;
  readonly version: number;
  readonly definition?: LifecycleDefinition;
};

export type LifecycleDefinitionInput = Pick<LifecycleDefinition, 'name' | 'states' | 'startStateId'> & {
  readonly id?: string;
  readonly scope?: LibraryScope;
  readonly baseVersion?: number;
  readonly opId: string;
};

export type LifecycleRemovalImpact = {
  readonly affectedCount: number;
  readonly definition?: LifecycleDefinition;
  readonly destinations?: readonly LifecycleState[];
  readonly impactToken: string;
};

export type LifecycleRemoval = {
  readonly version: number;
  readonly destinationId?: string;
  readonly expectedAffectedCount?: number;
  readonly impactToken: string;
  readonly opId: string;
};

export type DocumentLifecycleInput = Pick<DocumentLifecycle, 'definitionId' | 'stateId'> & {
  readonly definitionVersion: number;
  readonly documentVersion: number;
  readonly expectedVersion?: number;
  readonly opId: string;
};

export type LifecycleMove = {
  readonly definitionId: string;
  readonly definitionVersion?: number;
  readonly expectedStateId: string;
  readonly destinationId: string;
  readonly version: number;
  readonly opId: string;
};

export interface LifecycleGateway {
  listDefinitions(spaceSlug: string, attachable?: boolean): Promise<LifecycleDefinition[]>;
  getDefinition(spaceSlug: string, definitionId: string): Promise<LifecycleDefinition>;
  saveDefinition(spaceSlug: string, input: LifecycleDefinitionInput): Promise<LifecycleDefinition>;
  getBoard(spaceSlug: string, definitionId: string): Promise<LifecycleBoard>;
  getRemovalImpact(
    spaceSlug: string,
    definitionId: string,
    stateId: string,
    version: number,
  ): Promise<LifecycleRemovalImpact>;
  removeState(
    spaceSlug: string,
    definitionId: string,
    stateId: string,
    input: LifecycleRemoval,
  ): Promise<LifecycleDefinition | undefined>;
  getDocumentLifecycle(documentId: string): Promise<DocumentLifecycle | null>;
  attachDocument(documentId: string, input: DocumentLifecycleInput): Promise<void>;
  moveDocument(documentId: string, input: LifecycleMove): Promise<void>;
}
