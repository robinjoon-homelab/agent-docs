export type LibraryScope = 'space' | 'global';

type LibraryEntry = { readonly builtIn: boolean; readonly scope?: LibraryScope };

export const LIBRARY_SCOPE_LABEL: Record<LibraryScope, string> = {
  space: '현재 스페이스',
  global: '모든 스페이스',
};

export function libraryScope(entry: LibraryEntry): LibraryScope {
  return entry.scope ?? (entry.builtIn ? 'global' : 'space');
}

export function libraryLabel(entry: LibraryEntry): string {
  return [entry.builtIn ? '기본 제공' : '사용자 정의', LIBRARY_SCOPE_LABEL[libraryScope(entry)]].join(' · ');
}

export function canEditLibraryEntry(entry: LibraryEntry, owner: boolean): boolean {
  return !entry.builtIn && (libraryScope(entry) === 'space' || owner);
}
