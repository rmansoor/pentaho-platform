/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { useEffect, type CSSProperties, type ReactNode } from 'react';
import { useRouterState } from '@tanstack/react-router';
import { cn, Toaster } from '@helix/ui';
import { t } from '../i18n';
import { NARROW_QUERY, railIsCollapsed, useLayoutStore } from './layout-store';
import { NAV_RAIL_ID, NavRail } from './NavRail';
import { TopBar } from './TopBar';
import { CommandPalette } from './CommandPalette';
import { DocumentTabs, TABS_HEIGHT } from './DocumentTabs';
import { useTabsStore } from './tabs-store';
import { useSession } from '../api/repo-context';
import { BridgeHost } from '../compat/BridgeHost';
import { SessionRecovery } from './SessionRecovery';
import { AreaGuard, areaOf } from './AreaGuard';
import { NAV_ITEMS } from './nav-items';
import { pageTitle, useBrand } from './brand';
import { ServerBanner } from './ServerBanner';
import { ShellDialogs } from './ShellDialogs';
import { useLoadAppearance } from './appearance';
import { Blockable } from './Blockable';
import { usePluginModal } from '../compat/plugin-modal';

function isTypingTarget(target: EventTarget | null): boolean {
  if (!(target instanceof HTMLElement)) return false;
  return target.isContentEditable || ['INPUT', 'TEXTAREA', 'SELECT'].includes(target.tagName);
}

/** The page's own filter or search box: what `/` focuses. Pages mark it with data-shortcut="filter". */
function pageFilter(): HTMLInputElement | null {
  const boxes = document.querySelectorAll<HTMLInputElement>('main [data-shortcut="filter"]');
  return Array.from(boxes).find((b) => b.getClientRects().length > 0 || !b.closest('[hidden]')) ?? null;
}

/**
 * Atlas shell: brand rail on the left, top bar and content on the right.
 * From 768 px up the rail is docked and collapsible (Ctrl/Cmd+B); below that it is a drawer.
 */
export function AppShell({ children }: { children: ReactNode }) {
  const railCollapsed = useLayoutStore(railIsCollapsed);
  // Below 1200 px the rail starts as icons (CWBA-785, H7).
  useEffect(() => {
    if (typeof window.matchMedia !== 'function') return;
    const query = window.matchMedia(NARROW_QUERY);
    const apply = () => useLayoutStore.getState().setNarrow(query.matches);
    apply();
    query.addEventListener?.('change', apply);
    return () => query.removeEventListener?.('change', apply);
  }, []);
  const top = useBrand((b) => b.layout.navPosition) === 'top';
  const toggleRail = useLayoutStore((s) => s.toggleRail);
  const drawerOpen = useLayoutStore((s) => s.drawerOpen);
  const setDrawerOpen = useLayoutStore((s) => s.setDrawerOpen);
  const setPaletteOpen = useLayoutStore((s) => s.setPaletteOpen);
  const hasTabs = useTabsStore((s) => s.tabs.length > 0);
  // Open documents belong to the signed-in user: another user signing in here starts with none.
  const userName = useSession().data?.userName;
  useEffect(() => {
    if (userName) useTabsStore.getState().claim(userName);
  }, [userName]);
  // The user's theme and density (ACC-04), from the server.
  useLoadAppearance();
  // The browser tab's title (CWBA-1487): the area and the product, "Files · Acme Analytics".
  const pathname = useRouterState({ select: (s) => s.location.pathname });
  const product = useBrand((b) => b.name);
  useEffect(() => {
    const item = NAV_ITEMS.find((n) => n.to === areaOf(pathname));
    document.title = pageTitle(item ? t(item.label) : null);
  }, [pathname, product]);

  useEffect(() => {
    function onKeyDown(e: KeyboardEvent) {
      // A plugin dialog is open (CWBA-829): the console's shortcuts wait until it closes.
      if (usePluginModal.getState().open > 0) return;
      if (e.key.toLowerCase() === 'k' && (e.ctrlKey || e.metaKey) && !e.altKey && !e.shiftKey) {
        e.preventDefault();
        setPaletteOpen(true);
      } else if (e.key.toLowerCase() === 'b' && (e.ctrlKey || e.metaKey) && !e.altKey && !e.shiftKey) {
        // the top bar has no rail to collapse (CWBA-1499)
        if (top || isTypingTarget(e.target)) return;
        e.preventDefault();
        toggleRail();
      } else if ((e.key === '/' || e.key === '?') && !e.ctrlKey && !e.metaKey && !e.altKey) {
        // Single-key shortcuts (G-04): never while typing, nor behind an open dialog.
        if (isTypingTarget(e.target) || document.querySelector('dialog[open]')) return;
        if (e.key === '?') {
          e.preventDefault();
          useLayoutStore.getState().setShellDialog('shortcuts');
          return;
        }
        const box = pageFilter();
        if (!box) return;
        e.preventDefault();
        box.focus();
        box.select();
      } else if (e.key === 'Escape' && useLayoutStore.getState().drawerOpen) {
        setDrawerOpen(false);
      }
    }
    window.addEventListener('keydown', onKeyDown);
    return () => window.removeEventListener('keydown', onKeyDown);
  }, [toggleRail, setDrawerOpen, setPaletteOpen, top]);

  return (
    <div className="flex h-dvh overflow-hidden bg-bg text-fg" style={{ '--hx-tabs-h': hasTabs ? TABS_HEIGHT : '0px' } as CSSProperties}>
      <a
        href="#main"
        className="sr-only focus:not-sr-only focus:absolute focus:left-3 focus:top-3 focus:z-50 focus:rounded-control focus:bg-surface focus:px-3 focus:py-2"
      >
        {t('common.skipToContent')}
      </a>

      {!top && (
        <Blockable className="hidden shrink-0 md:block">
          <NavRail collapsed={railCollapsed} onToggleCollapsed={toggleRail} />
        </Blockable>
      )}

      {drawerOpen && (
        <div className="fixed inset-0 z-40 md:hidden">
          <button
            type="button"
            aria-label={t('shell.closeMenu')}
            className="absolute inset-0 bg-[rgb(15_18_48/0.5)]"
            onClick={() => setDrawerOpen(false)}
          />
          <div className="absolute inset-y-0 left-0 shadow-overlay">
            <NavRail
              id={`${NAV_RAIL_ID}-drawer`}
              collapsed={false}
              variant="drawer"
              onNavigate={() => setDrawerOpen(false)}
            />
          </div>
        </div>
      )}

      <div className="flex min-w-0 flex-1 flex-col">
        {/* CWBA-829: a plugin's open dialog dims and blocks the console's chrome, not the plugin's frame */}
        <Blockable>
          <TopBar drawerOpen={drawerOpen} onOpenDrawer={() => setDrawerOpen(true)} position={top ? 'top' : 'side'} />
          <ServerBanner />
          <DocumentTabs />
        </Blockable>
        <main
          id="main"
          tabIndex={-1}
          className={cn('min-h-0 flex-1 overflow-auto px-4 pb-6 md:px-8', 'focus:outline-none')}
        >
          <AreaGuard>{children}</AreaGuard>
        </main>
      </div>
      <Toaster dismissLabel={t('common.dismiss')} />
      <CommandPalette />
      <ShellDialogs />
      <BridgeHost />
      <SessionRecovery />
    </div>
  );
}
