/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { useEffect, useId, useLayoutEffect, useMemo, useRef, useState, type KeyboardEvent, type ReactNode } from 'react';
import { useNavigate } from '@tanstack/react-router';
import { Palette, Rows3, Clock, FilePlus2, FileText, PanelLeft, Puzzle, RefreshCw, Search, Star, Table2, Trash2 } from 'lucide-react';
import { useQuery } from '@tanstack/react-query';
import { cn } from '@helix/ui';
import { usePickList } from '../api/pick-lists';
import { useRepoSource, useSession } from '../api/repo-context';
import { datasetKeys, useDatasetSource } from '../api/datasets';
import { rootLabel } from '../features/files/paths';
import { useLayoutStore } from './layout-store';
import { visibleNavItems } from './nav-items';
import { useCacheRefresh } from '../features/admin/cache-refresh';
import { usePluginAreas, usePluginCommands } from '../api/plugin-menu';
import { useLoadedOverlays } from '../compat/plugin-state';
import { pick, useHelpCommands, useViewCommands, type Command as RegistryCommand } from './commands';
import { useNewActions, useNewTarget } from './new-actions';
import { useSetAppearance } from './appearance';
import { t } from '../i18n';
import { useHidden } from '../api/hidden';

interface Command {
  id: string;
  label: string;
  /** Shown after the label, muted: where a found file is. */
  detail?: string;
  group: string;
  icon: ReactNode;
  keywords?: string;
  run: () => void;
}

/** Where a found file is, as the Files columns show it: the first part by its display name ("Public", "Home"). */
function folderOf(path: string): string {
  const parts = path.split('/').filter(Boolean).slice(0, -1);
  return parts.map((p, i) => (i === 0 ? (rootLabel(`/${p}`) ?? p) : p)).join(' / ') || '/';
}

/** How long typing pauses before names are searched, and how many files and datasets are shown (CWBA-1021). */
const SEARCH_DELAY_MS = 300;
const FILE_LIMIT = 20;
const DATASET_LIMIT = 10;

