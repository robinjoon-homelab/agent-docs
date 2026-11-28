import { useEffect, useId, useState } from 'react';
import type { Theme } from '../hooks/useTheme';
import { useTheme } from '../hooks/useTheme';
import type { MermaidFailure } from './mermaidError';
import { describeMermaidError } from './mermaidError';
import { DiagramViewer } from './DiagramViewer';

type Rendered = {
  readonly code: string;
  readonly svg: string | null;
  readonly failure: MermaidFailure | null;
};

let renderQueue: Promise<unknown> = Promise.resolve();

function renderDiagram(id: string, code: string, theme: Theme) {
  // Mermaid shares configuration across renders. Change it only after the preceding diagram finishes.
  const render = renderQueue.then(async () => {
    const { default: mermaid } = await import('mermaid');
    mermaid.initialize({
      startOnLoad: false,
      securityLevel: 'strict',
      theme: theme === 'dark' ? 'dark' : 'neutral',
    });
    return mermaid.render(id, code);
  });
  renderQueue = render.catch(() => undefined);
  return render;
}

/**
 * Renders a mermaid diagram. A broken diagram shows the error line and code in place of the diagram;
 * the rest of the document keeps rendering. Mermaid is loaded lazily because it is large.
 */
export function MermaidPreview({ code, debounceMs = 250 }: { code: string; debounceMs?: number }) {
  const id = `mermaid-${useId().replace(/[^a-zA-Z0-9]/g, '')}`;
  const theme = useTheme();
  const [rendered, setRendered] = useState<Rendered | null>(null);
  const [zoomed, setZoomed] = useState(false);

  useEffect(() => {
    let current = true;
    const timer = setTimeout(() => {
      renderDiagram(id, code, theme).then(
        (result) => {
          if (current) setRendered({ code, svg: result.svg, failure: null });
        },
        (error: unknown) => {
          document.getElementById(`d${id}`)?.remove();
          if (current) setRendered({ code, svg: null, failure: describeMermaidError(code, error) });
        },
      );
    }, debounceMs);
    return () => {
      current = false;
      clearTimeout(timer);
    };
  }, [code, id, debounceMs, theme]);

  if (code.trim() === '')
    return <div className="mermaid-empty faint small">다이어그램 코드를 입력하세요.</div>;
  if (rendered === null) return <div className="mermaid-empty faint small">다이어그램을 그리는 중…</div>;
  if (rendered.failure !== null) {
    const { line, message, source } = rendered.failure;
    return (
      <div className="mermaid-error" role="alert">
        <strong>{line === null ? '다이어그램 오류' : `다이어그램 오류 · ${line}번째 줄`}</strong>
        {source === null ? null : <pre className="mono">{source}</pre>}
        <span className="small">{message}</span>
      </div>
    );
  }
  const svg = rendered.svg ?? '';
  // mermaid runs with securityLevel "strict", which sanitizes labels before producing the SVG.
  return (
    <>
      <button
        type="button"
        className="mermaid-diagram"
        title="크게 보기"
        aria-label="다이어그램 크게 보기"
        onClick={() => setZoomed(true)}
        dangerouslySetInnerHTML={{ __html: svg }}
      />
      {zoomed ? <DiagramViewer svg={svg} onClose={() => setZoomed(false)} /> : null}
    </>
  );
}
