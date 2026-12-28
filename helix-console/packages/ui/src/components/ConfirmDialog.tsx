/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import type { ReactNode } from 'react';
import { Button } from './Button';
import { Dialog } from './Dialog';

export interface ConfirmDialogProps {
  open: boolean;
  title: string;
  /** What happens and what it affects. */
  description?: ReactNode;
  children?: ReactNode;
  /** The action's own words ("Delete 3 schedules"), never a bare "OK". */
  confirmLabel: string;
  cancelLabel: string;
  /** `danger` for what can't be undone. */
  tone?: 'primary' | 'danger';
  /** While the action runs: the buttons wait and Escape doesn't close. */
  busy?: boolean;
  onConfirm: () => void;
  onClose: () => void;
}

/** A yes/no question before an action, on Dialog: Cancel first, the action last. */
export function ConfirmDialog({ open, title, description, children, confirmLabel, cancelLabel, tone = 'primary', busy = false, onConfirm, onClose }: ConfirmDialogProps) {
  return (
    <Dialog
      open={open}
      onClose={onClose}
      title={title}
      description={description}
      dismissible={!busy}
      actions={
        <>
          <Button size="sm" aria-disabled={busy} onClick={() => !busy && onClose()}>
            {cancelLabel}
          </Button>
          <Button size="sm" variant={tone} aria-disabled={busy} onClick={() => !busy && onConfirm()}>
            {confirmLabel}
          </Button>
        </>
      }
    >
      {children}
    </Dialog>
  );
}
