/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { useEffect, useMemo, useState, type DragEvent } from 'react';
import { CalendarPlus, Download, Ellipsis, EllipsisVertical, FolderOpen, RefreshCw, Search, Share2 } from 'lucide-react';
import { Button, ContextMenu, IconButton, Menu, toast, type MenuItem } from '@helix/ui';
import { useCanDownload, useFolderListing, useSchedulableExtensions } from '../../api/repo-context';
import { downloadUrl, extensionOfPath, startDownload } from '../../api/repo';
import { LazyScheduleSheet as ScheduleSheet } from '../schedules/LazyScheduleSheet';
import { LazyRunInBackgroundDialog as RunInBackgroundDialog } from '../schedules/LazyRunInBackgroundDialog';
import type { RepoItem } from '../../api/repo';
import { useFileMenu, type FileActionHandlers, type PasteState } from './file-actions';
import { useFileMutations } from './use-file-mutations';
import { MoveDialog } from './MoveDialog';
import { LazyNewFolderDialog as NewFolderDialog } from './LazyNewFolderDialog';
import { RenameField } from './RenameField';
import { FILE_COLUMNS } from './columns';
import { filterItems } from './filter';
import { FilesLayout, SelectionCount } from './FilesLayout';
import { FileTable, FileTableSkeleton, type Selection } from './FileTable';
import { ancestorsOf, DEFAULT_FOLDER, lastSegment, rootLabel } from './paths';
import type { PropertiesTab } from './PropertiesSheet';
import { lazyDialog, lazySheet } from '../../shell/lazy-sheet';
import { QueryError } from './QueryError';
import { DEFAULT_SORT, nextSort, sortItems, type Sort } from './sorting';
import { useTrashActions } from './use-trash-actions';
import { useFileActions } from './use-file-actions';
import { useDetailsPanel } from './details-panel';
import { useHidden } from '../../api/hidden';

/** FIL-10's panel, downloaded the first time it is shown. */
const LazyDetailsPanel = lazySheet(() =>
  Promise.all([import('./DetailsPanel'), loadTexts('fileDialogs')]).then(([m]) => m.DetailsPanel),
);

/** Downloaded the first time they open, so they stay out of the console's first download. */
const PropertiesSheet = lazySheet<{ target: RepoItem | null; item: RepoItem | null; initialTab?: PropertiesTab; onClose: () => void }>(() =>
  import('./PropertiesSheet').then(({ PropertiesSheet: Sheet }) => (p: { item: RepoItem | null; initialTab?: PropertiesTab; onClose: () => void }) => <Sheet {...p} />),
);
const UploadDialog = lazyDialog(() => Promise.all([import('./UploadDialog'), loadTexts('files')]).then(([m]) => m.UploadDialog));
import { loadTexts, t } from '../../i18n';

export interface FilesPageProps {
  path: string;
  onNavigate: (path: string) => void;
  onOpenTrash: () => void;
  onOpenFile: (path: string, title: string) => void;
}

const NO_SELECTION: Selection = { selected: new Set(), anchor: null };

