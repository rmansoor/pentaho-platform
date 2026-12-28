/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import type { ReactNode } from 'react';
import { useQuery } from '@tanstack/react-query';
import {
  CalendarPlus,
  ClipboardPaste,
  Copy,
  CopyPlus,
  Download,
  ExternalLink,
  FolderInput,
  FolderOpen,
  FolderPlus,
  Hourglass,
  Info,
  PencilLine,
  Scissors,
  Share2,
  Shuffle,
  Star,
  TextCursorInput,
  Trash2,
  Upload,
} from 'lucide-react';
import { toast, type MenuItem } from '@helix/ui';
import { downloadItems } from './download-items';
import { repoKeys, useCanDownload, useEditors, useOpeners, useRepoSource, useSchedulableExtensions, useSession } from '../../api/repo-context';
import {
  downloadItemsUrl,
  downloadUrl,
  extensionOfPath,
  MAX_DOWNLOAD_URL_LENGTH,
  startDownload,
  webDesignerUrl,
  type FileAccess,
  type RepoItem,
} from '../../api/repo';
import { usePickList, useToggleFavorite } from '../../api/pick-lists';
import { useOpenInPipelines } from '../viewer/open-in-pipelines';
import { useEngines } from '../../api/engines';
import { useHidden } from '../../api/hidden';
import { t, type MessageKey } from '../../i18n';

/** Every action a file or folder can offer, in menu order (CWBA-370). */
export type FileActionId =
  | 'open'
  | 'openInNewWindow'
  | 'openInPipelines'
  | 'edit'
  | 'runInBackground'
  | 'schedule'
  | 'newFolder'
  | 'upload'
  | 'favorite'
  | 'download'
  | 'share'
  | 'cut'
  | 'copy'
  | 'paste'
  | 'move'
  | 'duplicate'
  | 'rename'
  | 'info'
  | 'trash';

/**
 * What each action does where the menu is. An action without a handler isn't offered there (the
 * viewer has no Open, say). Favorite and Download need none: they work the same everywhere.
 */
export interface FileActionHandlers {
  open?: (item: RepoItem) => void;
  /** The plugin's own page in a browser tab of its own (CWBA-24). */
  openInNewWindow?: (item: RepoItem) => void;
  /** Opens the file's editor (its registered EDIT perspective) in the console. */
  edit?: (item: RepoItem) => void;
  runInBackground?: (item: RepoItem) => void;
  schedule?: (item: RepoItem) => void;
  newFolder?: (folder: RepoItem) => void;
  upload?: (folder: RepoItem) => void;
  share?: (item: RepoItem) => void;
  /** The console's clipboard (CWBA-24): Paste puts what was cut or copied into the folder being browsed. */
  cut?: (items: RepoItem[]) => void;
  copy?: (items: RepoItem[]) => void;
  paste?: () => void;
  move?: (items: RepoItem[]) => void;
  duplicate?: (item: RepoItem) => void;
  rename?: (item: RepoItem) => void;
  info?: (item: RepoItem) => void;
  trash?: (items: RepoItem[]) => void;
}

/** The labels and icons, shared by menus and toolbar buttons so they always match. */
export const FILE_ACTION_LOOK: Record<FileActionId, { label: MessageKey; icon: ReactNode }> = {
  open: { label: 'files.menu.open', icon: <FolderOpen size={15} aria-hidden="true" /> },
  openInNewWindow: { label: 'files.ops.openNewWindow', icon: <ExternalLink size={15} aria-hidden="true" /> },
  openInPipelines: { label: 'files.menu.openInPipelines', icon: <Shuffle size={15} aria-hidden="true" /> },
  edit: { label: 'files.menu.edit', icon: <PencilLine size={15} aria-hidden="true" /> },
  runInBackground: { label: 'files.menu.runInBackground', icon: <Hourglass size={15} aria-hidden="true" /> },
  schedule: { label: 'files.menu.schedule', icon: <CalendarPlus size={15} aria-hidden="true" /> },
  newFolder: { label: 'files.menu.newFolder', icon: <FolderPlus size={15} aria-hidden="true" /> },
  upload: { label: 'files.menu.upload', icon: <Upload size={15} aria-hidden="true" /> },
  favorite: { label: 'files.addFavorite', icon: <Star size={15} aria-hidden="true" /> },
  download: { label: 'files.menu.download', icon: <Download size={15} aria-hidden="true" /> },
  share: { label: 'files.menu.share', icon: <Share2 size={15} aria-hidden="true" /> },
  cut: { label: 'files.ops.cut', icon: <Scissors size={15} aria-hidden="true" /> },
  copy: { label: 'files.ops.copy', icon: <Copy size={15} aria-hidden="true" /> },
  paste: { label: 'files.ops.paste', icon: <ClipboardPaste size={15} aria-hidden="true" /> },
  move: { label: 'files.menu.move', icon: <FolderInput size={15} aria-hidden="true" /> },
  duplicate: { label: 'files.menu.duplicate', icon: <CopyPlus size={15} aria-hidden="true" /> },
  rename: { label: 'files.menu.rename', icon: <TextCursorInput size={15} aria-hidden="true" /> },
  info: { label: 'files.menu.info', icon: <Info size={15} aria-hidden="true" /> },
  trash: { label: 'files.menu.trash', icon: <Trash2 size={15} aria-hidden="true" /> },
};

