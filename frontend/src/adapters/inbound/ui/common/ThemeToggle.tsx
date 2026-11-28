import { setThemePreference, useTheme } from '../hooks/useTheme';
import { Icon } from './Icon';

export function ThemeToggle() {
  const dark = useTheme() === 'dark';
  return (
    <button
      type="button"
      className="icon-btn theme-toggle"
      aria-label="다크 모드"
      aria-pressed={dark}
      title={dark ? '라이트 모드로 전환' : '다크 모드로 전환'}
      onClick={() => setThemePreference(dark ? 'light' : 'dark')}
    >
      <Icon name={dark ? 'sun' : 'moon'} />
    </button>
  );
}
