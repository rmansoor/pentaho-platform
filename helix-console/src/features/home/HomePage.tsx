/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { Fragment, useMemo, useRef, type KeyboardEvent, type ReactNode } from 'react';
import { Link } from '@tanstack/react-router';
import { useQueries } from '@tanstack/react-query';
import {
  ArrowDown,
  ArrowUp,
  CalendarClock,
  Clock,
  Database,
  ExternalLink,
  FileOutput,
  FolderClosed,
  FolderOpen,
  GripVertical,
  Link2,
  Megaphone,
  MoreHorizontal,
  Star,
  StarOff,
  Trash2,
  X,
  type LucideIcon,
} from 'lucide-react';
import { Button, Card, IconButton, Menu, type MenuItem } from '@helix/ui';
import { moveItem, useEditPickList, usePickList, useToggleFavorite, type PickItem } from '../../api/pick-lists';
import { kindLabel, type RepoItem } from '../../api/repo';
import { useRepoSource } from '../../api/repo-context';
import { ApiError } from '../../api/http';
import { useJobs } from '../../api/scheduler-context';
import { NEW_GROUPS, useNewActions, useNewTarget } from '../../shell/new-actions';
import { useFileActions } from '../files/use-file-actions';
import { formatDateTime } from '../files/format';
import { displayFolder } from '../files/columns';
import { FileKindIcon } from '../files/FileKindIcon';
import { QueryError } from '../files/QueryError';
import { currentLocale, t, type MessageKey } from '../../i18n';
import { useSession } from '../../api/repo-context';
import type { Permission } from '../../api/bootstrap';
import { homeLayout, type HomeLink, type HomeSection, type SafeLink } from './homeLayout';

export interface HomePageProps {
  onOpenFolder: (path: string) => void;
  onOpenFile: (path: string, title: string) => void;
}

const QUICK_ACTIONS: { to: '/files' | '/files/trash' | '/schedules' | '/connections'; label: MessageKey; detail: MessageKey; icon: LucideIcon; requires?: Permission }[] = [
  { to: '/files', label: 'home.browse', detail: 'home.browseDetail', icon: FolderClosed },
  { to: '/schedules', label: 'shell.nav.schedules', detail: 'home.schedulesDetail', icon: CalendarClock, requires: 'canSchedule' },
  { to: '/connections', label: 'shell.nav.datasources', detail: 'home.datasourcesDetail', icon: Database, requires: 'hasDataAccess' },
  { to: '/files/trash', label: 'files.trash', detail: 'home.trashDetail', icon: Trash2 },
];


/** "5 minutes ago", "yesterday", "3 weeks ago". */
export function timeAgo(ms: number, now = Date.now()): string {
  const relative = new Intl.RelativeTimeFormat(currentLocale(), { numeric: 'auto' });
  const seconds = Math.round((ms - now) / 1000);
  const steps: [Intl.RelativeTimeFormatUnit, number][] = [
    ['year', 31_536_000],
    ['month', 2_592_000],
    ['week', 604_800],
    ['day', 86_400],
    ['hour', 3_600],
    ['minute', 60],
  ];
  for (const [unit, size] of steps) {
    if (Math.abs(seconds) >= size) return relative.format(Math.round(seconds / size), unit);
  }
  return t('home.justNow');
}

const parentOf = (path: string) => path.slice(0, path.lastIndexOf('/')) || '/';

/** A pick-list entry as the file actions take it. */
const asItem = (p: PickItem): RepoItem => ({
  id: p.fullPath,
  path: p.fullPath,
  name: p.fullPath.slice(p.fullPath.lastIndexOf('/') + 1),
  title: p.title,
  folder: p.kind === 'folder',
  hidden: false,
  kind: p.kind,
  created: null,
  modified: null,
});

/**
 * HOM-02: recent files the user can no longer open (deleted: 404; access removed: 403) are hidden. Any other
 * failure (a timeout, a 500) keeps the file listed. One look-up per recent file (at most 10), kept for a minute.
 */
