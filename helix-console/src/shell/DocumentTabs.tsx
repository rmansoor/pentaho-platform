/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { useEffect, useRef, useState, type KeyboardEvent as ReactKeyboardEvent, type ReactNode } from 'react';
import { useNavigate, useRouter, useRouterState } from '@tanstack/react-router';
import { ChevronDown, ExternalLink, FileText, RotateCw, X, XCircle } from 'lucide-react';
import { cn, Menu } from '@helix/ui';
import { t } from '../i18n';
import { tabId, useTabsStore, type DocumentTab, type TabInput } from './tabs-store';

/** Height of the tab strip, border included; pages that fill the window subtract it (--hx-tabs-h). */
export const TABS_HEIGHT = '41px';

type Location = { pathname: string; search: Record<string, unknown>; href: string };

/** The document the location shows, if it is one (/view or /content). */
export function documentOf(location: Pick<Location, 'pathname' | 'search'>): TabInput | null {
  const s = location.search;
  const title = typeof s.title === 'string' ? s.title : undefined;
  if (location.pathname.endsWith('/view') && typeof s.path === 'string' && s.path)
    return { kind: 'view', path: s.path, ...(title ? { title } : {}) };
  if (location.pathname.endsWith('/content') && typeof s.url === 'string' && s.url)
    return { kind: 'content', url: s.url, ...(title ? { title } : {}) };
  return null;
}

function target(tab: DocumentTab) {
  return tab.kind === 'view'
    ? ({ to: '/view', search: { path: tab.path, title: tab.title } } as const)
    : ({ to: '/content', search: { url: tab.url, title: tab.title } } as const);
}

/**
 * Keeps the opened-tabs list in step with the address: opening a document (from Files, Home, search,
 * a link or a reload) adds its tab. Returns the active tab's id and the last area the user was in.
 */
function useTrackDocuments() {
  const location = useRouterState({ select: (s) => s.location }) as unknown as Location;
  const open = useTabsStore((s) => s.open);
  const lastArea = useRef('/home');
  const doc = documentOf(location);
  const active = doc ? tabId(doc) : null;
  const title = doc?.title;
  useEffect(() => {
    if (doc) open(doc);
    else lastArea.current = location.href;
    // `doc` is rebuilt on every render; its id and title are what matter.
  }, [active, title, location.href, open]);
  return { active, lastArea };
}

interface ContextMenuState {
  id: string;
  x: number;
  y: number;
}

