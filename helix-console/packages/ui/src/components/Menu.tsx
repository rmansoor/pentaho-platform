import { Fragment, useEffect, useId, useRef, useState, type KeyboardEvent, type ReactNode } from 'react';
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

  const close = (returnFocus = true) => {
    setOpen(false);
    if (returnFocus) buttonRef.current?.focus();
  };

  useEffect(() => {
    if (!open) return;
    const enabled = menuItems();
    (focusOnOpen.current === 'first' ? enabled[0] : enabled.at(-1))?.focus();
    const onPointer = (e: PointerEvent) => {
      const target = e.target as Node;
      if (!menuRef.current?.contains(target) && !buttonRef.current?.contains(target)) close(false);
    };
    document.addEventListener('pointerdown', onPointer);
    return () => document.removeEventListener('pointerdown', onPointer);
  }, [open]);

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
    } else if (e.key === 'Escape' || e.key === 'Tab') {
      close(e.key === 'Escape');
      if (e.key === 'Tab') return;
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
      {open && (
        <div
          ref={menuRef}
          id={menuId}
          role="menu"
          onKeyDown={onMenuKeyDown}
          className={cn(
            // never wider than the screen; long labels are cut short below, never wrapped over the next item
            'absolute top-[calc(100%+6px)] z-30 flex w-max min-w-[200px] max-w-[min(320px,calc(100vw-32px))] flex-col rounded-[12px] bg-surface p-1.5 shadow-overlay',
            align === 'end' ? 'right-0' : 'left-0',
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
        </div>
      )}
    </div>
  );
}
