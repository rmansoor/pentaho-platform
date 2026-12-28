/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { useEffect, useId, useState, type FormEvent } from 'react';
import { useMutation, useQueryClient } from '@tanstack/react-query';
import { Button, Dialog, toast } from '@helix/ui';
import { repoKeys, useRepoSource } from '../../api/repo-context';
import { folderNameProblem } from './folder-name';
import { displayFolder } from './columns';
import { t } from '../../i18n';

export interface NewFolderDialogProps {
  open: boolean;
  /** Folder the new one goes into. */
  parent: string;
  onClose: () => void;
  onCreated?: (path: string) => void;
}


export function NewFolderDialog({ open, parent, onClose, onCreated }: NewFolderDialogProps) {
  const source = useRepoSource();
  const queryClient = useQueryClient();
  const formId = useId();
  const inputId = useId();
  const [name, setName] = useState('');
  // Create with no name says why (CWBA-777): the button's tooltip isn't seen by keyboard or touch users.
  const [tried, setTried] = useState(false);
  useEffect(() => {
    if (open) {
      setName('');
      setTried(false);
    }
  }, [open]);

  const create = useMutation({
    mutationFn: (path: string) => source.createFolder(path),
    onSuccess: async (_, path) => {
      await queryClient.invalidateQueries({ queryKey: repoKeys.folder(parent) });
      toast(t('files.newFolder.created', { name: name.trim() }), onCreated ? { action: { label: t('files.open'), onClick: () => onCreated(path) } } : {});
      onClose();
    },
    onError: (e: Error) => toast(e.message, { tone: 'danger' }),
  });

  const problem = folderNameProblem(name);
  const submit = (e: FormEvent) => {
    e.preventDefault();
    setTried(true);
    if (problem || create.isPending) return;
    create.mutate(`${parent === '/' ? '' : parent}/${name.trim()}`);
  };

  return (
    <Dialog
      open={open}
      onClose={onClose}
      title={t('files.newFolder.title')}
      description={t('files.newFolder.in', { folder: displayFolder(parent) })}
      actions={
        <>
          <Button size="sm" onClick={onClose}>
            {t('common.cancel')}
          </Button>
          <Button size="sm" variant="primary" type="submit" form={formId} aria-disabled={!!problem || create.isPending} title={problem ?? undefined}>
            {t('files.newFolder.create')}
          </Button>
        </>
      }
    >
      <form id={formId} onSubmit={submit} className="flex flex-col gap-1.5">
        <label htmlFor={inputId} className="text-[13px] font-semibold text-fg-soft">
          {t('files.newFolder.name')}
        </label>
        <input
          id={inputId}
          value={name}
          onChange={(e) => setName(e.target.value)}
          autoComplete="off"
          aria-invalid={(name || tried) && problem ? true : undefined}
          aria-describedby={(name || tried) && problem ? `${inputId}-problem` : undefined}
          className="h-10 rounded-control border border-border-strong bg-surface px-3 text-fg"
        />
        {(name || tried) && problem && (
          <p id={`${inputId}-problem`} role="alert" className="m-0 text-[13px] text-danger-fg">
            {problem}
          </p>
        )}
      </form>
    </Dialog>
  );
}