/** Ctrl/Cmd+K: jump to an area, a favorite, a file or dataset, or run a shell command, by typing. */
export function CommandPalette() {
  const open = useLayoutStore((s) => s.paletteOpen);
  const setOpen = useLayoutStore((s) => s.setPaletteOpen);
  const toggleRail = useLayoutStore((s) => s.toggleRail);
  const navigate = useNavigate();
  const favorites = usePickList('favorites');
  const recents = usePickList('recent');
  const setAppearance = useSetAppearance();
  const session = useSession();
  // Administrators can clear the server's caches from here too (CWBA-362).
  // CWBA-1131: a plugin area whose menu entry the plugin guards from this user is left out
  const hidden = useHidden();
  const pluginAreas = usePluginAreas(session.data?.perspectives?.filter((a) => !hidden.menu(a.id))).data ?? [];
  const loadedOverlays = useLoadedOverlays((s) => s.loaded);
  const pluginCommands = usePluginCommands(loadedOverlays, open).data ?? [];
  // What plugins add to the New menu (a plugin can't add New commands of its own: newmenu is the New menu's)
  const newItems = useNewActions(useNewTarget()).filter((a) => a.plugin);
  const viewRegistry = useViewCommands();
  const helpRegistry = useHelpCommands();
  const cacheRefresh = useCacheRefresh(open && session.data?.isAdministrator === true);
  const [query, setQuery] = useState('');
  const [active, setActive] = useState(0);
  const dialogRef = useRef<HTMLDialogElement>(null);
  const inputRef = useRef<HTMLInputElement>(null);
  const listId = useId();

  useEffect(() => {
    if (!open) return;
    setQuery('');
    setActive(0);
  }, [open]);

  // As in @helix/ui's Dialog (CWBA-398): never left modal while hidden or unmounted, since a modal
  // <dialog> makes the rest of the page inert.
  useLayoutEffect(() => {
    const dialog = dialogRef.current;
    if (!dialog || !open) return;
    if (!dialog.open) {
      dialog.showModal();
      // The input mounts before the dialog opens, so autoFocus alone can miss; focus it now.
      inputRef.current?.focus();
    }
    return () => {
      if (dialog.open) dialog.close();
    };
  }, [open]);

  const commands = useMemo<Command[]>(() => {
    const go = (to: string, search?: Record<string, string>) => () => void navigate({ to, search } as never);
    const openPick = (f: { fullPath: string; title: string; kind: string }) =>
      f.kind === 'folder' ? go('/files', { path: f.fullPath }) : go('/view', { path: f.fullPath, title: f.title });
    const areas = visibleNavItems(session.data).map((n) => ({
      id: `go:${n.to}`,
      label: t('shell.palette.goTo', { area: t(n.label) }),
      group: t('shell.areas'),
      icon: <n.icon size={16} aria-hidden="true" />,
      run: go(n.to),
    }));
    const favs = (favorites.data ?? []).map((f) => ({
      id: `fav:${f.fullPath}`,
      label: f.title,
      group: t('shell.palette.favorites'),
      keywords: f.fullPath,
      icon: <Star size={16} aria-hidden="true" />,
      run: openPick(f),
    }));
    // SHL-06: Recent files first, as the palette's groups are ordered.
    const recent = (recents.data ?? []).map((f) => ({
      id: `recent:${f.fullPath}`,
      label: f.title,
      group: t('shell.palette.recent'),
      keywords: f.fullPath,
      icon: <Clock size={16} aria-hidden="true" />,
      run: openPick(f),
    }));
    // The classic View menu and Help menu, and the language: the same commands as the Files View menu and the account
    // menu (shell/commands.tsx).
    const asCommand = (group: string) => (c: RegistryCommand): Command => ({ id: c.id, label: c.label, group, keywords: c.keywords, icon: <c.Icon size={16} aria-hidden="true" />, run: c.run });
    const viewCommands = viewRegistry.map(asCommand(t('shell.palette.view')));
    const appearance: Command[] = [
      ...(['system', 'light', 'dark'] as const).map((theme) => ({
        id: `theme:${theme}`,
        label: t('shell.appearance.themeCommand', { theme: t(`shell.appearance.${theme}`) }),
        group: t('shell.palette.view'),
        keywords: 'appearance colour color mode',
        icon: <Palette size={16} aria-hidden="true" />,
        run: () => setAppearance.mutate({ theme }),
      })),
      ...(['comfortable', 'compact'] as const).map((density) => ({
        id: `density:${density}`,
        label: t('shell.appearance.densityCommand', { density: t(`shell.appearance.${density}`) }),
        group: t('shell.palette.view'),
        keywords: 'appearance spacing',
        icon: <Rows3 size={16} aria-hidden="true" />,
        run: () => setAppearance.mutate({ density }),
      })),
    ];
    const help = pick(helpRegistry, ['help:shortcuts', 'help:docs', 'help:about', 'help:language']).map(asCommand(t('shell.palette.help')));
    const refresh = cacheRefresh.caches.map((c) => ({
      id: `refresh:${c.id}`,
      label: t('shell.palette.refresh', { name: c.label }),
      group: t('shell.palette.admin'),
      // The cache's id too, so "mondrian" finds the Analysis (Mondrian) schema cache, as the classic menu named it.
      keywords: `cache clear reload ${c.id.replace(/([a-z])([A-Z])/g, '$1 $2')}`,
      icon: <RefreshCw size={16} aria-hidden="true" />,
      run: () => void cacheRefresh.refresh(c),
    }));
    const plugins = pluginAreas.map((a) => ({
      id: `go:plugin:${a.id}`,
      label: t('shell.palette.goTo', { area: a.label }),
      group: t('shell.areas'),
      icon: <Puzzle size={16} aria-hidden="true" />,
      run: () => void navigate({ to: '/p/$id', params: { id: a.id } } as never),
    }));
    // Plugins' menu items that open a page (CWBA-41, PLG-03), e.g. CDA's Cache Manager.
    const fromPlugins = pluginCommands.map((c) => ({
      id: `plugin-cmd:${c.url}`,
      label: c.label,
      group: t('shell.palette.plugins'),
      icon: <Puzzle size={16} aria-hidden="true" />,
      run: go('/content', { url: c.url, title: c.label }),
    }));
    // The New menu's plugin entries, the same overlay data (e.g. Studio Pipelines' "Pipeline"): "New Pipeline".
    const fromNewMenu = newItems.map((item) => ({
      id: `new:${item.id.replace(/^plugin:/, '')}`,
      label: t('shell.palette.new', { name: item.label }),
      group: t('shell.palette.newGroup'),
      keywords: 'create add',
      icon: <FilePlus2 size={16} aria-hidden="true" />,
      run: item.run,
    }));
    return [
      ...recent,
      ...areas,
      ...plugins,
      { id: 'go:trash', label: t('shell.palette.goToTrash'), group: t('shell.areas'), icon: <Trash2 size={16} aria-hidden="true" />, run: go('/files/trash') },
      ...favs,
      ...fromNewMenu,
      ...fromPlugins,
      { id: 'rail', label: t('shell.palette.toggleRail'), group: t('shell.palette.view'), keywords: 'sidebar rail', icon: <PanelLeft size={16} aria-hidden="true" />, run: toggleRail },
      ...viewCommands,
      ...appearance,
      ...help,
      ...(refresh.length
        ? [
            { id: 'refresh:all', label: t('shell.palette.refreshAll'), group: t('shell.palette.admin'), keywords: 'cache clear reload', icon: <RefreshCw size={16} aria-hidden="true" />, run: () => void cacheRefresh.refreshAll() },
            ...refresh,
          ]
        : []),
    ];
  }, [favorites.data, recents.data, viewRegistry, helpRegistry, session.data, navigate, toggleRail, setAppearance, cacheRefresh, pluginAreas, pluginCommands, newItems]);

  // CWBA-1021: from 3 letters, file and dataset names across folders, once typing pauses
  const [term, setTerm] = useState('');
  useEffect(() => {
    const id = setTimeout(() => setTerm(query.trim()), SEARCH_DELAY_MS);
    return () => clearTimeout(id);
  }, [query]);
  const searching = open && term.length >= 3;
  const repo = useRepoSource();
  const files = useQuery({
    queryKey: ['name-search', term],
    queryFn: ({ signal }) => repo.searchNames(term, FILE_LIMIT, signal),
    enabled: searching,
    staleTime: 30_000,
  });
  const datasetSource = useDatasetSource();
  const mayUseData = session.data?.permissions?.hasDataAccess === true;
  const datasets = useQuery({ queryKey: datasetKeys.all, queryFn: ({ signal }) => datasetSource.list(signal), enabled: searching && mayUseData, staleTime: 30_000 });

  const results = useMemo(() => {
    const words = query.toLowerCase().split(/\s+/).filter(Boolean);
    const listed = commands.filter((c) => words.every((w) => `${c.label} ${c.keywords ?? ''} ${c.group}`.toLowerCase().includes(w)));
    if (!searching || query.trim() !== term) return listed;
    const go = (to: string, search?: Record<string, string>, params?: Record<string, string>) => () => void navigate({ to, search, params } as never);
    const shown = new Set(listed.map((c) => c.keywords));
    const found: Command[] = (files.data?.items ?? [])
      .filter((f) => !shown.has(f.path))
      .map((f) => ({
        id: `found:${f.path}`,
        label: f.name.replace(/\.[^.]+$/, ''),
        detail: folderOf(f.path),
        group: t('shell.palette.files'),
        keywords: f.path,
        icon: <FileText size={16} aria-hidden="true" />,
        run: go('/view', { path: f.path, title: f.name.replace(/\.[^.]+$/, '') }),
      }));
    const want = term.toLowerCase();
    const data: Command[] = mayUseData
      ? (datasets.data?.datasets ?? [])
          .filter((d) => d.name.toLowerCase().includes(want))
          .slice(0, DATASET_LIMIT)
          .map((d) => ({
            id: `dataset:${d.id}`,
            label: d.name,
            group: t('shell.palette.datasets'),
            icon: <Table2 size={16} aria-hidden="true" />,
            run: go('/datasets/$id', undefined, { id: d.id }),
          }))
      : [];
    return [...listed, ...found, ...data];
  }, [commands, query, term, searching, files.data, datasets.data, mayUseData, navigate]);
  const stillSearching = searching && (query.trim() !== term || files.isFetching);

  const choose = (command: Command | undefined) => {
    if (!command) return;
    setOpen(false);
    command.run();
  };

  function onKeyDown(e: KeyboardEvent<HTMLInputElement>) {
    if (e.key === 'ArrowDown') setActive((i) => Math.min(i + 1, results.length - 1));
    else if (e.key === 'ArrowUp') setActive((i) => Math.max(i - 1, 0));
    else if (e.key === 'Enter') choose(results[active]);
    else return;
    e.preventDefault();
  }

  let lastGroup = '';
  return (
    <dialog
      ref={dialogRef}
      aria-label={t('shell.palette.label')}
      onCancel={(e) => {
        e.preventDefault();
        setOpen(false);
      }}
      onClick={(e) => e.target === dialogRef.current && setOpen(false)}
      className="mx-auto mt-[12vh] w-[min(560px,calc(100vw-32px))] rounded-card border-0 bg-surface p-0 text-fg shadow-overlay backdrop:bg-[rgb(15_18_48/0.45)]"
    >
      {open && (
        <div className="flex flex-col">
          <div className="flex items-center gap-2.5 border-b border-divider px-4">
            <Search size={17} className="text-fg-muted" aria-hidden="true" />
            <input
              ref={inputRef}
              role="combobox"
              aria-expanded="true"
              aria-controls={listId}
              aria-activedescendant={results[active] ? `${listId}-${results[active].id}` : undefined}
              aria-label={t('shell.palette.search')}
              placeholder={t('shell.palette.placeholder')}
              value={query}
              onChange={(e) => {
                setQuery(e.target.value);
                setActive(0);
              }}
              onKeyDown={onKeyDown}
              className="h-14 min-w-0 flex-1 bg-transparent text-[15px] outline-none placeholder:text-fg-muted"
            />
            <kbd className="font-mono text-[12px] text-fg-muted">Esc</kbd>
          </div>
          <ul id={listId} role="listbox" aria-label={t('shell.palette.commands')} className="m-0 max-h-[50vh] list-none overflow-y-auto p-1.5">
            {results.length === 0 && !stillSearching && <li className="px-3 py-6 text-center text-fg-muted">{t('shell.palette.empty')}</li>}
            {results.map((command, index) => {
              const header = command.group !== lastGroup ? command.group : null;
              lastGroup = command.group;
              return (
                <li key={command.id} role="presentation">
                  {header && <div className="px-3 pt-2.5 pb-1 text-[12px] font-semibold tracking-[0.08em] text-fg-muted uppercase">{header}</div>}
                  <div
                    id={`${listId}-${command.id}`}
                    role="option"
                    aria-selected={index === active}
                    onMouseEnter={() => setActive(index)}
                    onClick={() => choose(command)}
                    className={cn(
                      'flex h-10 cursor-pointer items-center gap-3 rounded-[8px] px-3',
                      index === active ? 'bg-accent-soft text-fg' : 'text-fg-soft',
                    )}
                  >
                    <span className="text-fg-muted">{command.icon}</span>
                    <span className="truncate">{command.label}</span>
                    {command.detail && <span className="ml-auto shrink-0 truncate text-[12.5px] text-fg-muted">{command.detail}</span>}
                  </div>
                </li>
              );
            })}
            {stillSearching && (
              <li role="presentation" aria-live="polite" className="px-3 py-2 text-[13px] text-fg-muted">
                {t('shell.palette.searching')}
              </li>
            )}
            {searching && !stillSearching && files.data?.partial && (
              <li role="presentation" className="px-3 py-2 text-[13px] text-fg-muted">
                {t('shell.palette.stoppedEarly')}
              </li>
            )}
            {searching && !stillSearching && files.data?.more && !files.data.partial && (
              <li role="presentation" className="px-3 py-2 text-[13px] text-fg-muted">
                {t('shell.palette.more', { count: FILE_LIMIT })}
              </li>
            )}
            {searching && !stillSearching && files.isError && (
              <li role="presentation" className="px-3 py-2 text-[13px] text-danger-fg">
                {t('shell.palette.searchFailed')}
              </li>
            )}
          </ul>
        </div>
      )}
    </dialog>
  );
}
