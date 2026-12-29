/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { useEffect, useState } from 'react';
import { useQuery } from '@tanstack/react-query';
import { FileText } from 'lucide-react';
import { Button, cn, Dialog } from '@helix/ui';
import { repoKeys, useRepoSource, useSession } from '../../api/repo-context';
import { extensionOfPath, type RepoItem } from '../../api/repo';
import { FolderTree } from './FolderTree';
import { displayFolder } from './columns';
import { t } from '../../i18n';

/** What a plugin asks for with openFileDialog / openFileDialogWithPath. */
export interface FileChooserRequest {
  title?: string;
  okText?: string;
  /** Extensions without dots ("prpt", "xaction"); empty for any file. */
  types: string[];
  /** Where to start: a folder, or a file whose folder is used. */
  path?: string;
}

/**
 * The console's file chooser (CWBA-28, TAB-04), for plugin pages that call openFileDialog: a folder tree and the
 * folder's files of the types asked for. Choose with OK or a double-click.
 */
export function FileChooserDialog({ request, onDone }: { request: FileChooserRequest | null; onDone: (file: RepoItem | null) => void }) {
  const session = useSession();
  const source = useRepoSource();
  const home = session.data ? `/home/${session.data.userName}` : '/public';
  const start = (p?: string) => {
    const path = p?.trim();
    if (!path) return home;
    return extensionOfPath(path) ? path.slice(0, path.lastIndexOf('/')) || '/' : path;
  };
  const [folder, setFolder] = useState(() => start(request?.path));
  const [chosen, setChosen] = useState<RepoItem | null>(null);
  useEffect(() => {
    if (!request) return;
    setFolder(start(request.path));
    setChosen(null);
    // eslint-disable-next-line react-hooks/exhaustive-deps -- once per request
  }, [request]);

  const listing = useQuery({
    queryKey: [...repoKeys.folder(folder), 'chooser'],
    queryFn: ({ signal }) => source.listFolder(folder, signal),
    enabled: !!request,
  });
  if (!request) return null;
  const types = request.types.map((x) => x.replace(/^\.+/, '').toLowerCase()).filter(Boolean);
  const files = (listing.data?.children ?? []).filter((c) => !c.folder && (!types.length || types.includes(extensionOfPath(c.path))));

  return (
    <Dialog
      open
      onClose={() => onDone(null)}
      title={request.title?.trim() || t('files.chooser.title')}
      description={types.length ? t('files.chooser.types', { types: types.map((x) => `.${x}`).join(', ') }) : undefined}
      actions={
        <>
          <Button size="sm" onClick={() => onDone(null)}>
            {t('common.cancel')}
          </Button>
          <Button size="sm" variant="primary" aria-disabled={!chosen} onClick={() => chosen && onDone(chosen)}>
            {request.okText?.trim() || t('files.chooser.open')}
          </Button>
        </>
      }
    >
      <div className="grid min-h-[320px] grid-cols-1 gap-3 sm:grid-cols-[minmax(0,220px)_minmax(0,1fr)]">
        <div className="max-h-[360px] overflow-y-auto rounded-control border border-border-strong p-1.5">
          <FolderTree
            currentPath={folder}
            onSelect={(p) => {
              setFolder(p);
              setChosen(null);
            }}
          />
        </div>
        <div className="flex min-w-0 flex-col gap-1.5">
          <span className="truncate text-[13px] font-semibold text-fg-soft">{displayFolder(folder)}</span>
          <ul role="listbox" aria-label={t('files.chooser.files')} className="m-0 max-h-[330px] list-none overflow-y-auto rounded-control border border-border-strong p-1">
            {listing.isPending ? (
              <li className="px-2 py-3 text-fg-muted">{t('common.loading')}</li>
            ) : files.length === 0 ? (
              <li className="px-2 py-3 text-fg-muted">{t('files.chooser.none')}</li>
            ) : (
              files.map((f) => (
                <li
                  key={f.id}
                  role="option"
                  aria-selected={chosen?.id === f.id}
                  tabIndex={0}
                  onClick={() => setChosen(f)}
                  onDoubleClick={() => onDone(f)}
                  onKeyDown={(e) => {
                    if (e.key === 'Enter') onDone(f);
                    else if (e.key === ' ') {
                      e.preventDefault();
                      setChosen(f);
                    }
                  }}
                  className={cn('flex h-9 cursor-default items-center gap-2 rounded-[8px] px-2 outline-none focus-visible:outline-2 focus-visible:outline-focus', chosen?.id === f.id ? 'bg-accent-soft font-semibold' : 'hover:bg-bg')}
                >
                  <FileText size={15} aria-hidden="true" className="shrink-0 text-fg-muted" />
                  <span className="truncate">{f.title || f.name}</span>
                </li>
              ))
            )}
          </ul>
        </div>
      </div>
    </Dialog>
  );
}
