/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import type { ReactNode } from 'react';
import { Info, SlidersHorizontal } from 'lucide-react';
import { Button, Card, Menu } from '@helix/ui';
import { useViewSettings } from '../../api/view-settings';
import { toMenuItem, useViewCommands } from '../../shell/commands';
import { FolderTree } from './FolderTree';
import { useDetailsPanel } from './details-panel';
import { useDragged } from './drag';
import { useFileActions } from './use-file-actions';
import { t } from '../../i18n';

export interface FilesLayoutProps {
  /** Breadcrumb or other line above the title. */
  eyebrow: ReactNode;
  title: string;
  /** Folder path, or TRASH_NODE when the trash is open. */
  treePath: string;
  onOpenFolder: (path: string) => void;
  onOpenTrash: () => void;
  toolbar: ReactNode;
  children: ReactNode;
  busy?: boolean;
  /** FIL-10: the details panel, beside the table, when it is open. */
  details?: ReactNode;
}

/** Shared frame for Files and Trash: header, folder tree card, and the table card. */
export function FilesLayout({ eyebrow, title, treePath, onOpenFolder, onOpenTrash, toolbar, children, busy, details }: FilesLayoutProps) {
  const { settings } = useViewSettings();
  // FIL-03: rows dropped on a tree folder move there (Ctrl/Alt: copy), with the paste's clash dialog.
  const actions = useFileActions();
  return (
    <div className="flex flex-col gap-5 pt-1">
      <header className="flex min-w-0 items-end gap-3">
        <div className="min-w-0 flex-1">
          {eyebrow}
          <h1 className="m-0 mt-0.5 truncate text-[28px] font-extrabold tracking-[-0.02em]">{title}</h1>
        </div>
        <ViewMenu />
      </header>

      <div className="flex flex-wrap items-start gap-5">
        {settings.showFolderTree && (
          <Card className="max-w-full flex-[1_1_220px] p-3 md:max-w-[260px]">
            <FolderTree
              currentPath={treePath}
              onSelect={onOpenFolder}
              onOpenTrash={onOpenTrash}
              onDropItems={(dest, copy) => void actions.drop(dest, useDragged.getState().items, copy)}
            />
            {actions.dialogs}
          </Card>
        )}

        <Card className="min-w-0 flex-[999_1_460px] overflow-hidden">
          <div className="flex flex-wrap items-center gap-2 border-b border-divider px-[18px] py-3.5">{toolbar}</div>
          <div className="overflow-x-auto" aria-busy={busy}>
            {children}
          </div>
        </Card>
        {details && <Card className="max-w-full flex-[1_1_240px] md:max-w-[300px]">{details}</Card>}
      </div>
    </div>
  );
}

/**
 * View: the per-user choices the GWT console kept under View (hidden files, descriptions as
 * tooltips, the folder tree). Saved on the server, so they follow the user between browsers.
 * Each label says what choosing it does.
 */
function ViewMenu() {
  const view = useViewCommands();
  const details = useDetailsPanel();
  return (
    <Menu
      items={[
        ...view.map(toMenuItem),
        { label: t('files.details.panel'), type: 'checkbox', checked: details.open, icon: <Info size={15} aria-hidden="true" />, onSelect: details.toggle },
      ]}
      trigger={(props) => (
        <Button size="sm" icon={<SlidersHorizontal size={15} aria-hidden="true" />} {...props}>
          {t('files.view.title')}
        </Button>
      )}
    />
  );
}

/** "3 selected" / "12 items" in the toolbar. */
export function SelectionCount({ selected, total, more, shown }: { selected: number; total?: number; more?: boolean; shown?: number }) {
  return (
    <span className="font-bold" aria-live="polite">
      {selected > 0
        ? t('files.selected', { count: selected })
        : total === undefined
          ? ''
          : shown !== undefined && !more
            ? t('files.filter.count', { shown, total })
            : more
            ? t('files.itemCountMore', { count: total })
            : t('files.itemCount', { count: total })}
    </span>
  );
}
