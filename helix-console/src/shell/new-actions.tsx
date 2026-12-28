/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { useNavigate, useRouterState } from '@tanstack/react-router';
import { Boxes, ChartColumn, Database, FilePlus2, FileText, FolderPlus, LayoutDashboard, Shuffle, Table2, Upload, type LucideIcon } from 'lucide-react';
import { usePluginNewItems } from '../api/plugin-menu';
import { newItemCantSendCsrf } from '../api/csrf-legacy';
import { useSession } from '../api/repo-context';
import type { Permissions } from '../api/bootstrap';
import { useLayoutStore } from './layout-store';
import { useHidden } from '../api/hidden';
import { hasRequired } from './has-required';
import { t } from '../i18n';

/** Where an action sits on Home and in the New menu (CWBA-785, H2). */
export type NewGroup = 'present' | 'data' | 'files';
export const NEW_GROUPS: NewGroup[] = ['present', 'data', 'files'];

export interface NewActionItem {
  id: string;
  label: string;
  Icon: LucideIcon;
  group: NewGroup;
  /** What plugins add to File › New. */
  plugin?: boolean;
  run: () => void;
}

// Kept in its own module so the file menu can use it without this one (CWBA-1022).
export { hasRequired } from './has-required';

/**
 * What a plugin's New item makes, from its address: its group, its icon (as Files shows that type) and its place in
 * the group. Unknown items go last under "Analyse and present".
 */
export function pluginKind(url: string): { group: NewGroup; Icon: LucideIcon; rank: number } {
  const u = url.toLowerCase();
  const type = /[?&]type=([a-z-]+)/.exec(u)?.[1];
  if (u.includes('/studio-reporting/') || type === 'report') return { group: 'present', Icon: FileText, rank: 0 };
  if (type === 'analysis' || u.includes('/analyzer')) return { group: 'present', Icon: ChartColumn, rank: 1 };
  if (u.includes('/studio-dashboards/') || type === 'dashboard') return { group: 'present', Icon: LayoutDashboard, rank: 2 };
  if (u.includes('/studio-models/')) return { group: 'data', Icon: Boxes, rank: 2 };
  if (u.includes('/studio-pipelines/')) return { group: 'data', Icon: Shuffle, rank: 3 };
  return { group: 'present', Icon: FilePlus2, rank: 3 };
}

/** Groups in order, then each item's place in its group; the same items keep their order otherwise. */
export function groupNewActions(items: (NewActionItem & { rank: number })[]): NewActionItem[] {
  return items
    .map((item, i) => ({ item, i }))
    .sort((a, b) => NEW_GROUPS.indexOf(a.item.group) - NEW_GROUPS.indexOf(b.item.group) || a.item.rank - b.item.rank || a.i - b.i)
    .map(({ item: { rank: _rank, ...item } }) => item);
}

const inside = (folder: string, root: string) => folder === root || folder.startsWith(`${root}/`);

/**
 * Whether the server will take an upload into this folder (SystemUtils.canUpload): read and create, plus Publish
 * or Administer Security, unless it goes into the user's own home folder.
 */
export function canUploadTo(p: Permissions, user: string, folder: string): boolean {
  return p.canRead && p.canCreate && (p.canAdminister || p.canPublish || inside(folder, `/home/${user}`));
}

/** Where new things go: the folder being browsed in Files, else the user's home folder. */
export function useNewTarget(): string {
  const session = useSession();
  const location = useRouterState({ select: (s) => s.location });
  const browsing = location.pathname.endsWith('/files') ? (location.search as { path?: string }).path : undefined;
  return browsing ?? (session.data ? `/home/${session.data.userName}` : '/public');
}

/**
 * The New menu's actions, also Home's Create cards (CWBA-412): only what the user may do, so nothing is offered that
 * would fail at the end. Empty until the session says who the user is.
 */
export function useNewActions(target: string): NewActionItem[] {
  const session = useSession().data;
  const navigate = useNavigate();
  const setAction = useLayoutStore((s) => s.setNewAction);
  const pluginItems = usePluginNewItems().data ?? [];
  const hidden = useHidden();
  if (!session) return [];
  const p = session.permissions;
  return groupNewActions([
    ...(p.canCreate ? [{ id: 'folder', label: t('shell.newFolder'), Icon: FolderPlus, group: 'files' as const, rank: 0, run: () => setAction('folder') }] : []),
    ...(canUploadTo(p, session.userName, target)
      ? [{ id: 'upload', label: t('shell.uploadFiles'), Icon: Upload, group: 'files' as const, rank: 1, run: () => setAction('upload') }]
      : []),
    // A data source, and a dataset, need both Manage Data Sources (hasDataAccess) and Create Content.
    ...(p.hasDataAccess && p.canCreate
      ? [
          { id: 'dataset', label: t('shell.newDataset'), Icon: Table2, group: 'data' as const, rank: 0, run: () => void navigate({ to: '/datasets/new' }) },
          { id: 'connection', label: t('shell.databaseConnection'), Icon: Database, group: 'data' as const, rank: 1, run: () => setAction('connection') },
        ]
      : []),
    // Plugins' New items stay as their plugins declare them, offered only with the permissions they say they need
    // (helix-requires); the plugin still checks on its own page. While the server checks
    // for the CSRF token, editors that can't send it are left out (CWBA-746).
    // CWBA-1131: and not when the plugin's own guards leave the user out (or the plugin is not installed); an item whose
    // plugin declares no guard stays, and the server still refuses what the user may not do.
    ...pluginItems
      .filter((item) => !(session.csrfEnforced && newItemCantSendCsrf(item.url)) && hasRequired(p, item.requires) && !hidden.newItem(item.url))
      .map((item) => ({
      id: `plugin:${item.url}`,
      label: item.label,
      ...pluginKind(item.url),
      plugin: true,
      run: () => void navigate({ to: '/content', search: { url: item.url, title: item.label } } as never),
    })),
  ]);
}
