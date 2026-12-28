/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { useMutation, useQueryClient } from '@tanstack/react-query';
import { toast } from '@helix/ui';
import { repoKeys, useRepoSource } from '../../api/repo-context';
import { ApiError } from '../../api/http';
import { extensionOfPath, OVERWRITE_MODE, type RepoItem } from '../../api/repo';
import { displayFolder } from './columns';
import { parentOf } from './paths';
import { t } from '../../i18n';

const folderOf = (path: string) => parentOf(path) ?? '/';

/**
 * Whether `name` (no extension) is taken in a folder for `item`: by another file with the same
 * extension, or another folder, of that name or title. The server refuses these too; this says so first.
 */
export function nameTaken(name: string, item: RepoItem, siblings: RepoItem[]): boolean {
  const wanted = name.trim().toLowerCase();
  const ext = item.folder ? '' : extensionOfPath(item.path);
  return siblings.some((s) => {
    if (s.id === item.id || s.folder !== item.folder) return false;
    if (!item.folder && extensionOfPath(s.path) !== ext) return false;
    const base = item.folder ? s.name : s.name.replace(/\.[^.]+$/, '');
    return base.toLowerCase() === wanted || s.title.toLowerCase() === wanted;
  });
}

/** Rename, Move and Duplicate (CWBA-370), each refreshing the listings and saying what it did. */
export function useFileMutations() {
  const source = useRepoSource();
  const queryClient = useQueryClient();
  const refresh = () => queryClient.invalidateQueries({ queryKey: repoKeys.all });
  const failed = (e: Error) => toast(e.message, { tone: 'danger' });

  const rename = useMutation({
    mutationFn: ({ item, name }: { item: RepoItem; name: string }) => source.rename(item.path, name.trim()),
    onSuccess: (_, { name }) => toast(t('files.rename.done', { name: name.trim() })),
    onSettled: refresh,
    onError: failed,
  });

  const move = useMutation({
    mutationFn: async ({ items, folder }: { items: RepoItem[]; folder: string }) => {
      // the server's move fails on a name already there, with nothing to say which: check first
      const there = new Set((await source.listFolder(folder, undefined, { showHidden: true })).children.map((c) => c.name));
      const clash = items.find((i) => there.has(i.name));
      if (clash) throw new ApiError(409, folder, t('files.move.taken', { name: clash.title || clash.name }));
      await source.moveItems(
        folder,
        items.map((i) => i.id),
      );
    },
    onSuccess: (_, { items, folder }) =>
      toast(t('files.move.moved', { count: items.length, name: items[0]?.title ?? '', folder: displayFolder(folder) })),
    onSettled: refresh,
    onError: failed,
  });

  /**
   * "<name> (copy)" in the same folder. The server's copy is named "<name>-Copy" with the original's
   * title, so the copy is found and renamed, which sets its name and title; "(copy 2)" if taken.
   */
  const duplicate = useMutation({
    mutationFn: async (item: RepoItem) => {
      const folder = folderOf(item.path);
      const before = new Set((await source.listFolder(folder)).children.map((c) => c.name));
      await source.copyItems(folder, [item.id], OVERWRITE_MODE.keepBoth);
      const after = (await source.listFolder(folder)).children;
      const made = after.find((c) => !before.has(c.name) && c.folder === item.folder);
      // copied, but not found (another change in between): it keeps the server's name
      if (!made) return made;
      let name = t('files.duplicate.copyName', { name: item.title });
      for (let n = 2; nameTaken(name, made, after); n++) name = t('files.duplicate.copyNameNumbered', { name: item.title, n });
      await source.rename(made.path, name);
      return { ...made, title: name };
    },
    onSuccess: (made, item) => toast(t('files.duplicate.done', { name: made?.title ?? item.title })),
    onSettled: refresh,
    onError: failed,
  });

  return { rename, move, duplicate };
}
