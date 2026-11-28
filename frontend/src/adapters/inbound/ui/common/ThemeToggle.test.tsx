// @vitest-environment jsdom
import { act, cleanup, fireEvent, render, screen } from '@testing-library/react';
import { afterEach, expect, it, vi } from 'vitest';
import { restoreThemePreference } from '../hooks/useTheme';
import { ThemeToggle } from './ThemeToggle';

afterEach(() => {
  cleanup();
  delete document.documentElement.dataset.theme;
  window.localStorage.clear();
  vi.unstubAllGlobals();
});

function systemTheme(dark: boolean) {
  const query = Object.assign(new EventTarget(), { matches: dark });
  vi.stubGlobal('matchMedia', () => query);
  return query;
}

it('follows the system theme until a selection is made and restores either explicit choice', () => {
  const query = systemTheme(false);
  const button = () => screen.getByRole('button', { name: '다크 모드' });
  render(<ThemeToggle />);
  expect(button().getAttribute('aria-pressed')).toBe('false');

  act(() => {
    query.matches = true;
    query.dispatchEvent(new Event('change'));
  });
  expect(button().getAttribute('aria-pressed')).toBe('true');

  fireEvent.click(button());
  expect(document.documentElement.dataset.theme).toBe('light');
  expect(button().getAttribute('aria-pressed')).toBe('false');
  cleanup();
  delete document.documentElement.dataset.theme;
  restoreThemePreference();
  render(<ThemeToggle />);
  expect(button().getAttribute('aria-pressed')).toBe('false');

  fireEvent.click(button());
  expect(document.documentElement.dataset.theme).toBe('dark');
  expect(button().getAttribute('aria-pressed')).toBe('true');
  cleanup();
  delete document.documentElement.dataset.theme;
  query.matches = false;
  restoreThemePreference();
  render(<ThemeToggle />);
  expect(button().getAttribute('aria-pressed')).toBe('true');
});
