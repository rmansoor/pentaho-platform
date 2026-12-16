import { ExternalLink } from 'lucide-react';
import { useState } from 'react';
import { Button, Card, cn } from '@helix/ui';
import { RUN_STATES, useTrayRuns, type RunFilter, type RunState, type TrayRun, type TrayWorker, offersRunLog } from '../api/tray';
import { formatDateTime } from '../ui/format';
import { QueryError } from '../ui/QueryError';
import { t } from '../i18n';
import { carteRunUrl, duration } from './format';
import { RunLogSheet } from './RunLogSheet';

/** Badge colours per run state; failures in the danger tone, runs in progress in the success tone. */
const RUN_TONE: Record<RunState, string> = {
  waiting: 'bg-divider text-fg-soft',
  running: 'bg-success-bg text-success-fg',
  paused: 'bg-warning-bg text-warning-fg',
  stopped: 'bg-warning-bg text-warning-fg',
  finished: 'bg-divider text-fg-soft',
  failed: 'bg-danger-bg text-danger-fg',
};

/** How long the run took, or has been running. */
function took(run: TrayRun, now: number): string {
  if (run.durationMs != null) return duration(run.durationMs / 1000);
  if (run.state === 'running' && run.startedAt) return t('tray.runs.runningFor', { time: duration((now - Date.parse(run.startedAt)) / 1000) });
  return '—';
}

const selectClass = 'h-9 rounded-control border border-border bg-surface px-2.5 text-[13px] text-fg';

/**
 * Run history (CWDI-177): every transformation and job the workers reported, newest first, 50 at a time. Each run
 * opens its log, through Tray (CWDI-230), when its worker offers that; otherwise it links to its page on Carte, which
 * shows the log and asks for Carte's own login.
 */
