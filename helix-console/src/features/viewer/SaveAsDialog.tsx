/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { useEffect, useId, useState } from 'react';
import { Button, Dialog } from '@helix/ui';
import { useSession } from '../../api/repo-context';
import { FolderTree } from '../files/FolderTree';
import { displayFolder } from '../files/columns';
import { INVALID_NAME } from './content-actions';
import { t } from '../../i18n';

export interface SaveAsTarget {
  folder: string;
  /** Without an extension: the page adds its own. */
  name: string;
}

/** Save as: a name and a folder from the repository tree; the caller asks before overwriting. */
export function SaveAsDialog({
  open,
  initial,
  busy,
  onClose,
  onSave,
}: {
  open: boolean;
  initial: SaveAsTarget | null;
  busy: boolean;
  onClose: () => void;
  onSave: (target: SaveAsTarget) => void;
}) {
  const session = useSession();
  const nameId = useId();
  const home = session.data ? `/home/${session.data.userName}` : '/public';
  const [folder, setFolder] = useState(initial?.folder ?? home);
  const [name, setName] = useState(initial?.name ?? '');
  useEffect(() => {
    if (!open) return;
    setFolder(initial?.folder ?? home);
    setName(initial?.name ?? '');
  }, [open, initial, home]);

  const trimmed = name.trim();
  const problem = !trimmed ? t('files.viewer.saveAs.nameMissing') : INVALID_NAME.test(trimmed) || /[/\\]/.test(trimmed) ? t('files.viewer.saveAs.nameInvalid') : null;
  const submit = () => !problem && !busy && onSave({ folder, name: trimmed });

  return (
    <Dialog
      open={open}
      onClose={() => !busy && onClose()}
      dismissible={!busy}
      title={t('files.viewer.saveAs.title')}
      actions={
        <>
          <Button size="sm" onClick={onClose} aria-disabled={busy}>
            {t('common.cancel')}
          </Button>
          <Button size="sm" variant="primary" aria-disabled={!!problem || busy} onClick={submit}>
            {busy ? t('files.viewer.saving') : t('files.viewer.save')}
          </Button>
        </>
      }
    >
      <form
        className="flex flex-col gap-4"
        onSubmit={(e) => {
          e.preventDefault();
          submit();
        }}
      >
        <label htmlFor={nameId} className="flex flex-col gap-1.5">
          <span className="text-[13px] font-semibold text-fg-soft">{t('files.viewer.saveAs.name')}</span>
          <input
            id={nameId}
            value={name}
            onChange={(e) => setName(e.target.value)}
            aria-invalid={!!problem && name !== ''}
            className="h-10 rounded-control border border-border-strong bg-surface px-3 text-fg"
          />
        </label>
        {problem && name !== '' && <p className="m-0 text-[13px] text-danger">{problem}</p>}
        <div className="flex flex-col gap-1.5">
          <span className="text-[13px] font-semibold text-fg-soft">
            {t('files.viewer.saveAs.folder')}: <span className="font-normal text-fg">{displayFolder(folder)}</span>
          </span>
          <div className="max-h-[300px] overflow-y-auto rounded-control border border-border-strong p-1.5">
            <FolderTree currentPath={folder} onSelect={setFolder} />
          </div>
        </div>
      </form>
    </Dialog>
  );
}
