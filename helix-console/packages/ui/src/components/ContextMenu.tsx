/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { Fragment, useEffect, useLayoutEffect, useRef, useState, type KeyboardEvent } from 'react';
import { cn } from '../lib/cn';
import type { MenuItem } from './Menu';

export interface ContextMenuProps {
  /** Where it opens: the pointer, or for the keyboard (Shift+F10, the Menu key) the focused row. */
  at: { x: number; y: number } | null;
  items: MenuItem[];
  label: string;
  onClose: () => void;
}

/**
 * A menu at a point, for right-click (WAI-ARIA menu pattern, as Menu): arrows move, Enter selects, Escape or a
 * click elsewhere closes. Kept inside the window.
 */
export function ContextMenu({ at, items, label, onClose }: ContextMenuProps) {
  const ref = useRef<HTMLDivElement>(null);
  const [pos, setPos] = useState<{ left: number; top: number } | null>(null);

  useLayoutEffect(() => {
    if (!at || !ref.current) return setPos(null);
    const { width, height } = ref.current.getBoundingClientRect();
    setPos({
      left: Math.max(8, Math.min(at.x, window.innerWidth - width - 8)),
      top: Math.max(8, Math.min(at.y, window.innerHeight - height - 8)),
    });
  }, [at]);

  useEffect(() => {
    if (!at) return;
    menuItems()[0]?.focus();
    const onPointer = (e: PointerEvent) => !ref.current?.contains(e.target as Node) && onClose();
    const onScroll = () => onClose();
    // CWBA-1095: a click or Escape in a frame (a Studio editor, a plugin page) never reaches this document, but the
    // window loses the focus: the menu closes then. Escape closes it wherever the focus is in the page.
    const onBlur = (e: FocusEvent) => !(e.target instanceof Node) && onClose();
    const onKey = (e: globalThis.KeyboardEvent) => {
      if (e.key !== 'Escape' || e.defaultPrevented) return;
      e.preventDefault();
      onClose();
    };
    document.addEventListener('pointerdown', onPointer);
    document.addEventListener('keydown', onKey);
    window.addEventListener('resize', onScroll);
    window.addEventListener('blur', onBlur);
    return () => {
      document.removeEventListener('pointerdown', onPointer);
      document.removeEventListener('keydown', onKey);
      window.removeEventListener('resize', onScroll);
      window.removeEventListener('blur', onBlur);
    };
    // eslint-disable-next-line react-hooks/exhaustive-deps -- once per opening
  }, [at]);

  function menuItems(): HTMLElement[] {
    return Array.from(ref.current?.querySelectorAll<HTMLElement>('[role="menuitem"]:not([aria-disabled="true"])') ?? []);
  }

  function onKeyDown(e: KeyboardEvent<HTMLDivElement>) {
    const list = menuItems();
    const index = list.indexOf(document.activeElement as HTMLElement);
    if (e.key === 'ArrowDown') list[(index + 1) % list.length]?.focus();
    else if (e.key === 'ArrowUp') list[(index - 1 + list.length) % list.length]?.focus();
    else if (e.key === 'Home') list[0]?.focus();
    else if (e.key === 'End') list.at(-1)?.focus();
    else if (e.key === 'Escape' || e.key === 'Tab') onClose();
    else return;
    e.preventDefault();
  }

  if (!at) return null;
  return (
    <div
      ref={ref}
      role="menu"
      aria-label={label}
      onKeyDown={onKeyDown}
      onContextMenu={(e) => e.preventDefault()}
      style={{ left: pos?.left ?? at.x, top: pos?.top ?? at.y, visibility: pos ? 'visible' : 'hidden' }}
      className="fixed z-50 flex min-w-[220px] flex-col rounded-[12px] bg-surface p-1.5 shadow-overlay"
    >
      {items.map((item, i) => (
        <Fragment key={`${i}-${item.label}`}>
          {item.separatorBefore && i > 0 && <div role="separator" className="mx-1 my-1.5 h-px bg-divider" />}
          <button
            type="button"
            role="menuitem"
            tabIndex={-1}
            aria-disabled={item.disabled || undefined}
            title={item.disabled ? item.reason : undefined}
            onClick={() => {
              if (item.disabled) return;
              onClose();
              item.onSelect();
            }}
            className={cn(
              'flex h-9 items-center gap-2.5 rounded-[8px] px-2.5 text-left text-[13.5px] outline-none',
              'focus-visible:bg-accent-soft hover:bg-accent-soft',
              item.tone === 'danger' ? 'text-danger-fg' : 'text-fg',
              item.disabled && 'cursor-not-allowed opacity-50 hover:bg-transparent',
            )}
          >
            {item.icon}
            {item.label}
          </button>
        </Fragment>
      ))}
    </div>
  );
}
