import { useNavigate, useRouterState } from '@tanstack/react-router';
import { Database, FilePlus2, FolderPlus, Upload, type LucideIcon } from 'lucide-react';
import { usePluginNewItems } from '../api/plugin-menu';
import { newItemCantSendCsrf } from '../api/csrf-legacy';
import { useSession } from '../api/repo-context';
import type { Permissions } from '../api/bootstrap';
import { useLayoutStore } from './layout-store';
import { t } from '../i18n';

export interface NewActionItem {
  id: string;
  label: string;
  Icon: LucideIcon;
  /** What plugins add to File › New. */
  plugin?: boolean;
  run: () => void;
}

/**
 * Whether the user has every permission a plugin's New item says it needs (CWBA-777). A name this console doesn't
 * know is left out of the check: the plugin still checks on its own page.
 */
export function hasRequired(p: Permissions, requires: string[] | undefined): boolean {
  return (requires ?? []).every((name) => !(name in p) || p[name as keyof Permissions]);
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
  if (!session) return [];
  const p = session.permissions;
  return [
    ...(p.canCreate ? [{ id: 'folder', label: t('shell.newFolder'), Icon: FolderPlus, run: () => setAction('folder') }] : []),
    ...(canUploadTo(p, session.userName, target) ? [{ id: 'upload', label: t('shell.uploadFiles'), Icon: Upload, run: () => setAction('upload') }] : []),
    // A data source needs both Manage Data Sources (hasDataAccess) and Create Content.
    ...(p.hasDataAccess && p.canCreate ? [{ id: 'connection', label: t('shell.databaseConnection'), Icon: Database, run: () => setAction('connection') }] : []),
    // Plugins' New items stay as their plugins declare them, offered only with the permissions they say they need
    // (helix-requires); the plugin still checks on its own page. While the server checks
    // for the CSRF token, editors that can't send it are left out (CWBA-746).
    ...pluginItems.filter((item) => !(session.csrfEnforced && newItemCantSendCsrf(item.url)) && hasRequired(p, item.requires)).map((item) => ({
      id: `plugin:${item.url}`,
      label: item.label,
      Icon: FilePlus2,
      plugin: true,
      run: () => void navigate({ to: '/content', search: { url: item.url, title: item.label } } as never),
    })),
  ];
}
