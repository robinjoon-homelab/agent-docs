import { Fragment, type ReactNode } from 'react';
import { parseInline } from '../../../../../domain/document/inline';
import { richBlocks } from '../../../../../domain/flow/richText';
import { InlineRuns, InlineText } from '../../common/InlineText';

export type FlowReference = (href: string) => (() => void) | null | undefined;

function renderLine(markdown: string, assetUrl?: (id: string) => string, reference?: FlowReference) {
  if (!reference) return <InlineText assetUrl={assetUrl} markdown={markdown} />;
  const inline = parseInline(markdown);
  const children: ReactNode[] = [];
  for (let start = 0; start < inline.length;) {
    const run = inline[start];
    if (!run) break;
    const href = run.kind === 'text' ? run.href : null;
    const action = href === null ? undefined : reference(href);
    let end = start + 1;
    if (action !== undefined) {
      for (let next = inline[end]; next?.kind === 'text' && next.href === href; next = inline[end]) {
        end++;
      }
      const label = inline.slice(start, end).map((part) => ({ ...part, href: null }));
      children.push(
        <button
          key={start}
          type="button"
          className="flow-description-reference"
          disabled={action === null}
          title={action === null ? '설명 대상을 찾을 수 없습니다.' : undefined}
          onClick={action ?? undefined}
        >
          <InlineRuns inline={label} />
        </button>,
      );
    } else {
      children.push(<InlineRuns key={start} inline={[run]} assetUrl={assetUrl} />);
    }
    start = end;
  }
  return children;
}

/** Screen and element descriptions: paragraphs keep their line breaks; lists, tables and headings get structure. */
export function FlowRichText({
  text,
  className = '',
  assetUrl,
  reference,
}: {
  text: string;
  className?: string;
  assetUrl?: (id: string) => string;
  reference?: FlowReference;
}) {
  const line = (markdown: string) => renderLine(markdown, assetUrl, reference);
  return (
    <div className={`flow-rich ${className}`.trim()}>
      {richBlocks(text).map((block, index) => {
        switch (block.kind) {
          case 'paragraph':
            return (
              <p key={index}>
                {block.lines.map((text, i) => (
                  <Fragment key={i}>
                    {i > 0 && <br />}
                    {line(text)}
                  </Fragment>
                ))}
              </p>
            );
          case 'heading':
            return <h4 key={index}>{line(block.text)}</h4>;
          case 'list': {
            const List = block.ordered ? 'ol' : 'ul';
            return (
              <List key={index}>
                {block.items.map((item, i) => (
                  <li key={i}>{line(item)}</li>
                ))}
              </List>
            );
          }
          case 'table':
            return (
              <div key={index} className="flow-rich-table">
                <table>
                  {block.header.length > 0 && (
                    <thead>
                      <tr>
                        {block.header.map((cell, i) => (
                          <th key={i}>{line(cell)}</th>
                        ))}
                      </tr>
                    </thead>
                  )}
                  <tbody>
                    {block.rows.map((row, r) => (
                      <tr key={r}>
                        {row.map((cell, i) => (
                          <td key={i}>{line(cell)}</td>
                        ))}
                      </tr>
                    ))}
                  </tbody>
                </table>
              </div>
            );
        }
      })}
    </div>
  );
}
