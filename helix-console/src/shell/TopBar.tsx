/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { useEffect } from 'react';
import { useNavigate } from '@tanstack/react-router';
import { ChevronDown, Menu as MenuIcon, Plus, Search } from 'lucide-react';
import { Button, cn, IconButton, Menu } from '@helix/ui';
import { LazyNewFolderDialog as NewFolderDialog } from '../features/files/LazyNewFolderDialog';
import { lazyDialog } from './lazy-sheet';

const UploadDialog = lazyDialog(() => Promise.all([import('../features/files/UploadDialog'), loadTexts('files')]).then(([m]) => m.UploadDialog));
import { LazyConnectionSheet as ConnectionSheet } from '../features/datasources/LazyConnectionSheet';
import { NAV_RAIL_ID, RailBrand } from './NavRail';
import { TopNav } from './TopNav';
import { UserMenu } from './UserMenu';
import { useLayoutStore } from './layout-store';
import { useNewActions, useNewTarget } from './new-actions';
import { loadTexts, t } from '../i18n';

export interface TopBarProps {
  onOpenDrawer: () => void;
  drawerOpen: boolean;
  /** `top` (CWBA-1499): the brand's choice of the areas in this bar, with the account menu at its end. */
  position?: 'side' | 'top';
}

/**
 * One top bar: menu (small screens), search entry point and the New button (with what plugins add to it). For a brand
 * that puts the navigation at the top it also holds the brand, the areas and the account menu, in the rail's colours.
 */
export function TopBar({ onOpenDrawer, drawerOpen, position = 'side' }: TopBarProps) {
  const top = position === 'top';
  const openPalette = useLayoutStore((s) => s.setPaletteOpen);
  const mac = typeof navigator !== 'undefined' && /Mac|iPhone|iPad/.test(navigator.platform);
  const navigate = useNavigate();
  const action = useLayoutStore((s) => s.newAction);
  const setAction = useLayoutStore((s) => s.setNewAction);
  const done = () => setAction(null);
  // The action is shared state; leaving the shell (signing out, a test) mustn't leave a dialog to reopen.
  useEffect(() => () => useLayoutStore.getState().setNewAction(null), []);
  // New items go into the folder being browsed; elsewhere, into the user's home folder. Only what the user may do.
  const target = useNewTarget();
  const actions = useNewActions(target);
  return (
    <header className={cn('flex h-topbar shrink-0 items-center gap-3 px-4 md:px-8', top && 'bg-rail text-rail-fg')}>
      <IconButton
        variant="ghost"
        aria-label={t('shell.openMenu')}
        aria-controls={`${NAV_RAIL_ID}-drawer`}
        aria-expanded={drawerOpen}
        onClick={onOpenDrawer}
        className={cn('md:hidden', top && 'text-rail-fg-strong hover:bg-rail-hover')}
      >
        <MenuIcon size={20} aria-hidden="true" />
      </IconButton>
      {top && (
        <>
          <div className="flex items-center gap-2 text-rail-fg-strong md:hidden">
            <RailBrand collapsed />
          </div>
          <TopNav />
        </>
      )}

      <div className="flex-1" />

      <button
        type="button"
        onClick={() => openPalette(true)}
        aria-keyshortcuts={mac ? 'Meta+K' : 'Control+K'}
        className={
          top
            ? 'hidden h-[42px] w-[300px] min-w-0 max-w-full items-center gap-2 rounded-[12px] border border-rail-divider bg-rail-hover px-3.5 text-left text-rail-fg sm:flex lg:w-[240px]'
            : 'hidden h-[42px] w-[300px] max-w-full items-center gap-2 rounded-[12px] border border-border bg-surface px-3.5 text-left text-fg-muted sm:flex'
        }
      >
        <Search size={16} strokeWidth={2} aria-hidden="true" />
        <span className="flex-1">{t('shell.search')}</span>
        <kbd className="font-mono text-[12px]">{mac ? '⌘K' : 'Ctrl K'}</kbd>
      </button>
      {actions.length > 0 && (
        <Menu
          items={actions.map((a, i) => ({
            label: a.label,
            icon: <a.Icon size={15} aria-hidden="true" />,
            // a line between the groups: make something, prepare data, files (CWBA-785, H2)
            separatorBefore: i > 0 && actions[i - 1]!.group !== a.group,
            onSelect: a.run,
          }))}
          trigger={(props) => (
            <Button variant="primary" icon={<Plus size={16} strokeWidth={2.4} aria-hidden="true" />} {...props}>
              {t('shell.new')}
              <ChevronDown size={14} aria-hidden="true" />
            </Button>
          )}
        />
      )}
      {top && (
        <div className="w-11 shrink-0">
          <UserMenu collapsed align="end" />
        </div>
      )}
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
