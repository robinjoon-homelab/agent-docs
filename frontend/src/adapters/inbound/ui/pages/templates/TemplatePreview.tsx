import type { ReactNode } from 'react';
import type { Block } from '../../../../../domain/document/block';
import { BlockList } from '../../blocks/BlockView';
import { Dialog } from '../../common/Dialog';
import './templates.css';

export function TemplatePreview({ blocks }: { blocks: readonly Block[] }) {
  return (
    <div className="template-preview-body">
      {blocks.length === 0 ? <p className="muted">본문 없이 시작합니다.</p> : <BlockList blocks={blocks} />}
    </div>
  );
}

export function TemplatePreviewDialog({
  name,
  blocks,
  onClose,
  returnLabel,
  footerNote,
  action,
}: {
  name: string;
  blocks: readonly Block[];
  onClose: () => void;
  returnLabel: string;
  footerNote?: string;
  action?: ReactNode;
}) {
  return (
    <Dialog
      dismissOnBackdrop
      open
      title="본문 미리보기"
      onClose={onClose}
      footer={
        <>
          {footerNote && <span className="muted template-preview-note">{footerNote}</span>}
          <button type="button" className="btn" onClick={onClose}>
            {returnLabel}
          </button>
          {action}
        </>
      }
    >
      <div className="template-full-preview">
        <h3>{name}</h3>
        <TemplatePreview blocks={blocks} />
      </div>
    </Dialog>
  );
}
