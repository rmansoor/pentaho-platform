/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { useEffect, useId, useState } from 'react';
import { Button, Dialog } from '@helix/ui';
import { kindOf, type RepoItem } from '../../api/repo';
import { FolderTree, type FolderTreeProps } from './FolderTree';
import { displayFolder } from './columns';
import { normalizePath } from './paths';
import { useFileAccess } from './file-actions';
import { t } from '../../i18n';

/** A folder as an item, to ask what the user may do with it. */
export const folderItem = (path: string): RepoItem => ({
  id: path,
  path,
  name: path.slice(path.lastIndexOf('/') + 1),
  title: path.slice(path.lastIndexOf('/') + 1),
  folder: true,
  hidden: false,
  kind: kindOf(path, true),
  created: null,
  modified: null,
});

/**
 * Choose a folder to save into (CWBA-374): the repository tree, as Save as and Run in background have
 * it, plus "Go to folder" to type a path. Only a folder the user may write to can be chosen; any other
 * says why. The server checks again when it saves. `more` adds folders of other places to the tree
 * (CWBA-519: VFS connections), whose paths don't start with "/"; they are listed only if they may be chosen.
 */
export function FolderPickerDialog({
  open,
  title,
  initial,
  onClose,
  onChoose,
  more,
}: {
  open: boolean;
  title: string;
  initial: string;
  onClose: () => void;
  onChoose: (folder: string) => void;
  more?: { roots: FolderTreeProps['moreRoots']; describe: (path: string) => string };
}) {
  const [folder, setFolder] = useState(initial);
  const elsewhere = !folder.startsWith('/');
  const [typed, setTyped] = useState('');
  const goId = useId();
  useEffect(() => {
    if (open) {
      setFolder(initial);
      setTyped(initial.startsWith('/') ? initial : '');
    }
  }, [open, initial]);
  const pick = (path: string) => {
    setFolder(path);
    setTyped(path.startsWith('/') ? path : '');
  };

  const access = useFileAccess(open && !elsewhere ? folderItem(folder) : undefined, open && !elsewhere);
  const writable = access.data?.write === true;
  const why = elsewhere
    ? null
    : access.isPending
      ? t('files.picker.checking')
      : access.isError
        ? t('files.picker.missing', { folder: displayFolder(folder) })
        : !writable
          ? t('files.picker.readOnly', { folder: displayFolder(folder) })
          : null;

  return (
    <Dialog
      open={open}
      onClose={onClose}
      title={title}
      actions={
        <>
          <Button size="sm" onClick={onClose}>
            {t('common.cancel')}
          </Button>
          <Button size="sm" variant="primary" aria-disabled={!!why} title={why ?? undefined} onClick={() => !why && onChoose(folder)}>
            {t('files.picker.choose')}
          </Button>
        </>
      }
    >
      <div className="flex flex-col gap-3">
        <form
          className="flex flex-col gap-1.5"
          onSubmit={(e) => {
            e.preventDefault();
            const path = normalizePath(typed.trim());
            if (path.startsWith('/')) pick(path);
          }}
        >
          <label htmlFor={goId} className="text-[13px] font-semibold text-fg-soft">
            {t('files.picker.goTo')}
          </label>
          <input
            id={goId}
            value={typed}
            onChange={(e) => setTyped(e.target.value)}
            placeholder="/public/Team Reports"
            className="h-10 rounded-control border border-border-strong bg-surface px-3 font-mono text-[13px] text-fg"
          />
        </form>
        <div className="max-h-[300px] overflow-y-auto rounded-control border border-border-strong p-1.5">
          <FolderTree currentPath={folder} onSelect={pick} moreRoots={more?.roots} />
        </div>
        <p className="m-0 text-[13px]">
          <span className="font-semibold text-fg-soft">{t('files.picker.selected')}:</span> {elsewhere && more ? more.describe(folder) : displayFolder(folder)}
        </p>
        {why && !access.isPending && (
          <p role="alert" className="m-0 text-[13px] text-danger-fg">
            {why}
          </p>
        )}
      </div>
    </Dialog>
  );
}
