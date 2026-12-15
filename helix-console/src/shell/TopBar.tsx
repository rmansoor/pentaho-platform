import { useEffect } from 'react';
import { useNavigate, useRouterState } from '@tanstack/react-router';
import { ChevronDown, Database, FilePlus2, FolderPlus, Menu as MenuIcon, Plus, Search, Upload } from 'lucide-react';
import { Button, IconButton, Menu } from '@helix/ui';
import { useSession } from '../api/repo-context';
import { usePluginNewItems } from '../api/plugin-menu';
import { NewFolderDialog } from '../features/files/NewFolderDialog';
import { UploadDialog } from '../features/files/UploadDialog';
import { LazyConnectionSheet as ConnectionSheet } from '../features/datasources/LazyConnectionSheet';
import { NAV_RAIL_ID } from './NavRail';
import { useLayoutStore } from './layout-store';
import { t } from '../i18n';

export interface TopBarProps {
  onOpenDrawer: () => void;
  drawerOpen: boolean;
}

/** One top bar: menu (small screens), search entry point and the New button (with what plugins add to it). */
export function TopBar({ onOpenDrawer, drawerOpen }: TopBarProps) {
  const openPalette = useLayoutStore((s) => s.setPaletteOpen);
  const mac = typeof navigator !== 'undefined' && /Mac|iPhone|iPad/.test(navigator.platform);
  const navigate = useNavigate();
  const session = useSession();
  const action = useLayoutStore((s) => s.newAction);
  const setAction = useLayoutStore((s) => s.setNewAction);
  const done = () => setAction(null);
  // The action is shared state; leaving the shell (signing out, a test) mustn't leave a dialog to reopen.
  useEffect(() => () => useLayoutStore.getState().setNewAction(null), []);
  // What deployed plugins add (Analytics Studio, CDE…), from what they declare for PUC's File › New.
  const pluginItems = usePluginNewItems().data ?? [];
  // New items go into the folder being browsed; elsewhere, into the user's home folder.
  const location = useRouterState({ select: (s) => s.location });
  const browsing = location.pathname.endsWith('/files') ? (location.search as { path?: string }).path : undefined;
  const target = browsing ?? (session.data ? `/home/${session.data.userName}` : '/public');
  return (
    <header className="flex h-topbar shrink-0 items-center gap-3 px-4 md:px-8">
      <IconButton
        variant="ghost"
        aria-label={t('shell.openMenu')}
        aria-controls={`${NAV_RAIL_ID}-drawer`}
        aria-expanded={drawerOpen}
        onClick={onOpenDrawer}
        className="md:hidden"
      >
        <MenuIcon size={20} aria-hidden="true" />
      </IconButton>

      <div className="flex-1" />

      <button
        type="button"
        onClick={() => openPalette(true)}
        aria-keyshortcuts={mac ? 'Meta+K' : 'Control+K'}
        className="hidden h-[42px] w-[300px] max-w-full items-center gap-2 rounded-[12px] border border-border bg-surface px-3.5 text-left text-fg-muted sm:flex"
      >
        <Search size={16} strokeWidth={2} aria-hidden="true" />
        <span className="flex-1">{t('shell.search')}</span>
        <kbd className="font-mono text-[11px]">{mac ? '⌘K' : 'Ctrl K'}</kbd>
      </button>
      <Menu
        items={[
          { label: t('shell.newFolder'), icon: <FolderPlus size={15} aria-hidden="true" />, onSelect: () => setAction('folder') },
          { label: t('shell.uploadFiles'), icon: <Upload size={15} aria-hidden="true" />, onSelect: () => setAction('upload') },
          {
            label: t('shell.databaseConnection'),
            icon: <Database size={15} aria-hidden="true" />,
            onSelect: () => setAction('connection'),
          },
          ...pluginItems.map((item, i) => ({
            label: item.label,
            icon: <FilePlus2 size={15} aria-hidden="true" />,
            separatorBefore: i === 0,
            onSelect: () => void navigate({ to: '/content', search: { url: item.url, title: item.label } }),
          })),
        ]}
        trigger={(props) => (
          <Button variant="primary" icon={<Plus size={16} strokeWidth={2.4} aria-hidden="true" />} {...props}>
            {t('shell.new')}
            <ChevronDown size={14} aria-hidden="true" />
          </Button>
        )}
      />
      <ConnectionSheet target={action === 'connection' ? { kind: 'new' } : null} onClose={done} />
      <UploadDialog open={action === 'upload'} folder={target} onClose={done} />
      <NewFolderDialog
        open={action === 'folder'}
        parent={target}
        onClose={done}
        onCreated={(path) => void navigate({ to: '/files', search: { path } })}
      />
    </header>
  );
}
