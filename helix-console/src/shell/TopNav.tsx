/* SPDX-FileCopyrightText: 2027 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { useEffect, useState } from 'react';
import { Link, useNavigate, useRouterState } from '@tanstack/react-router';
import { ChevronDown, MoreHorizontal, Puzzle, type LucideIcon } from 'lucide-react';
import { cn, Menu } from '@helix/ui';
import { visibleNavItems } from './nav-items';
import { NAV_RAIL_ID, RailBrand } from './NavRail';
import { useSession } from '../api/repo-context';
import { usePluginAreas } from '../api/plugin-menu';
import { useHidden } from '../api/hidden';
import { t } from '../i18n';

/** From this width the top bar shows the names of the areas; below it, icons (the names stay for screen readers). */
export const TOP_NAV_WIDE_QUERY = '(min-width: 1280px)';
/** More areas than this (plugin areas add to the six of the console) go under "More". */
export const TOP_NAV_MAX = 7;

function useWide(): boolean {
  const [wide, setWide] = useState(() => (typeof window.matchMedia === 'function' ? window.matchMedia(TOP_NAV_WIDE_QUERY).matches : true));
  useEffect(() => {
    if (typeof window.matchMedia !== 'function') return;
    const query = window.matchMedia(TOP_NAV_WIDE_QUERY);
    const apply = () => setWide(query.matches);
    apply();
    query.addEventListener?.('change', apply);
    return () => query.removeEventListener?.('change', apply);
  }, []);
  return wide;
}

interface Area {
  key: string;
  label: string;
  icon: LucideIcon;
  /** The console area's path, or a plugin's. */
  to: string;
  plugin?: string;
}

/** The areas this person sees, as the side rail lists them: the console's, then the plugins' (CWBA-41, CWBA-1131). */
function useAreas(): Area[] {
  const session = useSession();
  const hidden = useHidden();
  const plugins = usePluginAreas(session.data?.perspectives?.filter((a) => !hidden.menu(a.id))).data ?? [];
  return [
    ...visibleNavItems(session.data).map((n) => ({ key: n.to, label: t(n.label), icon: n.icon, to: n.to })),
    ...plugins.map((a) => ({ key: `plugin:${a.id}`, label: a.label, icon: Puzzle, to: `/p/${a.id}`, plugin: a.id })),
  ];
}

/**
 * The areas in the top bar (CWBA-1499), for a brand that puts the navigation there: the brand's mark and name, then
 * one link per area. Same areas, same order and same permissions as the side rail; in its colours, so the brand's
 * rail setting applies. Below 768 px the bar shows the menu button instead, as with the side rail.
 */
export function TopNav() {
  const areas = useAreas();
  const wide = useWide();
  const navigate = useNavigate();
  const pathname = useRouterState({ select: (s) => s.location.pathname });
  const shown = areas.slice(0, TOP_NAV_MAX);
  const more = areas.slice(TOP_NAV_MAX);
  const current = (a: Area) => pathname.endsWith(a.to) || pathname.includes(`${a.to}/`);
  const linkClass = cn(
    'flex h-10 items-center gap-2 rounded-control text-rail-fg no-underline',
    'hover:bg-rail-hover hover:text-rail-fg-strong',
    'data-[status=active]:bg-rail-active data-[status=active]:font-semibold data-[status=active]:text-rail-fg-strong',
    wide ? 'px-3' : 'justify-center px-2.5',
  );
  return (
    <nav
      id={NAV_RAIL_ID}
      aria-label={t('shell.areas')}
      data-position="top"
      data-compact={!wide}
      className="hidden min-w-0 items-center gap-2 md:flex"
    >
      <div className="mr-3 flex h-10 shrink-0 items-center gap-2.5 text-rail-fg-strong [&_img]:max-w-[180px]">
        <RailBrand collapsed={false} />
      </div>
      <ul className="flex min-w-0 items-center gap-1" role="list">
        {shown.map((a) => (
          <li key={a.key}>
            {a.plugin ? (
              <Link to="/p/$id" params={{ id: a.plugin }} title={wide ? undefined : a.label} className={linkClass}>
                <a.icon size={18} strokeWidth={1.8} aria-hidden="true" />
                <span className={cn('truncate', !wide && 'sr-only')}>{a.label}</span>
              </Link>
            ) : (
              <Link to={a.to as '/home'} title={wide ? undefined : a.label} className={linkClass}>
                <a.icon size={18} strokeWidth={1.8} aria-hidden="true" />
                <span className={cn(!wide && 'sr-only')}>{a.label}</span>
              </Link>
            )}
          </li>
        ))}
        {more.length > 0 && (
          <li>
            <Menu
              align="start"
              items={more.map((a) => ({
                label: a.label,
                icon: <a.icon size={15} aria-hidden="true" />,
                onSelect: () => void (a.plugin ? navigate({ to: '/p/$id', params: { id: a.plugin } }) : navigate({ to: a.to as '/home' })),
              }))}
              trigger={(props) => (
                <button
                  type="button"
                  {...props}
                  aria-label={t('shell.moreAreas')}
                  data-current={more.some(current) || undefined}
                  className={cn(linkClass, 'data-[current]:bg-rail-active data-[current]:font-semibold data-[current]:text-rail-fg-strong')}
                >
                  <MoreHorizontal size={18} strokeWidth={1.8} aria-hidden="true" />
                  {wide && <span>{t('shell.moreAreas')}</span>}
                  {wide && <ChevronDown size={14} aria-hidden="true" />}
                </button>
              )}
            />
          </li>
        )}
      </ul>
    </nav>
  );
}
