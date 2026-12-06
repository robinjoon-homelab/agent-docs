import type { LibraryScope } from '../../../domain/library/libraryScope';
import type { Block } from '../../../domain/document/block';

export type TemplateSummary = {
  readonly id: string;
  readonly version: number;
  readonly name: string;
  readonly builtIn: boolean;
  readonly scope?: LibraryScope;
};

export type DocumentTemplate = TemplateSummary & {
  readonly blocks: readonly Block[];
};

export type SaveTemplate = {
  readonly id?: string;
  readonly scope?: LibraryScope;
  readonly baseVersion?: number;
  readonly name: string;
  readonly blocks: readonly Block[];
  readonly opId: string;
};

export interface TemplateGateway {
  list(spaceSlug: string): Promise<readonly TemplateSummary[]>;
  get(spaceSlug: string, id: string, version?: number): Promise<DocumentTemplate>;
  save(spaceSlug: string, draft: SaveTemplate): Promise<DocumentTemplate>;
}