/** The strip of opened documents under the top bar (SHL-02). Hidden while nothing is open. */
export function DocumentTabs() {
  const tabs = useTabsStore((s) => s.tabs);
  const { close, closeOthers, closeAll, move, reload } = useTabsStore.getState();
  const navigate = useNavigate();
  const router = useRouter();
  const { active, lastArea } = useTrackDocuments();
  const [menu, setMenu] = useState<ContextMenuState | null>(null);
  const dragging = useRef<string | null>(null);
  const stripRef = useRef<HTMLDivElement>(null);

  useEffect(() => {
    stripRef.current?.querySelector<HTMLElement>('[aria-selected="true"]')?.scrollIntoView?.({ block: 'nearest', inline: 'nearest' });
  }, [active, tabs.length]);

  if (tabs.length === 0) return null;

  const go = (tab: DocumentTab) => void navigate(target(tab));
  const leave = () => void navigate({ href: lastArea.current || '/home' });

  const closeTab = (id: string) => {
    const index = tabs.findIndex((tab) => tab.id === id);
    close(id);
    if (id !== active) return;
    const rest = tabs.filter((tab) => tab.id !== id);
    const next = rest[index] ?? rest[index - 1];
    if (next) go(next);
    else leave();
  };
  const closeOtherTabs = (id: string) => {
    closeOthers(id);
    if (active !== id) go(tabs.find((tab) => tab.id === id)!);
  };
  const closeAllTabs = () => {
    closeAll();
    if (active) leave();
  };
  const openInNewWindow = (tab: DocumentTab) => {
    const href = router.buildLocation(target(tab)).href;
    window.open(href, '_blank', 'noopener');
  };

  const focusTab = (index: number) => stripRef.current?.querySelectorAll<HTMLElement>('[role="tab"]')[index]?.focus();

  function onTabKeyDown(e: ReactKeyboardEvent<HTMLElement>, tab: DocumentTab, index: number) {
    if (e.altKey && e.shiftKey && (e.key === 'ArrowLeft' || e.key === 'ArrowRight')) {
      // Reorder from the keyboard.
      e.preventDefault();
      const to = index + (e.key === 'ArrowLeft' ? -1 : 1);
      if (to < 0 || to >= tabs.length) return;
      move(tab.id, to);
      requestAnimationFrame(() => focusTab(to));
    } else if (e.key === 'ArrowLeft' || e.key === 'ArrowRight') {
      e.preventDefault();
      focusTab((index + (e.key === 'ArrowLeft' ? -1 : 1) + tabs.length) % tabs.length);
    } else if (e.key === 'Home' || e.key === 'End') {
      e.preventDefault();
      focusTab(e.key === 'Home' ? 0 : tabs.length - 1);
    } else if (e.key === 'Delete') {
      e.preventDefault();
      closeTab(tab.id);
    } else if (e.key === 'ContextMenu' || (e.shiftKey && e.key === 'F10')) {
      e.preventDefault();
      const box = e.currentTarget.getBoundingClientRect();
      setMenu({ id: tab.id, x: box.left, y: box.bottom });
    }
  }

  const menuTab = menu ? tabs.find((tab) => tab.id === menu.id) : undefined;

  return (
    <div className="flex h-[41px] shrink-0 items-end gap-1 border-b border-divider px-4 md:px-8">
      <div
        ref={stripRef}
        role="tablist"
        aria-label={t('shell.tabs.label')}
        className="flex min-w-0 flex-1 items-end gap-1 overflow-x-auto [scrollbar-width:thin]"
      >
        {tabs.map((tab, index) => {
          const selected = tab.id === active;
          return (
            <div
              key={tab.id}
              role="presentation"
              draggable
              onDragStart={(e) => {
                dragging.current = tab.id;
                e.dataTransfer.effectAllowed = 'move';
              }}
              onDragOver={(e) => {
                if (dragging.current) e.preventDefault();
              }}
              onDrop={(e) => {
                e.preventDefault();
                if (dragging.current && dragging.current !== tab.id) move(dragging.current, index);
                dragging.current = null;
              }}
              onDragEnd={() => {
                dragging.current = null;
              }}
              className={cn(
                'group flex h-9 max-w-[220px] shrink-0 items-center rounded-t-[10px] border border-b-0 text-[13px]',
                selected ? 'border-divider bg-surface text-fg' : 'border-transparent text-fg-muted hover:bg-surface/60',
              )}
            >
              <button
                type="button"
                role="tab"
                aria-selected={selected}
                tabIndex={selected || (!active && index === 0) ? 0 : -1}
                onClick={() => go(tab)}
                onAuxClick={(e) => {
                  if (e.button === 1) {
                    e.preventDefault();
                    closeTab(tab.id);
                  }
                }}
                onMouseDown={(e) => {
                  // Stops the browser's middle-click autoscroll.
                  if (e.button === 1) e.preventDefault();
                }}
                onContextMenu={(e) => {
                  e.preventDefault();
                  setMenu({ id: tab.id, x: e.clientX, y: e.clientY });
                }}
                onKeyDown={(e) => onTabKeyDown(e, tab, index)}
                className="flex h-full min-w-0 items-center gap-2 pl-3 pr-1 outline-none focus-visible:ring-2 focus-visible:ring-accent rounded-tl-[10px]"
              >
                <FileText size={14} aria-hidden="true" className="shrink-0" />
                <span className="truncate">{tab.title}</span>
              </button>
              {/* The mouse's close button. A tab list may hold only tabs, so it isn't a button to assistive
                  technology: from the keyboard, Delete closes the tab, and the tab's menu has Close. */}
              <span
                aria-hidden="true"
                data-testid={`close-tab-${tab.id}`}
                title={t('shell.tabs.closeNamed', { title: tab.title })}
                onClick={() => closeTab(tab.id)}
                className="mr-1.5 flex size-5 shrink-0 cursor-pointer items-center justify-center rounded-[6px] text-fg-muted hover:bg-accent-soft hover:text-fg"
              >
                <X size={13} />
              </span>
            </div>
          );
        })}
      </div>
      <div className="mb-1 shrink-0">
        <Menu
          items={tabs.map((tab) => ({
            label: tab.title,
            icon: <FileText size={15} aria-hidden="true" />,
            onSelect: () => go(tab),
          }))}
          trigger={(props) => (
            <button
              type="button"
              {...props}
              aria-label={t('shell.tabs.all', { count: tabs.length })}
              title={t('shell.tabs.all', { count: tabs.length })}
              className="flex h-7 items-center gap-1 rounded-[8px] px-2 text-[12px] text-fg-muted hover:bg-accent-soft hover:text-fg"
            >
              {tabs.length}
              <ChevronDown size={13} aria-hidden="true" />
            </button>
          )}
        />
      </div>
      {menu && menuTab && (
        <TabContextMenu
          x={menu.x}
          y={menu.y}
          onClose={() => setMenu(null)}
          items={[
            { label: t('shell.tabs.close'), icon: <X size={15} aria-hidden="true" />, onSelect: () => closeTab(menuTab.id) },
            {
              label: t('shell.tabs.closeOthers'),
              icon: <XCircle size={15} aria-hidden="true" />,
              onSelect: () => closeOtherTabs(menuTab.id),
              disabled: tabs.length < 2,
            },
            { label: t('shell.tabs.closeAll'), icon: <XCircle size={15} aria-hidden="true" />, onSelect: closeAllTabs },
            {
              label: t('shell.tabs.reload'),
              icon: <RotateCw size={15} aria-hidden="true" />,
              onSelect: () => {
                reload(menuTab.id);
                if (menuTab.id !== active) go(menuTab);
              },
              separatorBefore: true,
            },
            { label: t('shell.tabs.newWindow'), icon: <ExternalLink size={15} aria-hidden="true" />, onSelect: () => openInNewWindow(menuTab) },
          ]}
        />
      )}
    </div>
  );
}