/** Files area: folder tree, sortable file table and a selection toolbar (Atlas, Helix Files mockup). */
export function FilesPage({ path, onNavigate, onOpenTrash, onOpenFile }: FilesPageProps) {
  const folder = useFolderListing(path);
  const { moveToTrash } = useTrashActions();
  const [sort, setSort] = useState<Sort>(DEFAULT_SORT);
  const [selection, setSelection] = useState<Selection & { path: string }>({ path, ...NO_SELECTION });
  const [properties, setProperties] = useState<{ item: RepoItem; tab: PropertiesTab } | null>(null);
  const [scheduling, setScheduling] = useState<RepoItem | null>(null);
  const [background, setBackground] = useState<RepoItem | null>(null);
  // Upload: files dropped on the page go to this folder; Upload… on a folder's menu goes into that one
  const [upload, setUpload] = useState<{ folder: string; files?: File[] } | null>(null);
  const [dragOver, setDragOver] = useState(false);
  const actions = useFileActions();
  const [menu, setMenu] = useState<{ at: { x: number; y: number } } | null>(null);
  const [moving, setMoving] = useState<RepoItem[] | null>(null);
  const [renaming, setRenaming] = useState<string | null>(null);
  const [newFolderIn, setNewFolderIn] = useState<string | null>(null);
  const mutations = useFileMutations();
  // The filter belongs to one folder, like the selection.
  const [filter, setFilter] = useState<{ path: string; query: string }>({ path, query: '' });
  const query = filter.path === path ? filter.query : '';

  // Selection belongs to one folder; moving to another clears it.
  const current = selection.path === path ? selection : NO_SELECTION;
  // Pages arrive in name order. Any other order, or a filter, needs the whole folder, or it would be wrong.
  const filtering = query.trim() !== '';
  const needsAll = filtering || !(sort.key === DEFAULT_SORT.key && sort.dir === DEFAULT_SORT.dir);
  const { hasMore, loadingMore, loadMore } = folder;
  useEffect(() => {
    if (needsAll && hasMore && !loadingMore) loadMore();
  }, [needsAll, hasMore, loadingMore, loadMore]);
  const items = useMemo(
    () => (folder.data ? sortItems(filterItems(folder.data.children, query), sort, FILE_COLUMNS) : []),
    [folder.data, sort, query],
  );
  const selectedItems = items.filter((i) => current.selected.has(i.id));
  const detailsOpen = useDetailsPanel((s) => s.open);
  const toggleDetails = useDetailsPanel((s) => s.toggle);
  const title = rootLabel(path) ?? folder.data?.folder.title ?? lastSegment(path);

  function open(item: RepoItem) {
    if (item.folder) onNavigate(item.path);
    else onOpenFile(item.path, item.title);
  }

  function trash(itemsToTrash: RepoItem[]) {
    if (!itemsToTrash.length) return;
    moveToTrash.mutate(itemsToTrash, { onSuccess: () => setSelection({ path, ...NO_SELECTION }) });
  }

  // One list of actions for every menu here: each row's ⋮, the context menu and More actions (CWBA-370, CWBA-24).
  const handlers: FileActionHandlers = {
    open,
    openInNewWindow: actions.openInNewWindow,
    edit: actions.edit,
    runInBackground: setBackground,
    schedule: setScheduling,
    newFolder: (f) => setNewFolderIn(f.path),
    upload: (f) => setUpload({ folder: f.path }),
    share: (item) => setProperties({ item, tab: 'sharing' }),
    cut: actions.cut,
    copy: actions.copy,
    paste: () => void actions.paste(path),
    move: setMoving,
    duplicate: (item) => mutations.duplicate.mutate(item),
    rename: (item) => setRenaming(item.id),
    info: (item) => setProperties({ item, tab: 'general' }),
    trash,
  };
  const paste: PasteState = { count: actions.clipboard.items.length, ready: actions.canPaste && !actions.pasting };
  const contextItems = useFileMenu(selectedItems, handlers, { active: !!menu, paste });
  const renamingItem = renaming ? items.find((i) => i.id === renaming) : undefined;

  const hasFiles = (e: DragEvent) => Array.from(e.dataTransfer?.types ?? []).includes('Files');

  return (
    <div
      onDragOver={(e) => {
        if (!hasFiles(e)) return;
        e.preventDefault();
        setDragOver(true);
      }}
      onDragLeave={(e) => {
        if (e.currentTarget === e.target) setDragOver(false);
      }}
      onDrop={(e) => {
        if (!hasFiles(e)) return;
        e.preventDefault();
        setDragOver(false);
        if (e.dataTransfer.files.length) setUpload({ folder: path, files: Array.from(e.dataTransfer.files) });
      }}
      className={dragOver ? 'rounded-card outline-2 outline-dashed outline-accent outline-offset-4' : undefined}
    >
    <FilesLayout
      eyebrow={<Breadcrumb path={path} folderTitle={folder.data?.folder.title} onNavigate={onNavigate} />}
      title={title}
      treePath={path}
      onOpenFolder={onNavigate}
      onOpenTrash={onOpenTrash}
      busy={folder.isPending}
      details={
        // Nothing at all while it's closed: an element is always truthy, and the layout would draw an empty card.
        detailsOpen ? (
          <LazyDetailsPanel
            target={{ folder: folder.data?.folder ?? null, selected: selectedItems, count: folder.data?.children.length }}
            onClose={toggleDetails}
            onOpen={open}
            onProperties={(item) => setProperties({ item, tab: 'general' })}
          />
        ) : undefined
      }
      toolbar={
        <Toolbar
          folder={{ path, title }}
          selected={selectedItems}
          total={folder.data?.children.length}
          more={folder.hasMore}
          shown={filtering ? items.length : undefined}
          query={query}
          onQuery={(next) => setFilter({ path, query: next })}
          refreshing={folder.isFetching && !folder.isPending}
          onRefresh={() => void folder.refetch()}
          onOpen={open}
          onProperties={(item, tab) => setProperties({ item, tab })}
          onSchedule={(item) => setScheduling(item)}
          handlers={handlers}
          paste={paste}
        />
      }
    >
      {folder.isPending ? (
        <FileTableSkeleton />
      ) : folder.isError ? (
        <QueryError
          error={folder.error!}
          onRetry={() => void folder.refetch()}
          secondary={{ label: t('files.goToPublic'), onClick: () => onNavigate(DEFAULT_FOLDER) }}
        />
      ) : items.length === 0 && filtering && !folder.hasMore ? (
        <div className="px-[18px] py-12 text-center">
          <p className="m-0 text-fg-muted">{t('files.filter.none', { query: query.trim() })}</p>
          <Button size="sm" className="mt-3" onClick={() => setFilter({ path, query: '' })}>
            {t('files.filter.clear')}
          </Button>
        </div>
      ) : items.length === 0 && !folder.hasMore ? (
        <p className="m-0 px-[18px] py-12 text-center text-fg-muted">{t('files.empty')}</p>
      ) : (
        <FileTable
          draggable
          label={t('files.filesIn', { folder: title })}
          columns={FILE_COLUMNS}
          items={items}
          sort={sort}
          onSort={(column) => setSort((s) => nextSort(s, column))}
          selection={current}
          onSelectionChange={(next) => setSelection({ path, ...next })}
          onOpen={open}
          onDelete={() => trash(selectedItems.length ? selectedItems : [])}
          onRename={(item) => setRenaming(item.id)}
          onCut={() => actions.cut(selectedItems)}
          onCopy={() => actions.copy(selectedItems)}
          onPaste={() => void actions.paste(path)}
          onContextMenu={(_item, at) => setMenu({ at })}
          rowMenu={(item, tabbable) => <RowMenu item={item} tabbable={tabbable} handlers={handlers} paste={paste} />}
          renaming={
            renamingItem
              ? {
                  id: renamingItem.id,
                  editor: (
                    <RenameField
                      item={renamingItem}
                      siblings={items}
                      onCancel={() => setRenaming(null)}
                      onRename={(name) => {
                        setRenaming(null);
                        mutations.rename.mutate({ item: renamingItem, name });
                      }}
                    />
                  ),
                }
              : undefined
          }
        />
      )}
      {folder.data && folder.hasMore && (
        <div className="flex flex-wrap items-center gap-3 border-t border-divider px-[18px] py-3">
          <span className="text-[13px] text-fg-muted" aria-live="polite">
            {filtering
              ? t('files.paging.loadingAllFilter', { count: folder.data.children.length })
              : needsAll
                ? t('files.paging.loadingAll', { count: items.length })
                : t('files.paging.showingFirst', { count: items.length })}
          </span>
          {!needsAll && (
            <Button size="sm" onClick={loadMore} aria-disabled={loadingMore}>
              {loadingMore ? t('files.paging.loading') : t('files.paging.showMore')}
            </Button>
          )}
        </div>
      )}
      <PropertiesSheet target={properties?.item ?? null} item={properties?.item ?? null} initialTab={properties?.tab} onClose={() => setProperties(null)} />
      <ScheduleSheet target={scheduling ? { kind: 'new', file: scheduling.path, title: scheduling.title } : null} onClose={() => setScheduling(null)} />
      <RunInBackgroundDialog target={background ? { file: background.path, title: background.title } : null} onClose={() => setBackground(null)} />
      <ContextMenu at={menu?.at ?? null} label={t('files.ops.menu')} items={menu ? contextItems : []} onClose={() => setMenu(null)} />
      {actions.dialogs}
      <UploadDialog open={upload !== null} folder={upload?.folder ?? path} initialFiles={upload?.files} onClose={() => setUpload(null)} />
      <NewFolderDialog open={newFolderIn !== null} parent={newFolderIn ?? path} onClose={() => setNewFolderIn(null)} />
      <MoveDialog
        items={moving}
        busy={mutations.move.isPending}
        onClose={() => setMoving(null)}
        onMove={(target) =>
          moving &&
          mutations.move.mutate(
            { items: moving, folder: target },
            {
              onSuccess: () => setSelection({ path, ...NO_SELECTION }),
              onSettled: () => setMoving(null),
            },
          )
        }
      />
    </FilesLayout>
    </div>
  );
}

