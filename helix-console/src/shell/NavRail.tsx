/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { Link } from '@tanstack/react-router';
import { PanelLeftClose, PanelLeftOpen, Puzzle } from 'lucide-react';
import { cn, HelixMark } from '@helix/ui';
import { visibleNavItems } from './nav-items';
import { UserMenu } from './UserMenu';
import { useSession } from '../api/repo-context';
import { usePluginAreas } from '../api/plugin-menu';
import { t } from '../i18n';
import { useHidden } from '../api/hidden';
import { railWordmark, useBrand } from './brand';
import { useAppearance } from './appearance';

export const NAV_RAIL_ID = 'helix-nav-rail';

export interface NavRailProps {
  /** Icons only. Ignored in the drawer, which is always expanded. */
  collapsed: boolean;
  onToggleCollapsed?: () => void;
  /** `docked` sits beside the content (desktop); `drawer` slides over it (small screens). */
  variant?: 'docked' | 'drawer';
  onNavigate?: () => void;
  id?: string;
}

/** Whether the page shows the dark theme: the user's choice, or the browser's for System. */
function useDarkTheme(): boolean {
  const theme = useAppearance((s) => s.theme);
  const chosen = document.documentElement.dataset.theme ?? (theme === 'system' ? undefined : theme);
  return chosen ? chosen === 'dark' : typeof window.matchMedia === 'function' && window.matchMedia('(prefers-color-scheme: dark)').matches;
}

/**
 * The product's mark and name at the top of the rail (CWBA-1487): the brand's word mark for the rail's background, or
 * its mark and short name, or Helix's. Collapsed, the mark alone; the name stays for screen readers.
 */
export function RailBrand({ collapsed }: { collapsed: boolean }) {
  const brand = useBrand();
  const wordmark = railWordmark(brand, useDarkTheme());
  if (wordmark && !collapsed) return <img src={wordmark} alt={brand.name} className="h-8 w-auto max-w-full object-contain object-left" />;
  return (
    <>
      {brand.logos.mark ? <img src={brand.logos.mark} alt="" className="size-7 shrink-0 rounded-control object-contain" /> : <HelixMark size={28} />}
      <span className={cn('truncate text-xl font-extrabold tracking-[-0.02em]', collapsed && 'sr-only')}>{brand.shortName}</span>
    </>
  );
}

/**
 * The Atlas brand rail: navy, carries the product's name on every screen. Collapses to a 64 px icon rail so
 * the content gets the full width; labels stay in the DOM for screen readers and show as
 * tooltips on hover.
 */
export function NavRail({
  collapsed: collapsedProp,
  onToggleCollapsed,
  variant = 'docked',
  onNavigate,
  id = NAV_RAIL_ID,
}: NavRailProps) {
  const collapsed = variant === 'docked' && collapsedProp;
  const session = useSession();
  const items = visibleNavItems(session.data);
  // Plugin perspectives with a page of their own, after the console's areas (CWBA-41).
  // CWBA-1131: a plugin area whose menu entry the plugin guards from this user is left out
  const hidden = useHidden();
  const pluginAreas = usePluginAreas(session.data?.perspectives?.filter((a) => !hidden.menu(a.id))).data ?? [];
  const linkClass = cn(
    'flex h-11 items-center gap-3 rounded-control text-rail-fg no-underline',
    'hover:bg-rail-hover hover:text-rail-fg-strong',
    'data-[status=active]:bg-rail-active data-[status=active]:font-semibold data-[status=active]:text-rail-fg-strong',
    collapsed ? 'justify-center px-0' : 'px-3',
  );

  return (
    <nav
      id={id}
      aria-label={t('shell.areas')}
      data-collapsed={collapsed}
      data-position="side"
      className={cn(
        'flex h-full flex-col gap-1 bg-rail px-3.5 py-5 text-rail-fg-strong',
        'transition-[width] duration-200 ease-out motion-reduce:transition-none',
        collapsed ? 'w-rail-collapsed px-2.5' : 'w-rail-expanded',
      )}
    >
      <div className={cn('flex h-11 items-center gap-2.5 pb-5', collapsed ? 'justify-center' : 'px-2')}>
        <RailBrand collapsed={collapsed} />
      </div>

      <ul className="flex flex-col gap-1" role="list">
        {items.map(({ to, label: key, icon: Icon }) => {
          const label = t(key);
          return (
          <li key={to}>
            <Link
              to={to}
              onClick={onNavigate}
              title={collapsed ? label : undefined}
              className={cn(
                'flex h-11 items-center gap-3 rounded-control text-rail-fg no-underline',
                'hover:bg-rail-hover hover:text-rail-fg-strong',
                'data-[status=active]:bg-rail-active data-[status=active]:font-semibold data-[status=active]:text-rail-fg-strong',
                collapsed ? 'justify-center px-0' : 'px-3',
              )}
            >
              <Icon size={18} strokeWidth={1.8} aria-hidden="true" />
              <span className={cn(collapsed && 'sr-only')}>{label}</span>
            </Link>
          </li>
          );
        })}
        {pluginAreas.map((area) => (
          <li key={`plugin:${area.id}`}>
            <Link to="/p/$id" params={{ id: area.id }} onClick={onNavigate} title={collapsed ? area.label : undefined} className={linkClass}>
              <Puzzle size={18} strokeWidth={1.8} aria-hidden="true" />
              <span className={cn('truncate', collapsed && 'sr-only')}>{area.label}</span>
            </Link>
          </li>
        ))}
      </ul>

      <div className="mt-auto flex flex-col gap-2 border-t border-rail-divider pt-3">
        {variant === 'docked' && onToggleCollapsed && (
          <button
            type="button"
            onClick={onToggleCollapsed}
            aria-controls={id}
            aria-expanded={!collapsed}
            title={t('shell.toggleMenuHint', { action: t(collapsed ? 'shell.expandMenu' : 'shell.collapseMenu') })}
            className={cn(
              'flex h-10 items-center gap-3 rounded-control text-[13px] text-rail-fg',
              'hover:bg-rail-hover hover:text-rail-fg-strong',
              collapsed ? 'justify-center px-0' : 'px-3',
            )}
          >
            {collapsed ? (
              <PanelLeftOpen size={18} strokeWidth={1.8} aria-hidden="true" />
            ) : (
              <PanelLeftClose size={18} strokeWidth={1.8} aria-hidden="true" />
            )}
            <span className={cn(collapsed && 'sr-only')}>{t(collapsed ? 'shell.expandMenu' : 'shell.collapseMenu')}</span>
          </button>
        )}
        <UserMenu collapsed={collapsed} />
      </div>
    </nav>
  );
}