interface ContextItem {
  label: string;
  icon: ReactNode;
  onSelect: () => void;
  disabled?: boolean;
  separatorBefore?: boolean;
}

/** A menu at the pointer (or under the focused tab), with the menu keyboard pattern. */
function TabContextMenu({ x, y, items, onClose }: { x: number; y: number; items: ContextItem[]; onClose: () => void }) {
  const ref = useRef<HTMLDivElement>(null);
  const opener = useRef<HTMLElement | null>(typeof document !== 'undefined' ? (document.activeElement as HTMLElement) : null);

  const enabled = () => Array.from(ref.current?.querySelectorAll<HTMLElement>('[role="menuitem"]:not([aria-disabled="true"])') ?? []);
  const dismiss = (returnFocus: boolean) => {
    onClose();
    if (returnFocus) opener.current?.focus();
  };

  useEffect(() => {
    enabled()[0]?.focus();
    const onPointer = (e: PointerEvent) => {
      if (!ref.current?.contains(e.target as Node)) onClose();
    };
    document.addEventListener('pointerdown', onPointer);
    return () => document.removeEventListener('pointerdown', onPointer);
  }, [onClose]);

  function onKeyDown(e: ReactKeyboardEvent<HTMLDivElement>) {
    const list = enabled();
    const i = list.indexOf(document.activeElement as HTMLElement);
    if (e.key === 'ArrowDown') list[(i + 1) % list.length]?.focus();
    else if (e.key === 'ArrowUp') list[(i - 1 + list.length) % list.length]?.focus();
    else if (e.key === 'Home') list[0]?.focus();
    else if (e.key === 'End') list.at(-1)?.focus();
    else if (e.key === 'Escape') dismiss(true);
    else if (e.key === 'Tab') dismiss(false);
    else return;
    e.preventDefault();
  }

  return (
    <div
      ref={ref}
      role="menu"
      aria-label={t('shell.tabs.actions')}
      onKeyDown={onKeyDown}
      style={{ left: Math.min(x, window.innerWidth - 220), top: y }}
      className="fixed z-50 flex min-w-[200px] flex-col rounded-[12px] bg-surface p-1.5 shadow-overlay"
    >
      {items.map((item) => (
        <div key={item.label} className="contents">
          {item.separatorBefore && <div role="separator" className="mx-1 my-1.5 h-px bg-divider" />}
          <button
            type="button"
            role="menuitem"
            tabIndex={-1}
            aria-disabled={item.disabled || undefined}
            onClick={() => {
              if (item.disabled) return;
              dismiss(false);
              item.onSelect();
            }}
            className={cn(
              'flex h-9 items-center gap-2.5 rounded-[8px] px-2.5 text-left text-[13.5px] text-fg outline-none',
              'hover:bg-accent-soft focus-visible:bg-accent-soft',
              item.disabled && 'cursor-not-allowed opacity-50 hover:bg-transparent',
            )}
          >
            {item.icon}
            {item.label}
          </button>
        </div>
      ))}
    </div>
  );
}