function useReachable(items: PickItem[] | undefined) {
  const source = useRepoSource();
  return useQueries({
    queries: (items ?? []).map((i) => ({
      queryKey: ['home', 'reachable', i.fullPath],
      queryFn: async ({ signal }: { signal: AbortSignal }) => {
        await source.getItem(i.fullPath, signal);
        return true;
      },
      retry: false,
      staleTime: 60_000,
    })),
    combine: (results) =>
      new Set(
        (items ?? [])
          .filter((_, n) => {
            const error = results[n]?.error;
            return !(error instanceof ApiError && (error.status === 403 || error.status === 404));
          })
          .map((i) => i.fullPath),
      ),
  });
}

/** HOM-04: the latest 5 files the user's schedules have generated, newest first. */
function useScheduledOutput(enabled: boolean) {
  const source = useRepoSource();
  const jobs = useJobs(enabled); // the server refuses the list without the right to schedule
  const inputs = useMemo(
    () => (enabled ? [...new Set((jobs.data ?? []).map((j) => j.inputFile).filter((f): f is string => !!f))].slice(0, 20) : []),
    [jobs.data, enabled],
  );
  const outputs = useQueries({
    queries: inputs.map((path) => ({
      queryKey: ['home', 'generated', path],
      queryFn: ({ signal }: { signal: AbortSignal }) => source.generatedContent(path, signal),
      retry: false,
      staleTime: 60_000,
    })),
    combine: (results) => ({
      pending: results.some((r) => r.isPending),
      items: results
        .flatMap((r) => r.data ?? [])
        .sort((a, b) => (b.created ?? b.modified ?? new Date(0)).getTime() - (a.created ?? a.modified ?? new Date(0)).getTime())
        .slice(0, 5),
    }),
  });
  return { pending: enabled && (jobs.isPending || outputs.pending), items: outputs.items };
}