export function RunsTable({ workers, now }: { workers: TrayWorker[]; now: number }) {
  const [filter, setFilter] = useState<RunFilter>({});
  const [logOf, setLogOf] = useState<TrayRun | null>(null);
  const runs = useTrayRuns(filter, true);
  const byId = new Map(workers.map((w) => [w.workerId, w]));
  const rows = runs.data?.pages.flatMap((p) => p.runs) ?? [];

  return (
    <Card className="overflow-hidden">
      <div className="flex flex-wrap items-center gap-3 border-b border-divider px-[18px] py-3">
        <h2 className="m-0 text-[15px] font-bold">{t('tray.runs.title')}</h2>
        <div className="flex-1" />
        <label className="flex items-center gap-2 text-[12.5px] font-semibold text-fg-muted">
          {t('tray.runs.filterState')}
          <select
            className={selectClass}
            value={filter.state ?? ''}
            onChange={(e) => setFilter({ ...filter, state: (e.target.value || undefined) as RunState | undefined })}
          >
            <option value="">{t('tray.runs.allStates')}</option>
            {RUN_STATES.map((s) => (
              <option key={s} value={s}>{t(`tray.runs.state.${s}`)}</option>
            ))}
          </select>
        </label>
        <label className="flex items-center gap-2 text-[12.5px] font-semibold text-fg-muted">
          {t('tray.runs.filterWorker')}
          <select
            className={selectClass}
            value={filter.workerId ?? ''}
            onChange={(e) => setFilter({ ...filter, workerId: e.target.value || undefined })}
          >
            <option value="">{t('tray.runs.allWorkers')}</option>
            {workers.map((w) => (
              <option key={w.workerId} value={w.workerId}>{w.name}</option>
            ))}
          </select>
        </label>
      </div>

      {runs.isPending ? (
        <p className="m-0 px-[18px] py-6 text-fg-muted">{t('tray.runs.loading')}</p>
      ) : runs.isError ? (
        <div className="p-[18px]">
          <QueryError error={runs.error} onRetry={() => void runs.refetch()} />
        </div>
      ) : rows.length === 0 ? (
        <div className="px-[18px] py-10 text-center">
          <p className="m-0 font-semibold">{filter.state || filter.workerId ? t('tray.runs.noMatch') : t('tray.runs.empty')}</p>
          <p className="m-0 mx-auto mt-1 max-w-[60ch] text-fg-muted">{t('tray.runs.emptyHint')}</p>
        </div>
      ) : (
        <>
          <div className="overflow-x-auto">
            <table className="w-full min-w-[900px] border-collapse text-left">
              <caption className="sr-only">{t('tray.runs.title')}</caption>
              <thead>
                <tr className="whitespace-nowrap text-[12.5px] font-semibold text-fg-muted">
                  <th scope="col" className="px-[18px] py-2.5 font-semibold">{t('tray.runs.columns.run')}</th>
                  <th scope="col" className="px-3 py-2.5 font-semibold">{t('tray.runs.columns.state')}</th>
                  <th scope="col" className="px-3 py-2.5 font-semibold">{t('tray.runs.columns.worker')}</th>
                  <th scope="col" className="px-3 py-2.5 font-semibold">{t('tray.runs.columns.started')}</th>
                  <th scope="col" className="px-3 py-2.5 font-semibold">{t('tray.runs.columns.duration')}</th>
                  <th scope="col" className="px-[18px] py-2.5 font-semibold">{t('tray.runs.columns.log')}</th>
                </tr>
              </thead>
              <tbody>
                {rows.map((r) => {
                  const worker = byId.get(r.workerId);
                  const href = carteRunUrl(worker?.advertisedUrl, r.kind, r.name, r.carteId);
                  return (
                    <tr key={`${r.workerId}/${r.carteId}`} className="border-t border-divider align-top hover:bg-bg">
                      <th scope="row" className="px-[18px] py-2.5 font-normal">
                        <span className="block font-semibold text-fg">{r.name}</span>
                        <span className="block font-mono text-[11.5px] text-fg-muted">
                          {t(`tray.queue.kind.${r.kind}`)} · {r.carteId}
                          {r.trayJobId ? ` · ${t('tray.runs.viaTray')}` : ''}
                        </span>
                      </th>
                      <td className="px-3 py-2.5">
                        <span className={cn('inline-flex h-6 items-center rounded-full px-2.5 text-[12px] font-bold', RUN_TONE[r.state])} title={r.status}>
                          {t(`tray.runs.state.${r.state}`)}
                        </span>
                        {r.error && <span className="mt-1 block max-w-[320px] text-[12px] text-danger-fg">{r.error}</span>}
                      </td>
                      <td className="whitespace-nowrap px-3 py-2.5 text-[12.5px]">{r.workerName ?? worker?.name ?? <span className="font-mono">{r.workerId}</span>}</td>
                      <td className="whitespace-nowrap px-3 py-2.5 text-[12.5px] text-fg-soft">{r.startedAt ? formatDateTime(new Date(r.startedAt)) : '—'}</td>
                      <td className="whitespace-nowrap px-3 py-2.5 text-[12.5px] tabular-nums text-fg-soft">{took(r, now)}</td>
                      <td className="whitespace-nowrap px-[18px] py-2.5 text-[12.5px]">
                        {offersRunLog(worker) ? (
                          <button
                            type="button"
                            onClick={() => setLogOf(r)}
                            aria-label={t('tray.runLog.openFor', { name: r.name })}
                            className="cursor-pointer border-0 bg-transparent p-0 text-accent hover:underline"
                          >
                            {t('tray.runLog.open')}
                          </button>
                        ) : href ? (
                          <a
                            href={href}
                            target="_blank"
                            rel="noopener noreferrer"
                            aria-label={t('tray.runs.logFor', { name: r.name })}
                            className="inline-flex items-center gap-1 text-accent hover:underline"
                          >
                            {t('tray.runs.log')}
                            <ExternalLink aria-hidden="true" className="size-3" />
                          </a>
                        ) : (
                          <span className="text-fg-muted">—</span>
                        )}
                      </td>
                    </tr>
                  );
                })}
              </tbody>
            </table>
          </div>
          <div className="flex items-center gap-3 border-t border-divider px-[18px] py-3 text-[12.5px] text-fg-muted">
            <span>{t('tray.runs.shown', { count: rows.length })}</span>
            <div className="flex-1" />
            {runs.hasNextPage && (
              <Button size="sm" disabled={runs.isFetchingNextPage} onClick={() => void runs.fetchNextPage()}>
                {runs.isFetchingNextPage ? t('tray.runs.loadingMore') : t('tray.runs.more')}
              </Button>
            )}
          </div>
        </>
      )}
      {logOf && (
        <RunLogSheet key={`${logOf.workerId}/${logOf.carteId}`} run={logOf} worker={byId.get(logOf.workerId)} onClose={() => setLogOf(null)} />
      )}
    </Card>
  );
}