/** What the signed-in user may do with one item; loaded only while `enabled` (a menu is open). */
export function useFileAccess(item: RepoItem | undefined, enabled: boolean) {
  const source = useRepoSource();
  return useQuery({
    queryKey: [...repoKeys.all, 'access', item?.path ?? ''],
    queryFn: ({ signal }) => source.getAccess(item!.path, signal),
    enabled: enabled && !!item,
    staleTime: 30_000,
  });
}

type Needs = keyof FileAccess | 'moveOut';
interface Entry {
  id: FileActionId;
  group: number;
  onSelect: () => void;
  needs?: Needs;
  label?: string;
  /** Shown, but not usable now: why. */
  unavailable?: string;
}

/** What Paste would put here: how many items, and whether it can run now. */
export interface PasteState {
  count: number;
  ready: boolean;
}

/**
 * The one list behind every file menu (CWBA-370, CWBA-24): the row's ⋮ menu, the context menu, the
 * toolbar's More actions and the viewer's. One item: every action that applies to its type and that
 * the user may take, grouped Open / Open in new window / Edit / Run / Schedule; Favorite / Download /
 * Share; Cut / Copy / Paste / Move / Duplicate / Rename; Info; and Send to trash last. Several items:
 * Cut, Copy, Paste, Move and Send to trash. None: Paste. Actions that need a permission on the item
 * wait for it ("Checking…") and are left out without it; Paste with nothing to paste says why.
 *
 * `active`: whether the menu is showing; permissions are loaded only then.
 */
const parentPath = (path: string) => path.slice(0, path.lastIndexOf('/')) || '/';