/** Work page: create actions, then the user's favorites, recent files and latest scheduled output. */
export function HomePage({ onOpenFolder, onOpenFile }: HomePageProps) {
  const session = useSession();
  // Same rule as the rail: hide ways into areas the bootstrap says this user can't use.
  const quickActions = QUICK_ACTIONS.filter((a) => !a.requires || !session.data || session.data.permissions[a.requires]);
  const canSchedule = session.data?.permissions.canSchedule === true;
  // CWBA-1497: the brand's banner, links card and sections for this user; without one, today's page
  const brandLayout = session.data?.brandLayout;
  const layout = useMemo(() => homeLayout(brandLayout), [brandLayout]);
  const favorites = usePickList('favorites');
  const recents = usePickList('recent');
  const reachable = useReachable(recents.data);
  const shownRecents = useMemo(() => recents.data?.filter((r) => reachable.has(r.fullPath)), [recents.data, reachable]);
  const output = useScheduledOutput(canSchedule && layout.sections.includes('output'));
  const toggleFavorite = useToggleFavorite();
  const editRecents = useEditPickList('recent');
  const editFavorites = useEditPickList('favorites');
  const actions = useFileActions();
  const favoritePaths = new Set(favorites.data?.map((f) => f.fullPath));

  const open = (item: PickItem) => (item.kind === 'folder' ? onOpenFolder(item.fullPath) : onOpenFile(item.fullPath, item.title));
  const showInFolder = (item: PickItem) => onOpenFolder(parentOf(item.fullPath));
  const toggle = (item: PickItem) => toggleFavorite.mutate({ path: item.fullPath, title: item.title, kind: item.kind });

  const star = (item: PickItem) => {
    const on = favoritePaths.has(item.fullPath);
    return (
      <IconButton
        size="sm"
        variant="ghost"
        aria-label={t(on ? 'home.removeFavorite' : 'home.addFavorite', { name: item.title })}
        aria-pressed={on}
        title={on ? t('files.removeFavorite') : t('files.addFavorite')}
        onClick={() => toggle(item)}
      >
        <Star size={16} aria-hidden="true" className={on ? 'fill-highlight text-highlight' : undefined} />
      </IconButton>
    );
  };

  /** HOM-02's row menu; favorites get Move up/down, the keyboard's way to reorder them. */
  const rowMenu = (item: PickItem, list: 'recent' | 'favorites', index: number) => {
    const on = favoritePaths.has(item.fullPath);
    const items: MenuItem[] = [
      ...(actions.canOpenInNewWindow(asItem(item))
        ? [{ label: t('files.ops.openNewWindow'), icon: <ExternalLink size={15} aria-hidden="true" />, onSelect: () => actions.openInNewWindow(asItem(item)) }]
        : []),
      { label: t('home.showInFolder'), icon: <FolderOpen size={15} aria-hidden="true" />, onSelect: () => showInFolder(item) },
      on
        ? { label: t('files.removeFavorite'), icon: <StarOff size={15} aria-hidden="true" />, onSelect: () => toggle(item) }
        : { label: t('files.addFavorite'), icon: <Star size={15} aria-hidden="true" />, onSelect: () => toggle(item) },
      ...(list === 'recent'
        ? [
            {
              label: t('home.removeRecent'),
              icon: <X size={15} aria-hidden="true" />,
              onSelect: () => editRecents.mutate((recents.data ?? []).filter((r) => r.fullPath !== item.fullPath)),
            },
          ]
        : [
            {
              label: t('home.moveUp'),
              icon: <ArrowUp size={15} aria-hidden="true" />,
              separatorBefore: true,
              disabled: index === 0,
              onSelect: () => editFavorites.mutate(moveItem(favorites.data ?? [], index, index - 1)),
            },
            {
              label: t('home.moveDown'),
              icon: <ArrowDown size={15} aria-hidden="true" />,
              disabled: index === (favorites.data?.length ?? 0) - 1,
              onSelect: () => editFavorites.mutate(moveItem(favorites.data ?? [], index, index + 1)),
            },
          ]),
    ];
    return (
      <>
        {star(item)}
        <Menu
          items={items}
          trigger={(props) => (
            <IconButton size="sm" variant="ghost" aria-label={t('home.moreFor', { name: item.title })} {...props}>
              <MoreHorizontal size={16} aria-hidden="true" />
            </IconButton>
          )}
        />
      </>
    );
  };

  // The same list as the New menu (CWBA-412): only what the user may do.
  const create = useNewActions(useNewTarget());
  const browse = (
    <Button size="sm" icon={<FolderClosed size={15} aria-hidden="true" />} onClick={() => onOpenFolder(session.data ? `/home/${session.data.userName}` : '/public')}>
      {t('home.browse')}
    </Button>
  );

  const nodes: Record<HomeSection, ReactNode> = {
    // HOM-01: the New menu's actions, plugins' included; no section for a user who can't create anything.
    create: create.length > 0 && (
      <section aria-labelledby="home-create" className="flex flex-col gap-3">
        <h2 id="home-create" className="m-0 text-[15px] font-bold">
          {t('home.create')}
        </h2>
        {/* Grouped as people think of them (CWBA-785, H2): make something, prepare data, files. */}
        {NEW_GROUPS.map((group) => {
          const items = create.filter((c) => c.group === group);
          if (!items.length) return null;
          return (
            <div key={group} role="group" aria-labelledby={`home-create-${group}`} className="flex flex-col gap-2">
              <h3 id={`home-create-${group}`} className="m-0 text-[12.5px] font-semibold text-fg-muted">
                {t(`home.createGroups.${group}`)}
              </h3>
              <ul className="m-0 grid list-none grid-cols-[repeat(auto-fill,minmax(180px,1fr))] gap-3 p-0">
                {items.map((c) => (
                  <li key={c.id}>
                    <button
                      type="button"
                      onClick={c.run}
                      title={c.label}
                      className="flex h-full w-full items-center gap-3 rounded-card bg-surface p-3.5 text-left font-semibold text-fg shadow-card hover:ring-2 hover:ring-accent-soft"
                    >
                      <span aria-hidden="true" className="grid size-9 shrink-0 place-items-center rounded-[10px] bg-accent-soft text-accent">
                        <c.Icon size={19} strokeWidth={1.9} />
                      </span>
                      {/* CWBA-732: long labels (German, French, qps) wrap instead of being cut; CWBA-785 (L1): hyphenated by language. */}
                      <span className="min-w-0 leading-snug [hyphens:auto] [overflow-wrap:anywhere]">{c.label}</span>
                    </button>
                  </li>
                ))}
              </ul>
            </div>
          );
        })}
      </section>
      ),
    quickActions: (
      <nav aria-label={t('home.quickActions')} className="grid grid-cols-[repeat(auto-fill,minmax(220px,1fr))] gap-4">
        {quickActions.map(({ to, label, detail, icon: Icon }) => (
          <Link
            key={to}
            to={to}
            className="group flex items-center gap-3.5 rounded-card bg-surface p-4 text-fg no-underline shadow-card hover:ring-2 hover:ring-accent-soft"
          >
            <span aria-hidden="true" className="grid size-10 shrink-0 place-items-center rounded-[10px] bg-accent-soft text-accent">
              <Icon size={19} strokeWidth={1.9} />
            </span>
            <span className="flex min-w-0 flex-col">
              <span className="font-bold [hyphens:auto]">{t(label)}</span>
              <span className="line-clamp-2 text-[12.5px] text-fg-muted [hyphens:auto]">{t(detail)}</span>
            </span>
          </Link>
        ))}
      </nav>
    ),
    favorites: (
        <PickListCard
          id="favorites"
          title={t('home.favorites')}
          icon={<Star size={16} aria-hidden="true" />}
          query={favorites}
          items={favorites.data}
          empty={t('home.favoritesEmpty')}
          emptyAction={browse}
          renderMeta={(item) => `${kindLabel(item.kind)} · ${displayFolder(parentOf(item.fullPath))}`}
          onOpen={open}
          action={(item, index) => rowMenu(item, 'favorites', index)}
          onReorder={(from, to) => editFavorites.mutate(moveItem(favorites.data ?? [], from, to))}
        />
    ),
    recent: (
        <PickListCard
          id="recent"
          title={t('home.recent')}
          icon={<Clock size={16} aria-hidden="true" />}
          query={recents}
          items={shownRecents}
          empty={t('home.recentEmpty')}
          emptyAction={browse}
          renderMeta={(item) => `${displayFolder(parentOf(item.fullPath))}${item.lastUse ? ` · ${timeAgo(item.lastUse)}` : ''}`}
          onOpen={open}
          action={(item, index) => rowMenu(item, 'recent', index)}
        />
    ),
    output: canSchedule && (
          <Card className="flex flex-col overflow-hidden lg:col-span-2">
            <h2 id="home-output" className="m-0 flex items-center gap-2 border-b border-divider px-[18px] py-3.5 text-[15px] font-bold">
              <span className="text-fg-muted">
                <FileOutput size={16} aria-hidden="true" />
              </span>
              {t('home.output')}
            </h2>
            {output.pending ? (
              <p className="m-0 px-[18px] py-8 text-fg-muted">{t('common.loading')}</p>
            ) : output.items.length === 0 ? (
              <div className="flex flex-col items-center gap-3 px-[18px] py-8 text-center text-fg-muted">
                <p className="m-0">{t('home.outputEmpty')}</p>
                <Link to="/schedules" className="font-semibold text-accent">
                  {t('home.goToSchedules')}
                </Link>
              </div>
            ) : (
              <ul aria-labelledby="home-output" className="m-0 list-none p-0">
                {output.items.map((f) => (
                  <li key={f.path} className="flex items-center gap-3 border-t border-divider px-[18px] py-2 first:border-t-0">
                    <button
                      type="button"
                      onClick={() => onOpenFile(f.path, f.title)}
                      title={t('home.open', { name: f.title })}
                      className="flex min-w-0 flex-1 items-center gap-3 rounded-[8px] py-1 text-left"
                    >
                      <FileKindIcon kind={f.kind} />
                      <span className="flex min-w-0 flex-col">
                        <span className="truncate font-semibold">{f.title}</span>
                        <span className="truncate text-[12.5px] text-fg-muted">
                          {displayFolder(parentOf(f.path))}
                          {f.created || f.modified ? ` · ${formatDateTime((f.created ?? f.modified)!)}` : ''}
                        </span>
                      </span>
                    </button>
                    <IconButton size="sm" variant="ghost" aria-label={t('home.showInFolderNamed', { name: f.title })} title={t('home.showInFolder')} onClick={() => onOpenFolder(parentOf(f.path))}>
                      <FolderOpen size={16} aria-hidden="true" />
                    </IconButton>
                  </li>
                ))}
              </ul>
            )}
          </Card>
        ),
    links: layout.links.length > 0 && <LinksCard title={layout.linksTitle ?? t('home.links')} links={layout.links} />,
  };
  // In the brand's order (today's without one); the cards next to each other share one grid, as before
  const blocks: ReactNode[] = [];
  let cards: ReactNode[] = [];
  const flush = () => {
    if (cards.length) blocks.push(<div key={`cards-${blocks.length}`} className="grid gap-5 lg:grid-cols-2">{cards}</div>);
    cards = [];
  };
  for (const id of layout.sections) {
    const node = nodes[id];
    if (!node) continue;
    if (CARD_SECTIONS.has(id)) cards.push(<Fragment key={id}>{node}</Fragment>);
    else {
      flush();
      blocks.push(<Fragment key={id}>{node}</Fragment>);
    }
  }
  flush();

  return (
    <div className="flex flex-col gap-7 pt-1">
      <h1 className="m-0 text-[28px] font-extrabold tracking-[-0.02em]">{t('home.title')}</h1>
      {layout.banner && (
        <aside aria-label={t('home.announcement')} className="flex flex-wrap items-center gap-x-3 gap-y-1 rounded-card bg-accent-soft px-4 py-3 text-fg">
          <Megaphone size={17} aria-hidden="true" className="shrink-0 text-accent" />
          {/* the brand's text, shown as text (never HTML) */}
          <span className="min-w-0 flex-1 [overflow-wrap:anywhere]">{layout.banner.text}</span>
          {layout.banner.link && (
            <BrandLink link={layout.banner.link} className="font-semibold text-accent">
              {layout.banner.link.text}
            </BrandLink>
          )}
        </aside>
      )}
      {blocks.length > 0 ? blocks : <p className="m-0 text-fg-muted">{t('home.nothingHere')}</p>}
    </div>
  );
}

