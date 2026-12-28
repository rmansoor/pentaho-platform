/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { useEffect, useId, useState } from 'react';
import { useMutation, useQueryClient } from '@tanstack/react-query';
import { AlertTriangle, ArrowUpFromLine, CalendarClock, CheckCircle2, FileUp, History, RotateCw, XCircle } from 'lucide-react';
import { Button, Dialog, toast } from '@helix/ui';
import {
  DatasetError,
  datasetKeys,
  describeError,
  useDataset,
  useDatasetSchedule,
  useDatasetSource,
  useRefreshes,
  type DatasetRefresh,
  type DatasetSummary,
  type LoadJob,
  type Problem,
  type RefreshMode,
} from '../../api/datasets';
import { RecurrenceFields } from '../schedules/RecurrenceFields';
import { recurrenceProblem, type Recurrence } from '../schedules/schedule-form';
import { formatDateTime } from '../files/format';
import { LOAD_POLL_MS } from './DatasetEditorPage';
import { DATASET_REPEATS, datasetCron, describeSchedule, newDatasetRecurrence, recurrenceFromSchedule, secondsTaken } from './refresh';
import { t } from '../../i18n';

const MODES: RefreshMode[] = ['APPEND', 'REPLACE'];

/** What went wrong with a load, and every difference the server found. */
interface Failure {
  message: string;
  problems: Problem[];
}

/**
 * Refreshing a file dataset: load a new file after its files or instead of them, load its files
 * again, schedule that, and see every load. Loads are strict: when a value doesn't fit, nothing changes.
 */
