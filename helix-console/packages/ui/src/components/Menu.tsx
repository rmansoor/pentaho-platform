/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { Fragment, useEffect, useId, useLayoutEffect, useRef, useState, type CSSProperties, type KeyboardEvent, type ReactNode } from 'react';
import { createPortal } from 'react-dom';
import { Check } from 'lucide-react';
import { cn } from '../lib/cn';

export interface MenuItem {
  label: string;
  icon?: ReactNode;
  onSelect: () => void;
  disabled?: boolean;
  /** Why it is disabled; shown as a tooltip. */
  reason?: string;
  tone?: 'default' | 'danger';
  /** Draws a divider above the item, starting a group. */
  separatorBefore?: boolean;
  /**
   * A choice rather than an action: 'checkbox' turns something on or off, 'radio' picks one of the neighbouring radio
   * items. Give `checked`; the label names the thing ("Folder tree"), not the action. Choosing one keeps the menu open.
   */
  type?: 'checkbox' | 'radio';
  checked?: boolean;
}

/** Room kept between the menu and the window's edges, and between the menu and its button. */
const EDGE = 8;
const GAP = 6;

/**
 * Where the open menu goes (CWBA-775, CWBA-776): below its button if it fits, else above, else on the roomier side,
 * scrolling inside; never past the window's edges. It is drawn fixed, outside the page's boxes, so a card or table
 * that cuts off its overflow can't hide part of it.
 */
export function placeMenu(
  button: { top: number; bottom: number; left: number; right: number },
  menu: { width: number; height: number },
  view: { width: number; height: number },
  align: 'start' | 'end',
): { top: number; left: number; maxHeight?: number } {
  const below = view.height - EDGE - (button.bottom + GAP);
  const above = button.top - GAP - EDGE;
  let top: number;
  let maxHeight: number | undefined;
  if (menu.height <= below) top = button.bottom + GAP;
  else if (menu.height <= above) top = button.top - GAP - menu.height;
  else if (below >= above) {
    top = button.bottom + GAP;
    maxHeight = Math.max(below, 0);
  } else {
    top = EDGE;
    maxHeight = Math.max(above, 0);
  }
  const wanted = align === 'end' ? button.right - menu.width : button.left;
  const left = Math.max(EDGE, Math.min(wanted, view.width - EDGE - menu.width));
  return maxHeight === undefined ? { top, left } : { top, left, maxHeight };
}

const ITEM_ROLES = { checkbox: 'menuitemcheckbox', radio: 'menuitemradio' } as const;
const FOCUSABLE = ['menuitem', 'menuitemcheckbox', 'menuitemradio'].map((r) => `[role="${r}"]:not([aria-disabled="true"])`).join(',');

export interface MenuProps {
  /** Renders the trigger; spread the props onto a button. */
  trigger: (props: {
    'aria-haspopup': 'menu';
    'aria-expanded': boolean;
    'aria-controls': string;
    onClick: () => void;
    onKeyDown: (e: KeyboardEvent<HTMLButtonElement>) => void;
    ref: (el: HTMLButtonElement | null) => void;
  }) => ReactNode;
  items: MenuItem[];
  align?: 'start' | 'end';
  /** Called when the menu opens or closes: to load what its items depend on only when needed. */
  onOpenChange?: (open: boolean) => void;
}

/**
 * Menu button (WAI-ARIA menu pattern): arrows move, Enter selects, Escape closes and returns focus. Checkbox and radio
 * items say whether they are checked, and Enter or Space changes them without closing the menu.
 */
