/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { cloneElement, useEffect, useId, useRef, useState, type FocusEvent, type MouseEvent, type ReactElement, type ReactNode } from 'react';
import { cn } from '../lib/cn';

export interface TooltipProps {
  /** What the tooltip says: a short addition to the control's name, never its only name. */
  content: ReactNode;
  /** One focusable element; it gets aria-describedby. */
  children: ReactElement<{
    'aria-describedby'?: string;
    onMouseEnter?: (e: MouseEvent) => void;
    onMouseLeave?: (e: MouseEvent) => void;
    onFocus?: (e: FocusEvent) => void;
    onBlur?: (e: FocusEvent) => void;
  }>;
  side?: 'top' | 'bottom';
  /** Milliseconds before it shows on hover; focus shows it at once. */
  delay?: number;
}

/**
 * A tooltip that shows on hover and on keyboard focus, hides on Escape, and is announced as the control's
 * description (WCAG 1.4.13: it can be dismissed, and stays while the pointer is over it).
 */
export function Tooltip({ content, children, side = 'top', delay = 400 }: TooltipProps) {
  const id = useId();
  const [open, setOpen] = useState(false);
  const timer = useRef<ReturnType<typeof setTimeout>>(undefined);
  const clear = () => clearTimeout(timer.current);

  useEffect(() => {
    if (!open) return;
    const onKey = (e: KeyboardEvent) => e.key === 'Escape' && setOpen(false);
    document.addEventListener('keydown', onKey);
    return () => document.removeEventListener('keydown', onKey);
  }, [open]);
  useEffect(() => clear, []);

  const props = children.props;
  const trigger = cloneElement(children, {
    'aria-describedby': [props['aria-describedby'], id].filter(Boolean).join(' '),
    onMouseEnter: (e: MouseEvent) => {
      props.onMouseEnter?.(e);
      clear();
      timer.current = setTimeout(() => setOpen(true), delay);
    },
    onMouseLeave: (e: MouseEvent) => {
      props.onMouseLeave?.(e);
      clear();
      setOpen(false);
    },
    onFocus: (e: FocusEvent) => {
      props.onFocus?.(e);
      setOpen(true);
    },
    onBlur: (e: FocusEvent) => {
      props.onBlur?.(e);
      setOpen(false);
    },
  });

  return (
    <span className="relative inline-flex" onMouseEnter={clear}>
      {trigger}
      <span
        id={id}
        role="tooltip"
        hidden={!open}
        className={cn(
          'pointer-events-auto absolute left-1/2 z-50 w-max max-w-[260px] -translate-x-1/2 rounded-control bg-fg px-2.5 py-1.5 text-[12.5px] leading-snug text-bg shadow-overlay',
          side === 'top' ? 'bottom-full mb-1.5' : 'top-full mt-1.5',
        )}
      >
        {content}
      </span>
    </span>
  );
}