export function RefreshSheet({ dataset, onClose }: { dataset: DatasetSummary | null; onClose: () => void }) {
  const id = dataset?.id ?? null;
  const api = useDatasetSource();
  const queryClient = useQueryClient();
  const stored = useDataset(id ?? undefined);
  const schedule = useDatasetSchedule(id);
  const history = useRefreshes(id);
  const fileId = useId();
  const modeName = useId();
  const [file, setFile] = useState<File | null>(null);
  /** Changed to clear the file input once its file is loaded. */
  const [picker, setPicker] = useState(0);
  const [mode, setMode] = useState<RefreshMode>('APPEND');
  const [job, setJob] = useState<LoadJob | null>(null);
  const [failure, setFailure] = useState<Failure | null>(null);
  const [editing, setEditing] = useState<Recurrence | null>(null);

  useEffect(() => {
    setFile(null);
    setMode('APPEND');
    setJob(null);
    setFailure(null);
    setEditing(null);
  }, [id]);

  const fileSource = stored.data?.definition.source?.file;
  const loaded = !!fileSource?.stagingTable;
  const appended = fileSource?.appended ?? [];

  const refreshAll = async () => {
    await Promise.all([
      queryClient.invalidateQueries({ queryKey: datasetKeys.one(id!) }),
      queryClient.invalidateQueries({ queryKey: datasetKeys.refreshes(id!) }),
      queryClient.invalidateQueries({ queryKey: datasetKeys.all, exact: true }),
    ]);
  };

  const run = useMutation({
    mutationFn: async (what: { file: File; mode: RefreshMode } | 'reload') => {
      const version = (await api.get(id!)).version;
      let next = what === 'reload' ? await api.startLoad(id!, version) : await api.refreshWithFile(id!, version, what.file, what.mode);
      setJob(next);
      while (next.state === 'RUNNING') {
        await new Promise((r) => setTimeout(r, LOAD_POLL_MS));
        next = await api.loadStatus(id!);
        setJob(next);
      }
      if (next.state !== 'SUCCEEDED') {
        throw new DatasetError(422, next.error?.code ?? 'internal', next.error?.message ?? next.state, next.error?.path);
      }
      return next;
    },
    onMutate: () => setFailure(null),
    onSuccess: (done) => {
      toast(t('datasets.refresh.loaded', { rows: done.rowsLoaded, name: dataset!.name }));
      setFile(null);
      setPicker((n) => n + 1);
    },
    onError: (e: Error) => setFailure({ message: describeError(e), problems: e instanceof DatasetError ? e.problems : [] }),
    onSettled: () => {
      setJob(null);
      void refreshAll();
    },
  });

  const saveSchedule = useMutation({
    mutationFn: (r: Recurrence) => api.setSchedule(id!, { cron: datasetCron(r), timeZone: r.timeZone }),
    onSuccess: (saved) => {
      toast(t('datasets.refresh.scheduleSaved', { name: dataset!.name, when: describeSchedule(saved) }));
      setEditing(null);
    },
    onError: (e: Error) => toast(t('datasets.refresh.scheduleFailed', { message: describeError(e) }), { tone: 'danger' }),
    onSettled: () => queryClient.invalidateQueries({ queryKey: datasetKeys.schedule(id!) }),
  });
  const removeSchedule = useMutation({
    mutationFn: () => api.removeSchedule(id!),
    onSuccess: () => toast(t('datasets.refresh.scheduleRemoved', { name: dataset!.name })),
    onError: (e: Error) => toast(t('datasets.refresh.scheduleFailed', { message: describeError(e) }), { tone: 'danger' }),
    onSettled: () => queryClient.invalidateQueries({ queryKey: datasetKeys.schedule(id!) }),
  });

  // CWBA-628: the loaded rows written to the dataset's connector table now; the write is listed in the history.
  const output = stored.data?.definition.connectorOutput;
  const outputTable = output ? [...(output.nativeTable.namespace ?? []), output.nativeTable.name].join('.') : '';
  const write = useMutation({
    mutationFn: () => api.writeToConnector(id!),
    onSuccess: (r) => toast(t('datasets.refresh.write.written', { rows: r.rows ?? 0, table: outputTable })),
    onError: (e: Error) => toast(t('datasets.refresh.write.failed', { table: outputTable, message: describeError(e) }), { tone: 'danger' }),
    onSettled: () => queryClient.invalidateQueries({ queryKey: datasetKeys.refreshes(id!) }),
  });

  const busy = run.isPending || saveSchedule.isPending || removeSchedule.isPending || write.isPending;
  const editingProblem = editing ? recurrenceProblem(editing) : null;

  return (
    <Dialog
      variant="sheet"
      open={dataset !== null}
      dismissible={!run.isPending}
      onClose={() => !run.isPending && onClose()}
      title={t('datasets.refresh.title', { name: dataset?.name ?? '' })}
      description={t('datasets.refresh.description')}
      actions={
        <Button size="sm" disabled={run.isPending} onClick={onClose}>
          {t('datasets.refresh.close')}
        </Button>
      }
    >
      {stored.isPending ? (
        <p className="m-0 text-fg-muted">{t('datasets.loading')}</p>
      ) : stored.isError ? (
        <p className="m-0 text-danger-fg">{describeError(stored.error)}</p>
      ) : (
        <div className="flex flex-col gap-6">
          <section aria-labelledby={`${fileId}-new`} className="flex flex-col gap-3">
            <h3 id={`${fileId}-new`} className="m-0 flex items-center gap-2 text-[15px] font-bold">
              <FileUp size={16} aria-hidden="true" className="text-accent" />
              {t('datasets.refresh.newData')}
            </h3>
            {fileSource?.originalName && (
              <p className="m-0 text-[13px] text-fg-soft">
                {appended.length
                  ? t('datasets.refresh.filesMore', { name: fileSource.originalName, count: appended.length })
                  : t('datasets.refresh.files', { name: fileSource.originalName })}
              </p>
            )}
            {!loaded ? (
              <p className="m-0 rounded-control bg-warning-bg px-3 py-2 text-[13px] text-warning-fg">{t('datasets.refresh.notLoaded')}</p>
            ) : (
              <>
                <p className="m-0 text-[12.5px] text-fg-muted">{t('datasets.refresh.newDataHint')}</p>
                <div className="flex flex-col gap-1.5">
                  <label htmlFor={fileId} className="text-[13px] font-semibold text-fg-soft">
                    {t('datasets.refresh.file')}
                  </label>
                  <input
                    key={picker}
                    id={fileId}
                    type="file"
                    accept=".csv,.txt,.xlsx,.parquet"
                    disabled={run.isPending}
                    onChange={(e) => {
                      setFile(e.target.files?.[0] ?? null);
                      setFailure(null);
                    }}
                    className="text-[13px] file:mr-3 file:h-9 file:rounded-control file:border file:border-border-strong file:bg-surface file:px-3 file:font-semibold file:text-fg"
                  />
                </div>
                <fieldset className="m-0 flex flex-col gap-2 border-0 p-0">
                  <legend className="mb-1.5 p-0 text-[13px] font-semibold text-fg-soft">{t('datasets.refresh.mode')}</legend>
                  {MODES.map((m) => (
                    <label key={m} className="flex cursor-pointer items-start gap-2.5">
                      <input type="radio" name={modeName} value={m} checked={mode === m} disabled={run.isPending} onChange={() => setMode(m)} className="mt-1" />
                      <span className="flex flex-col">
                        <span className="font-semibold">{t(`datasets.refresh.modes.${m}`)}</span>
                        <span className="text-[12.5px] text-fg-muted">{t(`datasets.refresh.modeHints.${m}`)}</span>
                      </span>
                    </label>
                  ))}
                </fieldset>
                <div className="flex flex-wrap items-center gap-2">
                  <Button size="sm" variant="primary" disabled={!file || busy} onClick={() => file && run.mutate({ file, mode })}>
                    {t('datasets.refresh.load')}
                  </Button>
                  <Button size="sm" icon={<RotateCw size={14} aria-hidden="true" />} disabled={busy} title={t('datasets.refresh.reloadHint')} onClick={() => run.mutate('reload')}>
                    {t('datasets.refresh.reload')}
                  </Button>
                </div>
              </>
            )}
            {job && (
              <p role="status" className="m-0 text-[13px] text-fg-soft">
                {t('datasets.refresh.loading', { loaded: job.rowsLoaded })}
              </p>
            )}
            {failure && (
              <div role="alert" className="flex flex-col gap-1 rounded-control bg-danger-bg px-3 py-2.5 text-[13px] text-danger-fg">
                <span className="flex items-start gap-2 font-semibold">
                  <AlertTriangle size={15} aria-hidden="true" className="mt-0.5 shrink-0" />
                  {failure.problems.length > 1 ? t('datasets.refresh.mismatch') : t('datasets.refresh.failed', { message: failure.message })}
                </span>
                {failure.problems.length > 1 && (
                  <ul className="m-0 list-disc pl-9">
                    {failure.problems.map((p, i) => (
                      <li key={i}>{p.message}</li>
                    ))}
                  </ul>
                )}
              </div>
            )}
          </section>

          <section aria-labelledby={`${fileId}-schedule`} className="flex flex-col gap-3 border-t border-divider pt-5">
            <h3 id={`${fileId}-schedule`} className="m-0 flex items-center gap-2 text-[15px] font-bold">
              <CalendarClock size={16} aria-hidden="true" className="text-accent" />
              {t('datasets.refresh.schedule')}
            </h3>
            <p className="m-0 text-[12.5px] text-fg-muted">{t('datasets.refresh.scheduleHint')}</p>
            {editing ? (
              <div className="flex flex-col gap-4">
                <RecurrenceFields value={editing} onChange={(patch) => setEditing({ ...editing, ...patch })} repeats={DATASET_REPEATS} timeOnly />
                {editingProblem && <p className="m-0 text-[13px] text-danger-fg">{editingProblem}</p>}
                <div className="flex flex-wrap gap-2">
                  <Button size="sm" variant="primary" disabled={!!editingProblem || busy} onClick={() => saveSchedule.mutate(editing)}>
                    {t('datasets.refresh.saveSchedule')}
                  </Button>
                  <Button size="sm" disabled={saveSchedule.isPending} onClick={() => setEditing(null)}>
                    {t('common.cancel')}
                  </Button>
                </div>
              </div>
            ) : schedule.isPending ? (
              <p className="m-0 text-fg-muted">{t('datasets.loading')}</p>
            ) : schedule.isError ? (
              <p className="m-0 text-danger-fg">{describeError(schedule.error)}</p>
            ) : schedule.data ? (
              <div className="flex flex-col gap-2">
                <p className="m-0">
                  {schedule.data.nextRun && schedule.data.state !== 'PAUSED'
                    ? t('datasets.refresh.scheduledNext', { when: describeSchedule(schedule.data), next: formatDateTime(new Date(schedule.data.nextRun)) ?? '' })
                    : t('datasets.refresh.scheduled', { when: describeSchedule(schedule.data) })}
                </p>
                {schedule.data.state === 'PAUSED' && <p className="m-0 text-[13px] text-warning-fg">{t('datasets.refresh.paused')}</p>}
                <div className="flex flex-wrap gap-2">
                  <Button size="sm" disabled={busy || !loaded} onClick={() => setEditing(recurrenceFromSchedule(schedule.data!, newDatasetRecurrence()))}>
                    {t('datasets.refresh.editSchedule')}
                  </Button>
                  <Button size="sm" variant="danger" disabled={busy} onClick={() => removeSchedule.mutate()}>
                    {t('datasets.refresh.removeSchedule')}
                  </Button>
                </div>
              </div>
            ) : (
              <div className="flex flex-wrap items-center gap-3">
                <span className="text-fg-muted">{t('datasets.refresh.notScheduled')}</span>
                <Button size="sm" disabled={busy || !loaded} onClick={() => setEditing(newDatasetRecurrence())}>
                  {t('datasets.refresh.addSchedule')}
                </Button>
              </div>
            )}
          </section>

          <section aria-labelledby={`${fileId}-history`} className="flex flex-col gap-3 border-t border-divider pt-5">
            <div className="flex flex-wrap items-center gap-2">
              <h3 id={`${fileId}-history`} className="m-0 flex flex-1 items-center gap-2 text-[15px] font-bold">
                <History size={16} aria-hidden="true" className="text-accent" />
                {t('datasets.refresh.history')}
              </h3>
              {output && (
                <Button size="sm" disabled={busy || !loaded} onClick={() => write.mutate()} icon={<ArrowUpFromLine size={14} aria-hidden="true" />}>
                  {write.isPending ? t('datasets.refresh.write.writing') : t('datasets.refresh.write.now', { table: `${output.nativeConnection}: ${outputTable}` })}
                </Button>
              )}
            </div>
            {history.isPending ? (
              <p className="m-0 text-fg-muted">{t('datasets.loading')}</p>
            ) : history.isError ? (
              <p className="m-0 text-danger-fg">{describeError(history.error)}</p>
            ) : history.data.length === 0 ? (
              <p className="m-0 text-fg-muted">{t('datasets.refresh.noHistory')}</p>
            ) : (
              <ol aria-label={t('datasets.refresh.history')} className="m-0 flex list-none flex-col p-0">
                {history.data.map((r) => (
                  <HistoryEntry key={r.id} refresh={r} logUrl={r.runLog ? api.runLogUrl(id!, r.runLog) : undefined} />
                ))}
              </ol>
            )}
          </section>
        </div>
      )}
    </Dialog>
  );
}