export function useFileMenu(
  items: RepoItem[],
  handlers: FileActionHandlers,
  { active = true, exclude = [], paste }: { active?: boolean; exclude?: FileActionId[]; paste?: PasteState } = {},
): MenuItem[] {
  const single = items.length === 1 ? items[0] : undefined;
  const access = useFileAccess(single, active);
  const session = useSession();
  const editors = useEditors();
  const openers = useOpeners();
  const schedulable = useSchedulableExtensions();
  const engines = useEngines();
  // CWBA-1131: what the plugins' permissions leave the user (the server refuses the same)
  const hidden = useHidden();
  const favorites = usePickList('favorites');
  const toggleFavorite = useToggleFavorite();
  // several items: may this user download at all (the server checks each item when it's chosen)
  const canDownload = useCanDownload(active ? (single?.path ?? items[0]?.path) : undefined);
  const repoSource = useRepoSource();
  // CWBA-1022: a transformation or job opens in Studio Pipelines, when it's installed
  const openInPipelines = useOpenInPipelines(items.length === 1 && !items[0]!.folder ? items[0]!.path : undefined);

  const entries: Entry[] = [];
  const add = (handler: unknown, entry: Entry) => {
    if (handler && !exclude.includes(entry.id)) entries.push(entry);
  };
  /** Cut and Copy what's selected; Paste into the folder being browsed, saying why when it can't. */
  const addClipboard = (selection: RepoItem[]) => {
    if (selection.length) {
      // pasting what was cut moves it: as Move, it needs to change and delete the item (checked for one item)
      add(handlers.cut, { id: 'cut', group: 3, needs: selection.length === 1 ? 'moveOut' : undefined, onSelect: () => handlers.cut?.(selection) });
      add(handlers.copy, { id: 'copy', group: 3, onSelect: () => handlers.copy?.(selection) });
    }
    add(handlers.paste, {
      id: 'paste',
      group: 3,
      label: t('files.ops.paste', { count: paste?.count ?? 0 }),
      onSelect: () => handlers.paste?.(),
      ...(paste?.ready ? {} : { unavailable: t('files.reasons.paste') }),
    });
  };

  if (single) {
    const item = single;
    const permissions = session.data?.permissions;
    const ext = item.folder ? '' : extensionOfPath(item.path);
    add(handlers.open, { id: 'open', group: 1, onSelect: () => handlers.open?.(item) });
    if (!item.folder && openers.data?.[ext])
      add(handlers.openInNewWindow, { id: 'openInNewWindow', group: 1, onSelect: () => handlers.openInNewWindow?.(item) });
    // CWBA-1032: a file whose engine is missing keeps Open (which says what it needs), Download, Share, Move and
    // Delete; Edit needs the engine's designer, Run and Schedule its runtime.
    const engine = item.folder ? null : engines.engineFor(item.path);
    if (openInPipelines && (!engine || engine.designer) && hidden.canEdit(item.path)) add(true, { id: 'openInPipelines', group: 1, onSelect: openInPipelines });
    if (!item.folder) {
      // the type's editor in the console; a Report Designer report has the web Report Designer
      const editor = editors.data?.[ext];
      const mayEdit = (!engine || engine.designer) && hidden.canEdit(item.path);
      if (editor && mayEdit) add(handlers.edit, { id: 'edit', group: 1, needs: 'write', onSelect: () => handlers.edit?.(item) });
      else if (ext === 'prpt' && mayEdit)
        add(true, { id: 'edit', group: 1, needs: 'write', onSelect: () => window.open(webDesignerUrl(item.path), '_blank', 'noopener') });
      const canRun = !!schedulable.data?.includes(ext) && (!engine || engine.runtime) && hidden.canRun(item.path);
      if (canRun && permissions?.canExecuteSchedules !== false)
        add(handlers.runInBackground, { id: 'runInBackground', group: 1, onSelect: () => handlers.runInBackground?.(item) });
      if (canRun && permissions?.canSchedule !== false)
        add(handlers.schedule, { id: 'schedule', group: 1, onSelect: () => handlers.schedule?.(item) });
      const favorite = !!favorites.data?.some((f) => f.fullPath === item.path);
      add(true, {
        id: 'favorite',
        group: 2,
        label: favorite ? t('files.removeFavorite') : t('files.addFavorite'),
        onSelect: () => toggleFavorite.mutate({ path: item.path, title: item.title, kind: item.kind }),
      });
    } else {
      add(handlers.newFolder, { id: 'newFolder', group: 1, needs: 'write', onSelect: () => handlers.newFolder?.(item) });
      add(handlers.upload, { id: 'upload', group: 1, needs: 'write', onSelect: () => handlers.upload?.(item) });
    }
    if (canDownload.data === true) {
      add(true, {
        id: 'download',
        group: 2,
        label: item.folder ? t('files.menu.downloadZip') : t('files.menu.download'),
        onSelect: () => {
          startDownload(downloadUrl(item.path, { zip: item.folder }));
          toast(item.folder ? t('files.downloadStarted', { name: item.name }) : t('files.menu.downloadingFile', { name: item.name }));
        },
      });
    }
    add(handlers.share, { id: 'share', group: 2, needs: 'manage', onSelect: () => handlers.share?.(item) });
    addClipboard([item]);
    add(handlers.move, { id: 'move', group: 3, needs: 'moveOut', onSelect: () => handlers.move?.([item]) });
    // a copy is new content in the same folder: Create Content
    if (!item.folder && permissions?.canCreate !== false)
      add(handlers.duplicate, { id: 'duplicate', group: 3, onSelect: () => handlers.duplicate?.(item) });
    add(handlers.rename, { id: 'rename', group: 3, needs: 'write', onSelect: () => handlers.rename?.(item) });
    add(handlers.info, { id: 'info', group: 4, onSelect: () => handlers.info?.(item) });
    add(handlers.trash, { id: 'trash', group: 5, needs: 'delete', onSelect: () => handlers.trash?.([item]) });
  } else if (items.length > 1) {
    // the server checks each item; a refusal comes back as a message
    if (canDownload.data === true) {
      // CWBA-480: one zip of the selected items (a selection is always of one folder), offered while its address
      // stays short enough for every proxy
      const folder = parentPath(items[0]!.path);
      const names = items.map((i) => i.path.slice(i.path.lastIndexOf('/') + 1));
      const tooLong = downloadItemsUrl(folder, names).length > MAX_DOWNLOAD_URL_LENGTH;
      add(true, {
        id: 'download',
        group: 2,
        label: t('files.menu.downloadItems', { count: items.length }),
        onSelect: () => void downloadItems(repoSource, folder, names),
        ...(tooLong ? { unavailable: t('files.reasons.downloadTooMany') } : {}),
      });
    }
    addClipboard(items);
    add(handlers.move, { id: 'move', group: 3, onSelect: () => handlers.move?.(items) });
    add(handlers.trash, { id: 'trash', group: 5, onSelect: () => handlers.trash?.(items) });
  } else {
    addClipboard([]);
  }

  const allowed = (needs: Needs | undefined): 'yes' | 'no' | 'checking' => {
    if (!needs) return 'yes';
    if (access.data) {
      const a = access.data;
      return (needs === 'moveOut' ? a.write && a.delete : a[needs]) ? 'yes' : 'no';
    }
    return access.isPending && active ? 'checking' : 'no';
  };

  const out: MenuItem[] = [];
  let group = 0;
  for (const e of entries) {
    const state = allowed(e.needs);
    if (state === 'no') continue;
    const look = FILE_ACTION_LOOK[e.id];
    out.push({
      label: e.label ?? t(look.label),
      icon: look.icon,
      onSelect: e.onSelect,
      ...(state === 'checking' ? { disabled: true, reason: t('files.menu.checking') } : {}),
      ...(e.unavailable ? { disabled: true, reason: e.unavailable } : {}),
      ...(e.id === 'trash' ? { tone: 'danger' as const } : {}),
      ...(out.length > 0 && e.group !== group ? { separatorBefore: true } : {}),
    });
    group = e.group;
  }
  return out;
}
