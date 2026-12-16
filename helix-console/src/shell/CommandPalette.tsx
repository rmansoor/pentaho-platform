import { useEffect, useId, useMemo, useRef, useState, type KeyboardEvent, type ReactNode } from 'react';
import { useNavigate } from '@tanstack/react-router';
import { Palette, Rows3, BookOpen, Clock, Eye, EyeOff, FilePlus2, Info, Keyboard, Languages, MessageSquareText, PanelLeft, Puzzle, RefreshCw, Search, Star, Trash2 } from 'lucide-react';
import { cn } from '@helix/ui';
import { usePickList } from '../api/pick-lists';
import { useSession } from '../api/repo-context';
import { useLayoutStore } from './layout-store';
import { visibleNavItems } from './nav-items';
import { useCacheRefresh } from '../features/admin/cache-refresh';
import { usePluginAreas, usePluginCommands, usePluginNewItems } from '../api/plugin-menu';
import { useLoadedOverlays } from '../compat/plugin-state';
import { useSetViewSetting, useViewSettings } from '../api/view-settings';
import { documentationLink } from './AboutDialog';
import { useSetAppearance } from './appearance';
import { currentLanguage, LANGUAGES, t } from '../i18n';

interface Command {
  id: string;
  label: string;
  group: string;
  icon: ReactNode;
  keywords?: string;
  run: () => void;
}

/** Ctrl/Cmd+K: jump to an area, a favorite, or run a shell command, by typing. */
export function CommandPalette() {
  const open = useLayoutStore((s) => s.paletteOpen);
  const setOpen = useLayoutStore((s) => s.setPaletteOpen);
  const toggleRail = useLayoutStore((s) => s.toggleRail);
  const navigate = useNavigate();
  const favorites = usePickList('favorites');
  const recents = usePickList('recent');
  const { settings: view } = useViewSettings();
  const setView = useSetViewSetting();
  const setShellDialog = useLayoutStore((s) => s.setShellDialog);
  const setAppearance = useSetAppearance();
  const session = useSession();
  // Administrators can clear the server's caches from here too (CWBA-362).
  const pluginAreas = usePluginAreas(session.data?.perspectives).data ?? [];
  const loadedOverlays = useLoadedOverlays((s) => s.loaded);
  const pluginCommands = usePluginCommands(loadedOverlays, open).data ?? [];
  // What plugins add to the New menu (a plugin can't add New commands of its own: newmenu is the New menu's)
  const newItems = usePluginNewItems().data ?? [];
  const cacheRefresh = useCacheRefresh(open && session.data?.isAdministrator === true);
  const [query, setQuery] = useState('');
  const [active, setActive] = useState(0);
  const dialogRef = useRef<HTMLDialogElement>(null);
  const inputRef = useRef<HTMLInputElement>(null);
  const listId = useId();

  useEffect(() => {
    const dialog = dialogRef.current;
    if (!dialog) return;
    if (open && !dialog.open) {
      setQuery('');
      setActive(0);
      dialog.showModal();
      // The input mounts before the dialog opens, so autoFocus alone can miss; focus it now.
      inputRef.current?.focus();
    } else if (!open && dialog.open) dialog.close();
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
    // The classic View menu (shell.palette.view): each says what choosing it does, as the Files View menu does.
    const viewCommands: Command[] = [
      {
        id: 'view:hidden',
        label: view.showHiddenFiles ? t('files.view.hideHidden') : t('files.view.showHidden'),
        group: t('shell.palette.view'),
        icon: view.showHiddenFiles ? <EyeOff size={16} aria-hidden="true" /> : <Eye size={16} aria-hidden="true" />,
        run: () => setView.mutate({ name: 'showHiddenFiles', value: !view.showHiddenFiles }),
      },
      {
        id: 'view:tooltips',
        label: view.descriptionsForTooltips ? t('files.view.titleTooltips') : t('files.view.descriptionTooltips'),
        group: t('shell.palette.view'),
        icon: <MessageSquareText size={16} aria-hidden="true" />,
        run: () => setView.mutate({ name: 'descriptionsForTooltips', value: !view.descriptionsForTooltips }),
      },
      {
        id: 'view:tree',
        label: view.showFolderTree ? t('files.view.hideTree') : t('files.view.showTree'),
        group: t('shell.palette.view'),
        keywords: 'folders',
        icon: <PanelLeft size={16} aria-hidden="true" />,
        run: () => setView.mutate({ name: 'showFolderTree', value: !view.showFolderTree }),
      },
    ];
    // The classic Help menu, and the language from the account menu.
    const docs = documentationLink(session.data?.documentationUrl);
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
    const help: Command[] = [
      { id: 'help:shortcuts', label: t('shell.shortcuts.title'), group: t('shell.palette.help'), keywords: 'keys keyboard', icon: <Keyboard size={16} aria-hidden="true" />, run: () => setShellDialog('shortcuts') },
      ...(docs
        ? [{ id: 'help:docs', label: t('shell.account.documentation'), group: t('shell.palette.help'), keywords: 'help manual', icon: <BookOpen size={16} aria-hidden="true" />, run: () => void window.open(docs, '_blank', 'noopener') }]
        : []),
      { id: 'help:about', label: t('shell.account.about'), group: t('shell.palette.help'), keywords: 'version', icon: <Info size={16} aria-hidden="true" />, run: () => setShellDialog('about') },
      {
        id: 'help:language',
        label: `${t('shell.account.language')}: ${LANGUAGES.find((l) => l.code === currentLanguage())?.name ?? ''}`,
        group: t('shell.palette.help'),
        keywords: 'locale language english deutsch',
        icon: <Languages size={16} aria-hidden="true" />,
        run: () => setShellDialog('language'),
      },
    ];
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
      id: `new:${item.url}`,
      label: t('shell.palette.new', { name: item.label }),
      group: t('shell.palette.newGroup'),
      keywords: 'create add',
      icon: <FilePlus2 size={16} aria-hidden="true" />,
      run: go('/content', { url: item.url, title: item.label }),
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
  }, [favorites.data, recents.data, view, setView, setShellDialog, session.data, navigate, toggleRail, setAppearance, cacheRefresh, pluginAreas, pluginCommands, newItems]);

  const results = useMemo(() => {
    const words = query.toLowerCase().split(/\s+/).filter(Boolean);
    return commands.filter((c) => words.every((w) => `${c.label} ${c.keywords ?? ''} ${c.group}`.toLowerCase().includes(w)));
  }, [commands, query]);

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
            <kbd className="font-mono text-[11px] text-fg-muted">Esc</kbd>
          </div>
          <ul id={listId} role="listbox" aria-label={t('shell.palette.commands')} className="m-0 max-h-[50vh] list-none overflow-y-auto p-1.5">
            {results.length === 0 && <li className="px-3 py-6 text-center text-fg-muted">{t('shell.palette.empty')}</li>}
            {results.map((command, index) => {
              const header = command.group !== lastGroup ? command.group : null;
              lastGroup = command.group;
              return (
                <li key={command.id} role="presentation">
                  {header && <div className="px-3 pt-2.5 pb-1 text-[11px] font-semibold tracking-[0.08em] text-fg-muted uppercase">{header}</div>}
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
                  </div>
                </li>
              );
            })}
          </ul>
        </div>
      )}
    </dialog>
  );
}