function HistoryEntry({ refresh: r, logUrl }: { refresh: DatasetRefresh; logUrl?: string }) {
  const ok = r.state === 'SUCCEEDED';
  const seconds = secondsTaken(r);
  const details = [
    r.trigger === 'SCHEDULE' ? t('datasets.refresh.by.SCHEDULE') : r.user ? t('datasets.refresh.by.USER', { user: r.user }) : null,
    ok && r.rows !== undefined ? t('datasets.refresh.rows', { rows: r.rows }) : null,
    seconds !== null ? t('datasets.refresh.took', { seconds }) : null,
    r.republished === true ? t('datasets.refresh.republished') : r.republished === false ? t('datasets.refresh.notRepublished') : null,
  ].filter(Boolean);
  return (
    <li className="flex gap-2.5 border-t border-divider py-2.5 first:border-t-0 first:pt-0">
      {ok ? (
        <CheckCircle2 size={16} aria-hidden="true" className="mt-0.5 shrink-0 text-success-fg" />
      ) : (
        <XCircle size={16} aria-hidden="true" className="mt-0.5 shrink-0 text-danger-fg" />
      )}
      <div className="flex min-w-0 flex-1 flex-col">
        <span className="flex flex-wrap items-baseline gap-x-2">
          <span className="font-semibold">{ok ? t(`datasets.refresh.modeNames.${r.mode}`) : `${t(`datasets.refresh.modeNames.${r.mode}`)}: ${t('datasets.refresh.failedEntry')}`}</span>
          {r.file && <span className="truncate text-[13px] text-fg-soft">{r.file}</span>}
          <span className="ml-auto shrink-0 text-[12.5px] text-fg-muted">{formatDateTime(new Date(r.started))}</span>
        </span>
        {details.length > 0 && <span className="text-[12.5px] text-fg-muted">{details.join(' · ')}</span>}
        {r.error && <span className="text-[12.5px] break-words text-danger-fg">{r.error}</span>}
        {logUrl && (
          <a href={logUrl} target="_blank" rel="noreferrer" className="text-[12.5px] text-accent underline">
            {t('datasets.refresh.runLog')}
          </a>
        )}
        {r.warnings.slice(0, 3).map((w, i) => (
          <span key={i} className="text-[12.5px] text-warning-fg">
            {w}
          </span>
        ))}
      </div>
    </li>
  );
}