/** The sections that are cards: next to each other they share one two-column grid. */
const CARD_SECTIONS = new Set<HomeSection>(['favorites', 'recent', 'output', 'links']);

/** A link of the brand's (already checked): another site opens in a new tab, without an opener or referrer. */
function BrandLink({ link, className, children }: { link: SafeLink; className?: string; children: ReactNode }) {
  return link.external ? (
    <a href={link.url} target="_blank" rel="noopener noreferrer" className={className}>
      {children}
      <span className="sr-only"> ({t('home.newTab')})</span>
    </a>
  ) : (
    <a href={link.url} className={className}>
      {children}
    </a>
  );
}

/** CWBA-1497: the brand's links card. */
function LinksCard({ title, links }: { title: string; links: HomeLink[] }) {
  return (
    <Card className="flex flex-col overflow-hidden">
      <h2 id="home-links" className="m-0 flex items-center gap-2 border-b border-divider px-[18px] py-3.5 text-[15px] font-bold">
        <span className="text-fg-muted">
          <Link2 size={16} aria-hidden="true" />
        </span>
        {title}
      </h2>
      <ul aria-labelledby="home-links" className="m-0 list-none p-0">
        {links.map((l) => (
          <li key={l.id} className="border-t border-divider px-[18px] py-2 first:border-t-0">
            <BrandLink link={l} className="flex items-center gap-2 rounded-[8px] py-1 font-semibold text-fg no-underline hover:text-accent">
              <span className="min-w-0 flex-1 truncate">{l.label}</span>
              {l.external && <ExternalLink size={14} aria-hidden="true" className="shrink-0 text-fg-muted" />}
            </BrandLink>
          </li>
        ))}
      </ul>
    </Card>
  );
}

