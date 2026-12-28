/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { Button, cn, Dialog } from '@helix/ui';
import { ApiError } from '../api/http';
import { useTrayWorker, type TrayWorker } from '../api/tray';
import { CopyButton } from '../ui/CopyButton';
import { Figures } from '../ui/Figures';
import { formatDateTime, formatSize, formatUptime } from '../ui/format';
import { QueryError } from '../ui/QueryError';
import { t } from '../i18n';
import { labelPairs, STATE_TONE, stateLabel } from './format';
import { MetricCharts } from './MetricCharts';
import { NoJobsNotice } from './NoJobs';
import { NoLogsNotice, noLogsReason } from './NoLogs';
import { WorkerActions } from './WorkerActions';
import { WorkerPlugins } from './WorkerPlugins';
import { WorkerRuns } from './WorkerRuns';
import { WorkerServerRuns } from './WorkerServerRuns';

const when = (iso?: string | null) => (iso ? formatDateTime(new Date(iso)) : undefined);

/**
 * One worker: its runs (what runs now first), who it is, its figures from the last heartbeat, and its state history
 * (newest first). `worker` is what the list knows; undefined when the open worker isn't in it.
 */
export function WorkerSheet({ workerId, worker, now, onClose }: { workerId: string | null; worker: TrayWorker | undefined; now: number; onClose: () => void }) {
  const detail = useTrayWorker(workerId);
  const w = detail.data ?? worker;
  const m = w?.snapshot?.metrics;
  const noLogs = w ? noLogsReason(w) : null;

  return (
    <Dialog
      open={!!workerId}
      onClose={onClose}
      variant="sheet"
      title={t('tray.sheet.title', { name: w?.name ?? workerId ?? '' })}
      actions={<Button onClick={onClose}>{t('tray.sheet.close')}</Button>}
    >
      {!w ? (
        detail.error instanceof ApiError && detail.error.status === 404 ? (
          <p role="alert" className="m-0 py-10 text-center font-semibold">{t('tray.sheet.unknown')}</p>
        ) : detail.isError ? (
          <QueryError error={detail.error} onRetry={() => void detail.refetch()} />
        ) : (
          <p className="m-0 text-fg-muted">{t('tray.sheet.loading')}</p>
        )
      ) : (
        <div key={w.workerId} className="flex flex-col gap-6">
          <div>
            <span className={cn('inline-flex h-6 items-center rounded-full px-2.5 text-[12px] font-bold', STATE_TONE[w.state])}>{stateLabel(w.state)}</span>
            {w.legacy && <span className="ml-2 text-[12.5px] text-fg-muted">{t('tray.legacyHint')}</span>}
          </div>

          <NoJobsNotice worker={w} />

          <WorkerActions worker={w} onRemoved={onClose} />

          <WorkerServerRuns worker={w} />

          {/* The state already tells a pending or deregistered worker's story; the others need an update. */}
          {noLogs && noLogs !== 'tray.noLogs.pending' && noLogs !== 'tray.noLogs.deregistered' && <NoLogsNotice reason={noLogs} />}

          <WorkerRuns worker={w} now={now} />

          <section aria-labelledby="tray-sheet-identity">
            <h3 id="tray-sheet-identity" className="m-0 mb-3 text-[14px] font-bold">{t('tray.sheet.identity')}</h3>
            <Figures
              items={[
                [t('tray.sheet.id'), w.workerId],
                [
                  t('tray.sheet.address'),
                  <span className="flex flex-wrap items-center gap-x-2">
                    <span className="min-w-0 break-all">{w.advertisedUrl}</span>
                    <CopyButton text={w.advertisedUrl} label={t('tray.sheet.copyAddress')} />
                  </span>,
                ],
                [t('tray.sheet.version'), w.pdiVersion],
                [t('tray.sheet.java'), w.javaVersion],
                [t('tray.sheet.os'), w.os],
                [t('tray.sheet.cores'), w.cpuCores?.toString()],
                [t('tray.sheet.uptime'), m ? formatUptime(m.uptimeMs) : undefined],
                [t('tray.sheet.registered'), when(w.registeredAt)],
                [t('tray.sheet.labels'), labelPairs(w.labels).join(', ') || undefined],
              ]}
            />
          </section>

          <WorkerPlugins worker={w} />

          <section aria-labelledby="tray-sheet-now">
            <h3 id="tray-sheet-now" className="m-0 mb-3 text-[14px] font-bold">{t('tray.sheet.now')}</h3>
            {m ? (
              <Figures
                items={[
                  [t('tray.sheet.heap'), `${formatSize(m.heapUsedBytes)} / ${formatSize(m.heapMaxBytes)}`],
                  [t('tray.sheet.load'), m.loadAverage !== undefined && m.loadAverage >= 0 ? m.loadAverage.toFixed(2) : undefined],
                  [t('tray.sheet.threads'), m.threadCount.toString()],
                  [t('tray.sheet.slots'), `${m.slotsInUse} / ${w.slots}`],
                  [t('tray.sheet.running'), w.snapshot?.runningCount.toString()],
                ]}
              />
            ) : (
              <p className="m-0 text-fg-muted">{t('tray.sheet.noFigures')}</p>
            )}
          </section>

          <MetricCharts worker={w} />

          <section aria-labelledby="tray-sheet-history">
            <h3 id="tray-sheet-history" className="m-0 mb-3 text-[14px] font-bold">{t('tray.sheet.history')}</h3>
            {detail.isPending ? (
              <p className="m-0 text-fg-muted">{t('tray.sheet.loading')}</p>
            ) : detail.isError ? (
              <QueryError error={detail.error} onRetry={() => void detail.refetch()} />
            ) : detail.data.events.length === 0 ? (
              <p className="m-0 text-fg-muted">{t('tray.sheet.noHistory')}</p>
            ) : (
              <ol className="m-0 flex list-none flex-col gap-2.5 p-0" aria-label={t('tray.sheet.history')}>
                {detail.data.events.map((e, i) => (
                  <li key={`${e.at}-${i}`} className="border-l-2 border-divider pl-3">
                    <p className="m-0 font-semibold">
                      {e.fromState ? t('tray.sheet.event', { from: stateLabel(e.fromState), to: stateLabel(e.toState) }) : t('tray.sheet.eventFirst', { to: stateLabel(e.toState) })}
                    </p>
                    <p className="m-0 text-[12.5px] text-fg-muted">
                      {when(e.at)}
                      {e.reason ? ` · ${t('tray.sheet.by', { reason: e.reason, actor: e.actor ?? '' })}` : ''}
                    </p>
                  </li>
                ))}
              </ol>
            )}
          </section>
        </div>
      )}
    </Dialog>
  );
}
