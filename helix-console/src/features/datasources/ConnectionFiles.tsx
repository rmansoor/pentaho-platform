/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { useId, useRef, useState } from 'react';
import { Trash2, Upload } from 'lucide-react';
import { useQuery, useQueryClient } from '@tanstack/react-query';
import { Button, ConfirmDialog, IconButton, toast } from '@helix/ui';
import { FilesRefused, httpConnectionFilesApi, type ConnectionFilesApi } from '../../api/connection-files';
import { t } from '../../i18n';
import { QueryError } from '../files/QueryError';

const ACCEPT = '.csv,.parquet,.json,.jsonl,.ndjson';

/** A size in B, KB, MB or GB. */
export function formatBytes(n: number): string {
  if (n < 1024) return `${n} B`;
  const units = ['KB', 'MB', 'GB'];
  let v = n / 1024;
  let i = 0;
  while (v >= 1024 && i < units.length - 1) {
    v /= 1024;
    i++;
  }
  return `${v >= 10 ? Math.round(v) : v.toFixed(1)} ${units[i]}`;
}

const why = (e: unknown) => (e instanceof Error ? e.message : String(e));

/**
 * The data files in a saved connection's files folder (CWBA-1370): list, upload (asking before replacing a file of the
 * same name) and delete. Shown for connectors with the `files` capability; `hasFolder` is false while the saved
 * connection names no files folder.
 */
export default function ConnectionFiles({
  connection,
  hasFolder,
  api = httpConnectionFilesApi,
}: {
  connection: string;
  hasFolder: boolean;
  api?: ConnectionFilesApi;
}) {
  const key = ['datasources', 'connection-files', connection];
  const queryClient = useQueryClient();
  const files = useQuery({ queryKey: key, queryFn: ({ signal }) => api.list(connection, signal), enabled: hasFolder, retry: false });
  const input = useRef<HTMLInputElement>(null);
  const [busy, setBusy] = useState(false);
  // files that are already there, waiting for "Replace?" one at a time
  const [toReplace, setToReplace] = useState<File[]>([]);
  const [toDelete, setToDelete] = useState<string | null>(null);
  const titleId = useId();
  const refresh = () => void queryClient.invalidateQueries({ queryKey: key });
  const max = files.data?.maxUploadBytes;

  async function upload(picked: File[]) {
    if (input.current) input.current.value = '';
    if (picked.length === 0) return;
    setBusy(true);
    const existing: File[] = [];
    try {
      for (const file of picked) {
        if (max != null && file.size > max) {
          toast(t('datasources.files.refused', { file: file.name, why: t('datasources.files.tooLarge', { size: formatBytes(max) }) }), { tone: 'danger' });
          continue;
        }
        try {
          await api.upload(connection, file, false);
          toast(t('datasources.files.uploaded', { file: file.name }));
        } catch (e) {
          if (e instanceof FilesRefused && e.code === 'EXISTS') existing.push(file);
          else toast(t('datasources.files.refused', { file: file.name, why: why(e) }), { tone: 'danger' });
        }
      }
    } finally {
      setBusy(false);
      setToReplace(existing);
      refresh();
    }
  }

  async function replace(file: File) {
    setBusy(true);
    try {
      await api.upload(connection, file, true);
      toast(t('datasources.files.replaced', { file: file.name }));
    } catch (e) {
      toast(t('datasources.files.refused', { file: file.name, why: why(e) }), { tone: 'danger' });
    } finally {
      setBusy(false);
      setToReplace((q) => q.slice(1));
      refresh();
    }
  }

  async function remove(path: string) {
    setBusy(true);
    try {
      await api.remove(connection, path);
      toast(t('datasources.files.deleted', { file: path }));
    } catch (e) {
      toast(t('datasources.files.deleteFailed', { file: path, why: why(e) }), { tone: 'danger' });
    } finally {
      setBusy(false);
      setToDelete(null);
      refresh();
    }
  }

  const noFolder = !hasFolder || (files.error instanceof FilesRefused && files.error.status === 409);
  const next = toReplace[0];

  return (
    <section aria-labelledby={titleId} className="flex flex-col gap-3 border-t border-border pt-4">
      <h3 id={titleId} className="m-0 text-[14px] font-semibold">
        {t('datasources.files.title')}
      </h3>
      {noFolder ? (
        <p className="m-0 text-[13px] text-fg-muted">{t('datasources.files.needsFolder')}</p>
      ) : files.isError ? (
        <QueryError error={files.error} onRetry={() => void files.refetch()} />
      ) : (
        <>
          <p className="m-0 text-[13px] text-fg-soft">{t('datasources.files.help')}</p>
          {files.data && files.data.files.length === 0 && <p className="m-0 text-[13px] text-fg-muted">{t('datasources.files.empty')}</p>}
          {files.data && files.data.files.length > 0 && (
            <ul className="m-0 flex list-none flex-col gap-1 p-0" aria-label={t('datasources.files.title')}>
              {files.data.files.map((f) => (
                <li key={f.path} className="flex items-center gap-2 text-[13px]">
                  <span className="min-w-0 flex-1 truncate font-mono" title={f.path}>
                    {f.path}
                  </span>
                  <span className="shrink-0 text-fg-muted">{formatBytes(f.size)}</span>
                  <IconButton
                    size="sm"
                    variant="ghost"
                    aria-label={t('datasources.files.delete', { file: f.path })}
                    title={t('datasources.files.delete', { file: f.path })}
                    aria-disabled={busy}
                    onClick={() => !busy && setToDelete(f.path)}
                  >
                    <Trash2 size={15} aria-hidden="true" />
                  </IconButton>
                </li>
              ))}
            </ul>
          )}
          {files.data?.truncated && <p className="m-0 text-[12.5px] text-fg-muted">{t('datasources.files.truncated', { count: files.data.files.length })}</p>}
          <div className="flex flex-wrap items-center gap-3">
            <input
              ref={input}
              type="file"
              multiple
              accept={ACCEPT}
              className="sr-only"
              tabIndex={-1}
              aria-label={t('datasources.files.upload')}
              onChange={(e) => void upload(Array.from(e.target.files ?? []))}
            />
            <Button size="sm" variant="secondary" aria-disabled={busy} onClick={() => !busy && input.current?.click()}>
              <Upload size={15} aria-hidden="true" />
              {t('datasources.files.upload')}
            </Button>
            {max != null && <span className="text-[12.5px] text-fg-muted">{t('datasources.files.accepts', { size: formatBytes(max) })}</span>}
          </div>
        </>
      )}
      <ConfirmDialog
        open={next !== undefined}
        title={next ? t('datasources.files.replaceTitle', { file: next.name }) : ''}
        description={t('datasources.files.replaceBody')}
        confirmLabel={t('datasources.files.replace')}
        cancelLabel={t('common.cancel')}
        busy={busy}
        onConfirm={() => next && void replace(next)}
        onClose={() => setToReplace((q) => q.slice(1))}
      />
      <ConfirmDialog
        open={toDelete !== null}
        title={toDelete ? t('datasources.files.deleteTitle', { file: toDelete }) : ''}
        description={t('datasources.files.deleteBody')}
        confirmLabel={t('datasources.files.deleteConfirm')}
        cancelLabel={t('common.cancel')}
        tone="danger"
        busy={busy}
        onConfirm={() => toDelete && void remove(toDelete)}
        onClose={() => setToDelete(null)}
      />
    </section>
  );
}
