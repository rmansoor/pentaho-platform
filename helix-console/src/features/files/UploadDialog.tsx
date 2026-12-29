/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { useEffect, useId, useRef, useState } from 'react';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useNavigate } from '@tanstack/react-router';
import { FileUp, Table2, X } from 'lucide-react';
import { Button, Checkbox, cn, Dialog, toast } from '@helix/ui';
import { repoKeys, useRepoSource, useSession } from '../../api/repo-context';
import { canStore, isDataFile } from './upload-types';
import { handOffDatasetFile } from '../datasets/pending-file';
import { displayFolder } from './columns';
import { formatSize } from './format';
import { IMPORT_CHARSETS, IMPORT_LOG_LEVELS, type ImportLogLevel } from '../../api/repo';
import { useEngines } from '../../api/engines';
import { t } from '../../i18n';

export interface UploadDialogProps {
  open: boolean;
  folder: string;
  /** Files dropped onto the page, to start with. */
  initialFiles?: File[];
  onClose: () => void;
}

/** Upload files (or a zip of a folder) into a repository folder. */
export function UploadDialog({ open, folder, initialFiles, onClose }: UploadDialogProps) {
  const source = useRepoSource();
  const queryClient = useQueryClient();
  const inputRef = useRef<HTMLInputElement>(null);
  const inputId = useId();
  const [files, setFiles] = useState<File[]>([]);
  const [overwrite, setOverwrite] = useState(false);
  const [archivePermissions, setArchivePermissions] = useState(false);
  const [archiveOwner, setArchiveOwner] = useState(false);
  const [charset, setCharset] = useState<string>('UTF-8');
  const [logLevel, setLogLevel] = useState<ImportLogLevel>('ERROR');
  const [dragging, setDragging] = useState(false);
  const [log, setLog] = useState<string | null>(null);
  /** Share of the files sent, 0..1; null when not uploading. At 1 the server is importing. */
  const [progress, setProgress] = useState<number | null>(null);
  const [showLog, setShowLog] = useState(false);
  const hasZip = files.some((f) => /\.zip$/i.test(f.name));
  // CWBA-1019: what the server stores, so a file it would refuse is named before it is sent
  const extensions = useQuery({
    queryKey: ['import-extensions'],
    queryFn: ({ signal }) => source.getImportExtensions(signal),
    enabled: open,
    staleTime: Infinity,
  }).data;
  const refused = files.filter((f) => !canStore(f.name, extensions));
  const mayMakeDatasets = useSession().data?.permissions?.hasDataAccess === true;
  // CWBA-1032: storing a file needs no engine; opening it here does
  const engines = useEngines();
  const navigate = useNavigate();
  const makeDataset = (file: File) => {
    handOffDatasetFile(file);
    onClose();
    void navigate({ to: '/datasets/new' });
  };
  const blocked = !files.length || refused.length > 0;

  useEffect(() => {
    if (open) {
      setFiles(initialFiles ?? []);
      setOverwrite(false);
      setArchivePermissions(false);
      setArchiveOwner(false);
      setCharset('UTF-8');
      setLogLevel('ERROR');
      setLog(null);
      setShowLog(false);
    }
  }, [open, initialFiles]);

  const add = (list: FileList | File[] | null) => {
    if (!list) return;
    const incoming = Array.from(list);
    setFiles((current) => [...current.filter((f) => !incoming.some((n) => n.name === f.name)), ...incoming]);
  };

  const upload = useMutation({
    mutationFn: () => {
      setLog(null);
      setShowLog(false);
      setProgress(0);
      return source
        .upload(folder, files, {
          overwrite,
          archivePermissions: hasZip && archivePermissions,
          archiveOwner: hasZip && archiveOwner,
          charset,
          logLevel,
          onProgress: setProgress,
        })
        .finally(() => setProgress(null));
    },
    onSuccess: async (result) => {
      if (!result.ok) {
        toast(result.problem ?? t('files.upload.failed'), { tone: 'danger' });
        setLog(result.log ?? null);
        return;
      }
      await queryClient.invalidateQueries({ queryKey: repoKeys.folder(folder) });
      toast(t('files.upload.done', { count: files.length, name: files[0]!.name }));
      onClose();
    },
    onError: (e: Error) => toast(t('files.upload.failedWith', { message: e.message }), { tone: 'danger' }),
  });

  return (
    <Dialog
      open={open}
      onClose={() => !upload.isPending && onClose()}
      title={t('files.upload.title')}
      description={t('files.upload.to', { folder: displayFolder(folder) })}
      actions={
        <>
          <Button size="sm" onClick={onClose} aria-disabled={upload.isPending}>
            {t('common.cancel')}
          </Button>
          <Button
            size="sm"
            variant="primary"
            aria-disabled={blocked || upload.isPending}
            title={!files.length ? t('files.upload.choose') : refused.length ? t('files.upload.removeRefused') : undefined}
            onClick={() => !blocked && !upload.isPending && upload.mutate()}
          >
            {upload.isPending ? t('files.upload.uploading') : t('files.upload.submit', { count: files.length })}
          </Button>
        </>
      }
    >
      <div className="flex flex-col gap-3">
        <label
          htmlFor={inputId}
          onDragOver={(e) => {
            e.preventDefault();
            setDragging(true);
          }}
          onDragLeave={() => setDragging(false)}
          onDrop={(e) => {
            e.preventDefault();
            setDragging(false);
            add(e.dataTransfer.files);
          }}
          className={cn(
            'flex cursor-pointer flex-col items-center gap-1.5 rounded-card border-2 border-dashed px-4 py-6 text-center',
            dragging ? 'border-accent bg-accent-soft' : 'border-border-strong hover:bg-bg',
          )}
        >
          <FileUp size={22} className="text-accent" aria-hidden="true" />
          <span className="font-semibold">{t('files.upload.drop')}</span>
          <span className="text-[12.5px] text-fg-muted">{t('files.upload.zip')}</span>
          <input id={inputId} ref={inputRef} type="file" multiple className="sr-only" onChange={(e) => add(e.target.files)} />
        </label>

        {files.length > 0 && (
          <ul aria-label={t('files.upload.list')} className="m-0 flex max-h-48 list-none flex-col overflow-y-auto p-0">
            {files.map((file) => (
              <li key={file.name} className="flex flex-wrap items-center gap-x-2 gap-y-1 border-t border-divider py-1.5 first:border-t-0">
                <span className="min-w-0 flex-1 truncate">{file.name}</span>
                {!canStore(file.name, extensions) && <span className="basis-full order-last text-[12.5px] text-danger-fg">{t('files.upload.cantStore')}</span>}
                {canStore(file.name, extensions) && engines.missingRuntime(file.name) && (
                  <span className="basis-full order-last text-[12.5px] text-fg-muted">
                    {t('common.engines.tag', { engine: t(`common.engines.names.${engines.missingRuntime(file.name)!.engine}`) })}
                  </span>
                )}
                {isDataFile(file.name) && mayMakeDatasets && (
                  <Button size="sm" variant="ghost" icon={<Table2 size={14} aria-hidden="true" />} onClick={() => makeDataset(file)}>
                    {t('files.upload.makeDataset')}
                  </Button>
                )}
                <span className="text-[12.5px] text-fg-muted tabular-nums">{formatSize(file.size)}</span>
                <button
                  type="button"
                  aria-label={t('files.upload.removeFile', { name: file.name })}
                  onClick={() => setFiles((list) => list.filter((f) => f !== file))}
                  className="grid size-7 place-items-center rounded-[6px] text-fg-muted hover:bg-bg hover:text-fg"
                >
                  <X size={14} aria-hidden="true" />
                </button>
              </li>
            ))}
          </ul>
        )}

        {extensions && extensions.length > 0 && (
          <details className="text-[13px]">
            <summary className="cursor-pointer text-fg-soft">{t('files.upload.typesSummary')}</summary>
            <p className="m-0 mt-1 text-fg-muted">{extensions.map((e) => `.${e}`).join(', ')}</p>
            <p className="m-0 mt-1 text-fg-muted">{t('files.upload.typesHint')}</p>
          </details>
        )}

        <Checkbox label={t('files.upload.replace')} checked={overwrite} onChange={setOverwrite} />

        {hasZip && (
          <fieldset className="m-0 flex flex-col gap-2 rounded-card border border-divider px-3 pb-3 pt-1">
            <legend className="px-1 text-[13px] font-semibold text-fg-soft">{t('files.upload.archiveOptions')}</legend>
            <div>
              <Checkbox label={t('files.upload.archivePermissions')} checked={archivePermissions} onChange={setArchivePermissions} />
              <p className="m-0 mt-0.5 pl-7 text-[12.5px] text-fg-muted">{t('files.upload.archivePermissionsHint')}</p>
            </div>
            <div>
              <Checkbox label={t('files.upload.archiveOwner')} checked={archiveOwner} onChange={setArchiveOwner} />
              <p className="m-0 mt-0.5 pl-7 text-[12.5px] text-fg-muted">{t('files.upload.archiveOwnerHint')}</p>
            </div>
          </fieldset>
        )}

        {/* The classic import dialog's other two settings, rarely changed. */}
        <details className="text-[13.5px]">
          <summary className="cursor-pointer font-semibold text-fg-soft">{t('files.upload.more')}</summary>
          <div className="mt-2 flex flex-wrap gap-3">
            <label className="flex flex-col gap-1">
              <span className="text-[13px] text-fg-soft">{t('files.upload.charset')}</span>
              <select value={charset} onChange={(e) => setCharset(e.target.value)} className="h-9 rounded-control border border-border-strong bg-surface px-2 text-fg">
                {IMPORT_CHARSETS.map((c) => (
                  <option key={c} value={c}>
                    {c}
                  </option>
                ))}
              </select>
            </label>
            <label className="flex flex-col gap-1">
              <span className="text-[13px] text-fg-soft">{t('files.upload.logLevel')}</span>
              <select value={logLevel} onChange={(e) => setLogLevel(e.target.value as ImportLogLevel)} className="h-9 rounded-control border border-border-strong bg-surface px-2 text-fg">
                {IMPORT_LOG_LEVELS.map((l) => (
                  <option key={l} value={l}>
                    {t(`files.upload.logLevels.${l}`)}
                  </option>
                ))}
              </select>
            </label>
          </div>
        </details>

        {progress !== null && <UploadProgress fraction={progress} />}

        {log !== null && (
          <div className="flex flex-col gap-2">
            <button
              type="button"
              aria-expanded={showLog}
              onClick={() => setShowLog((v) => !v)}
              className="self-start text-[13px] font-semibold text-accent hover:underline"
            >
              {showLog ? t('files.upload.hideLog') : t('files.upload.showLog')}
            </button>
            {/* The log is server HTML: shown in a frame with no scripts, forms or same-origin access. */}
            {showLog && <iframe title={t('files.upload.logTitle')} sandbox="" srcDoc={log} className="h-56 w-full rounded-card border border-border-strong bg-surface" />}
          </div>
        )}
      </div>
    </Dialog>
  );
}

/** Bar while the files are sent; once sent, the server is still unpacking and importing them. */
function UploadProgress({ fraction }: { fraction: number }) {
  const percent = Math.round(fraction * 100);
  const importing = fraction >= 1;
  const label = importing ? t('files.upload.importing') : t('files.upload.sending', { percent });
  return (
    <div className="flex flex-col gap-1.5">
      <div
        role="progressbar"
        aria-label={t('files.upload.progress')}
        aria-valuemin={0}
        aria-valuemax={100}
        {...(importing ? {} : { 'aria-valuenow': percent })}
        aria-valuetext={label}
        className="h-1.5 overflow-hidden rounded-full bg-accent-soft"
      >
        <div
          className={importing ? 'h-full w-1/3 animate-[helix-busy_1.2s_ease-in-out_infinite] bg-accent motion-reduce:animate-none' : 'h-full bg-accent transition-[width]'}
          style={importing ? undefined : { width: `${percent}%` }}
        />
      </div>
      <span className="text-[12.5px] text-fg-muted" aria-live="polite">
        {label}
      </span>
    </div>
  );
}
