/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { useEffect, useState } from 'react';
import { Button, Dialog } from '@helix/ui';
import type { RepoItem } from '../../api/repo';
import { FolderTree } from './FolderTree';
import { displayFolder } from './columns';
import { parentOf } from './paths';
import { t } from '../../i18n';

/** Move…: a folder from the repository tree; not the one they're in, nor inside a folder being moved. */
export function MoveDialog({
  items,
  busy,
  onClose,
  onMove,
}: {
  /** What to move; null when closed. */
  items: RepoItem[] | null;
  busy: boolean;
  onClose: () => void;
  onMove: (folder: string) => void;
}) {
  const from = items?.[0] ? (parentOf(items[0].path) ?? '/') : '/';
  const [folder, setFolder] = useState(from);
  useEffect(() => {
    if (items) setFolder(from);
  }, [items, from]);

  const problem = !items
    ? null
    : items.every((i) => (parentOf(i.path) ?? '/') === folder)
      ? t('files.move.sameFolder')
      : items.some((i) => i.folder && (folder === i.path || folder.startsWith(`${i.path}/`)))
        ? t('files.move.intoItself')
        : null;
  const submit = () => !problem && !busy && onMove(folder);

  return (
    <Dialog
      open={items !== null}
      onClose={() => !busy && onClose()}
      dismissible={!busy}
      title={items ? t('files.move.title', { count: items.length, name: items[0]?.title ?? '' }) : ''}
      actions={
        <>
          <Button size="sm" onClick={onClose} aria-disabled={busy}>
            {t('common.cancel')}
          </Button>
          <Button size="sm" variant="primary" aria-disabled={!!problem || busy} title={problem ?? undefined} onClick={submit}>
            {t('files.move.submit')}
          </Button>
        </>
      }
    >
      <div className="flex flex-col gap-1.5">
        <span className="text-[13px] font-semibold text-fg-soft">
          {t('files.move.to')}: <span className="font-normal text-fg">{displayFolder(folder)}</span>
        </span>
        <div className="max-h-[320px] overflow-y-auto rounded-control border border-border-strong p-1.5">
          <FolderTree currentPath={folder} onSelect={setFolder} />
        </div>
        {problem && <p className="m-0 text-[13px] text-fg-muted">{problem}</p>}
      </div>
    </Dialog>
  );
}
