/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { useId, useLayoutEffect, useRef, type ReactNode } from 'react';
import { cn } from '../lib/cn';

export interface DialogProps {
  open: boolean;
  onClose: () => void;
  title: string;
  /** One or two sentences: what happens and what it affects. */
  description?: ReactNode;
  children?: ReactNode;
  /** Buttons, primary action last. */
  actions: ReactNode;
  /** Close when Escape is pressed. Off while an action is running. */
  dismissible?: boolean;
  /** `sheet`: a full-height panel on the right, for properties and editors. */
  variant?: 'dialog' | 'sheet';
  /** A sheet with room for tables and logs. */
  wide?: boolean;
  /** Sheet only: what stands before the title, such as a Back button. */
  leading?: ReactNode;
}

/**
 * Modal dialog on the native <dialog> element: the browser traps focus, makes the page inert,
 * and returns focus to the opener on close.
 */
export function Dialog({ open, onClose, title, description, children, actions, dismissible = true, variant = 'dialog', wide = false, leading }: DialogProps) {
  const ref = useRef<HTMLDialogElement>(null);
  const titleId = useId();
  const descriptionId = useId();

  // A modal <dialog> makes everything else on the page inert, so it must never stay open where it
  // can't be seen (CWBA-398). When something above it suspends, React hides it with display: none
  // and runs this cleanup; it opens again when it is shown. The cleanup also runs on unmount and
  // before `open` changes.
  useLayoutEffect(() => {
    const dialog = ref.current;
    if (!dialog || !open) return;
    if (!dialog.open) dialog.showModal();
    return () => {
      if (dialog.open) dialog.close();
    };
  }, [open]);

  return (
    <dialog
      ref={ref}
      aria-labelledby={titleId}
      aria-describedby={description ? descriptionId : undefined}
      onCancel={(e) => {
        e.preventDefault();
        if (dismissible) onClose();
      }}
      className={cn(
        'border-0 bg-surface p-0 text-fg shadow-overlay backdrop:bg-[rgb(15_18_48/0.45)]',
        variant === 'sheet'
          ? cn('mt-0 mr-0 mb-0 ml-auto h-dvh max-h-dvh rounded-l-card', wide ? 'w-[min(860px,100vw)]' : 'w-[min(520px,100vw)]')
          : 'm-auto w-[min(440px,calc(100vw-32px))] rounded-card',
      )}
    >
      {open &&
        (variant === 'sheet' ? (
          <div className="flex h-full flex-col">
            <div className="flex flex-col gap-1 border-b border-divider px-6 pt-6 pb-4">
              <div className="flex min-w-0 items-center gap-3">
                {leading}
                <h2 id={titleId} className="m-0 truncate text-lg font-extrabold tracking-[-0.01em]">
                  {title}
                </h2>
              </div>
              {description && (
                <div id={descriptionId} className="truncate text-[13px] text-fg-muted">
                  {description}
                </div>
              )}
            </div>
            <div className="min-h-0 flex-1 overflow-y-auto px-6 py-5 focus-visible:-outline-offset-2">{children}</div>
            {actions && <div className="flex flex-wrap justify-end gap-2 border-t border-divider px-6 py-4">{actions}</div>}
          </div>
        ) : (
          <div className="flex flex-col gap-3 p-6">
            <h2 id={titleId} className="m-0 text-lg font-extrabold tracking-[-0.01em]">
              {title}
            </h2>
            {description && (
              <div id={descriptionId} className="leading-relaxed text-fg-soft">
                {description}
              </div>
            )}
            {children}
            <div className="mt-2 flex flex-wrap justify-end gap-2">{actions}</div>
          </div>
        ))}
    </dialog>
  );
}