function PickListCard({
  id,
  title,
  icon,
  query,
  items,
  empty,
  emptyAction,
  renderMeta,
  onOpen,
  action,
  onReorder,
}: {
  id: string;
  title: string;
  icon: ReactNode;
  query: ReturnType<typeof usePickList>;
  /** What to list: the query's items, less any hidden ones. */
  items: PickItem[] | undefined;
  empty: string;
  /** HOM-05: what to do about an empty list. */
  emptyAction?: ReactNode;
  renderMeta: (item: PickItem) => string;
  onOpen: (item: PickItem) => void;
  action: (item: PickItem, index: number) => ReactNode;
  /** HOM-03: drag a row to reorder (Move up/down in the row menu from the keyboard). */
  onReorder?: (from: number, to: number) => void;
}) {
  const headingId = `home-${id}`;
  const dragging = useRef<number | null>(null);
  const onKey = (e: KeyboardEvent, index: number) => {
    // Alt+Shift+↑/↓ moves a favorite, as tabs move with Alt+Shift+←/→.
    if (!onReorder || !items || !e.altKey || !e.shiftKey || (e.key !== 'ArrowUp' && e.key !== 'ArrowDown')) return;
    e.preventDefault();
    const to = index + (e.key === 'ArrowUp' ? -1 : 1);
    // Already first or last: nothing to save.
    if (to < 0 || to >= items.length) return;
    onReorder(index, to);
  };
  return (
    <Card className="flex flex-col overflow-hidden">
      <h2 id={headingId} className="m-0 flex items-center gap-2 border-b border-divider px-[18px] py-3.5 text-[15px] font-bold">
        <span className="text-fg-muted">{icon}</span>
        {title}
      </h2>
      {query.isPending ? (
        <p className="m-0 px-[18px] py-8 text-fg-muted">{t('common.loading')}</p>
      ) : query.isError ? (
        <QueryError error={query.error} onRetry={() => void query.refetch()} />
      ) : !items?.length ? (
        <div className="flex flex-col items-center gap-3 px-[18px] py-8 text-center text-fg-muted">
          <p className="m-0">{empty}</p>
          {emptyAction}
        </div>
      ) : (
        <ul aria-labelledby={headingId} className="m-0 list-none p-0">
          {items.map((item, index) => (
            <li
              key={item.fullPath}
              draggable={!!onReorder}
              onDragStart={(e) => {
                dragging.current = index;
                e.dataTransfer.effectAllowed = 'move';
              }}
              onDragOver={(e) => {
                if (dragging.current !== null) e.preventDefault();
              }}
              onDrop={(e) => {
                e.preventDefault();
                if (dragging.current !== null && dragging.current !== index) onReorder?.(dragging.current, index);
                dragging.current = null;
              }}
              onDragEnd={() => {
                dragging.current = null;
              }}
              className="flex items-center gap-2 border-t border-divider px-[18px] py-2 first:border-t-0"
            >
              {onReorder && <GripVertical size={15} aria-hidden="true" className="-ml-2 shrink-0 cursor-grab text-fg-muted" />}
              <button
                type="button"
                onClick={() => onOpen(item)}
                onKeyDown={(e) => onKey(e, index)}
                title={t('home.open', { name: item.title })}
                className="flex min-w-0 flex-1 items-center gap-3 rounded-[8px] py-1 text-left"
              >
                <FileKindIcon kind={item.kind} />
                <span className="flex min-w-0 flex-col">
                  <span className="truncate font-semibold">{item.title}</span>
                  <span className="truncate text-[12.5px] text-fg-muted">{renderMeta(item)}</span>
                </span>
              </button>
              {action(item, index)}
            </li>
          ))}
        </ul>
      )}
    </Card>
  );
}
