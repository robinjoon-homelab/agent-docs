import { useSyncExternalStore } from 'react';
import { useMediaQuery } from './useMediaQuery';

export type Theme = 'light' | 'dark';

const STORAGE_KEY = 'agent-docs-theme';
const listeners = new Set<() => void>();

function themePreference(): Theme | null {
  const value = document.documentElement.dataset.theme;
  return value === 'light' || value === 'dark' ? value : null;
}

function subscribe(listener: () => void): () => void {
  listeners.add(listener);
  return () => {
    listeners.delete(listener);
  };
}

export function restoreThemePreference(): void {
  try {
    const saved = window.localStorage.getItem(STORAGE_KEY);
    if (saved === 'light' || saved === 'dark') document.documentElement.dataset.theme = saved;
  } catch {
    // The system theme still works when site storage is unavailable.
  }
}

export function setThemePreference(theme: Theme): void {
  document.documentElement.dataset.theme = theme;
  try {
    window.localStorage.setItem(STORAGE_KEY, theme);
  } catch {
    // Keep the current theme even when site storage is unavailable.
  }
  listeners.forEach((listener) => listener());
}

export function useTheme(): Theme {
  const preference = useSyncExternalStore(subscribe, themePreference);
  const systemDark = useMediaQuery('(prefers-color-scheme: dark)');
  return preference ?? (systemDark ? 'dark' : 'light');
}