function Breadcrumb({ path, folderTitle, onNavigate }: { path: string; folderTitle?: string; onNavigate: (path: string) => void }) {
  const crumbs = ancestorsOf(path);
  return (
    <nav aria-label={t('files.breadcrumb')}>
      <ol className="m-0 flex list-none flex-wrap items-center gap-1 p-0 text-[13px] text-fg-muted">
        <li>{t('files.title')}</li>
        {crumbs.map((crumb, i) => {
          const last = i === crumbs.length - 1;
          const label = rootLabel(crumb) ?? (last && folderTitle ? folderTitle : lastSegment(crumb));
          return (
            <li key={crumb} className="flex items-center gap-1">
              <span aria-hidden="true">/</span>
              {last ? (
                <span aria-current="page">{label}</span>
              ) : (
                <a
                  href={`?path=${encodeURIComponent(crumb)}`}
                  onClick={(e) => {
                    e.preventDefault();
                    onNavigate(crumb);
                  }}
                  className="text-fg-muted no-underline hover:text-accent hover:underline"
                >
                  {label}
                </a>
              )}
            </li>
          );
        })}
      </ol>
    </nav>
  );
}

const disabledLook = 'aria-disabled:cursor-not-allowed aria-disabled:opacity-50';

function Toolbar({
  folder,
  selected,
  total,
  more,
  shown,
  query,
  onQuery,
  refreshing,
  onRefresh,
  onOpen,
  onProperties,
  onSchedule,
  handlers,
  paste,
}: {
  /** The folder being browsed: what Download exports when nothing is selected. */
  folder: { path: string; title: string };
  selected: RepoItem[];
  total?: number;
  /** More children on the server than `total`. */
  more?: boolean;
  /** How many match the filter, while filtering. */
  shown?: number;
  query: string;
  onQuery: (query: string) => void;
  refreshing: boolean;
  onRefresh: () => void;
  onOpen: (item: RepoItem) => void;
  onProperties: (item: RepoItem, tab: PropertiesTab) => void;
  onSchedule: (item: RepoItem) => void;
  /** The file actions, as in each row's menu. */
  handlers: FileActionHandlers;
  paste: PasteState;
}) {
  const single = selected.length === 1 ? selected[0] : undefined;
  const canOpen = !!single;
  const schedulable = useSchedulableExtensions();
  const hidden = useHidden();
  // CWBA-1131: scheduling needs the type's run permission
  const canSchedule = !!single && !single.folder && !!schedulable.data?.includes(extensionOfPath(single.path)) && hidden.canRun(single.path);
  const scheduleReason = !single
    ? t('files.reasons.scheduleSelect')
    : single.folder
      ? t('files.reasons.scheduleFolder')
      : canSchedule
        ? undefined
        : t('files.reasons.scheduleType');
  const openReason = !single ? t('files.reasons.open') : undefined;
  // More actions: the selection's actions, as in its row menu, without those that have a button here
  const [menuOpen, setMenuOpen] = useState(false);
  const actions = useFileMenu(selected, handlers, { active: menuOpen, exclude: ['open', 'share', 'schedule'], paste });
  // With nothing selected, it's about the folder: Paste here, or download the folder as a .zip.
  const canDownloadFolder = useCanDownload(selected.length === 0 && menuOpen ? folder.path : undefined);
  const folderName = folder.path.slice(folder.path.lastIndexOf('/') + 1) || folder.title;
  const menuItems: MenuItem[] =
    selected.length > 0
      ? actions
      : [
          ...actions,
          {
            label: t('files.downloadFolder'),
            icon: <Download size={15} aria-hidden="true" />,
            onSelect: () => {
              startDownload(downloadUrl(folder.path));
              toast(t('files.downloadStarted', { name: folderName }));
            },
            disabled: canDownloadFolder.data !== true,
            reason: canDownloadFolder.data === false ? t('files.reasons.download') : undefined,
            separatorBefore: actions.length > 0,
          },
        ];

  return (
    <>
      <SelectionCount selected={selected.length} total={total} more={more} shown={shown} />
      <label className="flex h-9 min-w-[180px] flex-1 items-center gap-2 rounded-control border border-border bg-surface px-3 sm:max-w-[280px]">
        <Search size={15} className="text-fg-muted" aria-hidden="true" />
        <span className="sr-only">{t('files.filter.label')}</span>
        <input
          type="search"
          data-shortcut="filter"
          value={query}
          onChange={(e) => onQuery(e.target.value)}
          onKeyDown={(e) => {
            if (e.key === 'Escape' && query) {
              e.stopPropagation();
              onQuery('');
            }
          }}
          placeholder={t('files.filter.placeholder')}
          className="min-w-0 flex-1 bg-transparent text-fg outline-none placeholder:text-fg-muted"
        />
      </label>
      <div className="flex-1" />
      <IconButton size="sm" variant="ghost" aria-label={t('common.refresh')} title={t('common.refresh')} onClick={onRefresh}>
        <RefreshCw size={16} aria-hidden="true" className={refreshing ? 'animate-spin motion-reduce:animate-none' : undefined} />
      </IconButton>
      <Button
        size="sm"
        variant="primary"
        icon={<FolderOpen size={15} aria-hidden="true" />}
        aria-disabled={!canOpen}
        title={openReason}
        onClick={() => canOpen && single && onOpen(single)}
        className={disabledLook}
      >
        {t('files.open')}
      </Button>
      <Button
        size="sm"
        icon={<Share2 size={15} aria-hidden="true" />}
        aria-disabled={!single}
        title={single ? undefined : t('files.reasons.share')}
        onClick={() => single && onProperties(single, 'sharing')}
        className={disabledLook}
      >
        {t('files.share')}
      </Button>
      <Button
        size="sm"
        icon={<CalendarPlus size={15} aria-hidden="true" />}
        aria-disabled={!canSchedule}
        title={scheduleReason}
        onClick={() => canSchedule && single && onSchedule(single)}
        className={disabledLook}
      >
        {t('files.schedule')}
      </Button>
      <Menu
        items={menuItems}
        onOpenChange={setMenuOpen}
        trigger={(props) => (
          <IconButton size="sm" aria-label={t('files.moreActions')} title={t('files.moreActions')} {...props}>
            <Ellipsis size={16} aria-hidden="true" />
          </IconButton>
        )}
      />
    </>
  );
}

/** A row's ⋮ menu: every action that applies to that item (CWBA-370); permissions load when it opens. */
function RowMenu({ item, tabbable, handlers, paste }: { item: RepoItem; tabbable: boolean; handlers: FileActionHandlers; paste: PasteState }) {
  const [open, setOpen] = useState(false);
  const items = useFileMenu([item], handlers, { active: open, paste });
  return (
    <Menu
      items={items}
      onOpenChange={setOpen}
      trigger={(props) => (
        <IconButton
          size="sm"
          variant="ghost"
          aria-label={t('files.menu.rowLabel', { name: item.title })}
          title={t('files.menu.rowLabel', { name: item.title })}
          tabIndex={tabbable ? 0 : -1}
          {...props}
        >
          <EllipsisVertical size={16} aria-hidden="true" />
        </IconButton>
      )}
    />
  );
}