export function Menu({ trigger, items, align = 'end', onOpenChange }: MenuProps) {
  const [open, setOpen] = useState(false);
  const onOpenChangeRef = useRef(onOpenChange);
  onOpenChangeRef.current = onOpenChange;
  const opened = useRef(false);
  useEffect(() => {
    // not on first render: only real changes
    if (open === opened.current) return;
    opened.current = open;
    onOpenChangeRef.current?.(open);
  }, [open]);
  const menuId = useId();
  const buttonRef = useRef<HTMLButtonElement | null>(null);
  const menuRef = useRef<HTMLDivElement>(null);
  const focusOnOpen = useRef<'first' | 'last'>('first');
  const [place, setPlace] = useState<CSSProperties | null>(null);

  // Placed before the browser paints, and again when the page scrolls or the window changes size.
  useLayoutEffect(() => {
    if (!open) {
      setPlace(null);
      return;
    }
    const update = () => {
      const button = buttonRef.current;
      const menu = menuRef.current;
      if (!button || !menu) return;
      const b = button.getBoundingClientRect();
      // its own height, not the height a previous placement cut it to
      const height = menu.scrollHeight;
      const p = placeMenu(b, { width: menu.offsetWidth, height }, { width: window.innerWidth, height: window.innerHeight }, align);
      setPlace({ top: p.top, left: p.left, maxHeight: p.maxHeight, overflowY: p.maxHeight === undefined ? undefined : 'auto' });
    };
    update();
    window.addEventListener('resize', update);
    window.addEventListener('scroll', update, true);
    return () => {
      window.removeEventListener('resize', update);
      window.removeEventListener('scroll', update, true);
    };
  }, [open, align, items.length]);

  const close = (returnFocus = true) => {
    setOpen(false);
    if (returnFocus) buttonRef.current?.focus();
  };

  useEffect(() => {
    if (!open) return;
    const enabled = menuItems();
    // with no item to use yet (they may still be loading, CWBA-1091), the menu itself takes the focus, so the keys
    // reach it; the first item takes it over once it can be used (below)
    const first = focusOnOpen.current === 'first' ? enabled[0] : enabled.at(-1);
    if (first) first.focus();
    else menuRef.current?.focus();
    const onPointer = (e: PointerEvent) => {
      const target = e.target as Node;
      if (!menuRef.current?.contains(target) && !buttonRef.current?.contains(target)) close(false);
    };
    // CWBA-1095: Studio editors and plugin pages are frames. A click or Escape there never reaches this document, but
    // the window loses the focus to the frame (or to another window): the menu closes then.
    const onBlur = (e: FocusEvent) => {
      // the window's own blur; an element's blur, seen here only when captured, has the element as target
      if (!(e.target instanceof Node)) close(false);
    };
    // Escape closes it wherever the focus is in the page, not only on its items (CWBA-1091). The menu's own keys come
    // first and mark the event handled.
    const onKey = (e: globalThis.KeyboardEvent) => {
      if (e.key !== 'Escape' || e.defaultPrevented) return;
      e.preventDefault();
      close();
    };
    document.addEventListener('pointerdown', onPointer);
    document.addEventListener('keydown', onKey);
    window.addEventListener('blur', onBlur);
    return () => {
      document.removeEventListener('pointerdown', onPointer);
      document.removeEventListener('keydown', onKey);
      window.removeEventListener('blur', onBlur);
    };
  }, [open]);

  // Items that become usable while the menu is open, with the menu itself holding the focus: the first takes it.
  useEffect(() => {
    if (open && document.activeElement === menuRef.current) menuItems()[0]?.focus();
  }, [open, items]);

  function menuItems(): HTMLElement[] {
    return Array.from(menuRef.current?.querySelectorAll<HTMLElement>(FOCUSABLE) ?? []);
  }

  function onMenuKeyDown(e: KeyboardEvent<HTMLDivElement>) {
    const list = menuItems();
    const index = list.indexOf(document.activeElement as HTMLElement);
    if (e.key === 'ArrowDown') list[(index + 1) % list.length]?.focus();
    else if (e.key === 'ArrowUp') list[(index - 1 + list.length) % list.length]?.focus();
    else if (e.key === 'Home') list[0]?.focus();
    else if (e.key === 'End') list.at(-1)?.focus();
    else if (e.key === ' ' && (document.activeElement as HTMLElement | null)?.getAttribute('role') !== 'menuitem') {
      // Space changes a check item (a button would also click on Space, but only on key up, after the page scrolled)
      (document.activeElement as HTMLElement).click();
    } else if (e.key === 'Escape') {
      close();
    } else if (e.key === 'Tab') {
      // The menu is drawn at the end of the page, so Tab goes on from its button, as if the menu were still next to it.
      close();
      return;
    } else return;
    e.preventDefault();
  }

  return (
    <div className="relative inline-flex">
      {trigger({
        'aria-haspopup': 'menu',
        'aria-expanded': open,
        'aria-controls': menuId,
        onClick: () => {
          focusOnOpen.current = 'first';
          setOpen((o) => !o);
        },
        onKeyDown: (e) => {
          if (e.key === 'ArrowDown' || e.key === 'ArrowUp') {
            e.preventDefault();
            focusOnOpen.current = e.key === 'ArrowDown' ? 'first' : 'last';
            setOpen(true);
          }
        },
        ref: (el) => {
          buttonRef.current = el;
        },
      })}
      {open && createPortal(
        <div
          ref={menuRef}
          id={menuId}
          role="menu"
          tabIndex={-1}
          onKeyDown={onMenuKeyDown}
          // unseen until placed, so it never flashes at the wrong spot; not visibility: hidden, which would stop its
          // first item taking the focus as it opens (and Escape, arrows and Enter with it)
          style={place ?? { top: 0, left: 0, opacity: 0 }}
          className={cn(
            // never wider than the screen; long labels are cut short below, never wrapped over the next item
            'fixed z-50 flex w-max outline-none min-w-[200px] max-w-[min(320px,calc(100vw-32px))] flex-col rounded-[12px] bg-surface p-1.5 shadow-overlay',
          )}
        >
          {items.map((item, i) => (
            <Fragment key={`${i}-${item.label}`}>
            {item.separatorBefore && i > 0 && <div role="separator" className="mx-1 my-1.5 h-px bg-divider" />}
            <button
              type="button"
              role={item.type ? ITEM_ROLES[item.type] : 'menuitem'}
              aria-checked={item.type ? Boolean(item.checked) : undefined}
              tabIndex={-1}
              aria-disabled={item.disabled || undefined}
              // the full label, when it is cut short; why, when it can't be used
              title={item.disabled ? (item.reason ?? item.label) : item.label}
              onClick={() => {
                if (item.disabled) return;
                // a choice keeps the menu open, so several can be changed and each change is seen
                if (!item.type) close();
                item.onSelect();
              }}
              className={cn(
                'flex h-9 min-w-0 shrink-0 items-center gap-2.5 rounded-[8px] px-2.5 text-left text-[13.5px] outline-none',
                '[&>svg]:shrink-0',
                'focus-visible:bg-accent-soft hover:bg-accent-soft',
                item.tone === 'danger' ? 'text-danger-fg' : 'text-fg',
                item.disabled && 'cursor-not-allowed opacity-50 hover:bg-transparent',
              )}
            >
              {item.icon}
              <span className="min-w-0 flex-1 truncate">{item.label}</span>
              {item.type && (
                // the tick is drawn; the state itself is aria-checked
                <Check size={15} aria-hidden="true" className={cn('ml-2 text-accent', !item.checked && 'invisible')} />
              )}
            </button>
            </Fragment>
          ))}
        </div>,
        // inside an open dialog, in it: a modal dialog makes the rest of the page inert
        buttonRef.current?.closest('dialog') ?? document.body,
      )}
    </div>
  );
}
