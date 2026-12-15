import type { ReactNode } from 'react';
import { Button, cn, Dialog } from '@helix/ui';
import { useTrayWorker, type TrayWorker } from '../api/tray';
import { formatDateTime, formatSize, formatUptime } from '../ui/format';
import { QueryError } from '../ui/QueryError';
import { t } from '../i18n';
import { labelPairs, STATE_TONE, stateLabel } from './format';
import { CarteLink } from './CarteLink';
import { MetricCharts } from './MetricCharts';
import { NoJobsNotice } from './NoJobs';
import { WorkerActions } from './WorkerActions';

function Figures({ items }: { items: Array<[string, ReactNode | undefined]> }) {
  return (
    <dl className="m-0 grid grid-cols-2 gap-x-6 gap-y-3">
      {items.map(([label, value]) => (
        <div key={label} className="min-w-0">
          <dt className="text-[12.5px] font-semibold text-fg-muted">{label}</dt>
          <dd className="m-0 break-words tabular-nums">{value ?? '—'}</dd>
        </div>
      ))}
    </dl>
  );
}

const when = (iso?: string | null) => (iso ? formatDateTime(new Date(iso)) : undefined);

/** One worker: who it is, its figures from the last heartbeat, and its state history (newest first). */
export function WorkerSheet({ worker, onClose }: { worker: TrayWorker | null; onClose: () => void }) {
  const detail = useTrayWorker(worker?.workerId ?? null);
  const w = detail.data ?? worker;
  const m = w?.snapshot?.metrics;

  return (
    <Dialog
      open={!!worker}
      onClose={onClose}
      variant="sheet"
      title={t('tray.sheet.title', { name: worker?.name ?? '' })}
      actions={<Button onClick={onClose}>{t('tray.sheet.close')}</Button>}
    >
      {w && (
        <div className="flex flex-col gap-6">
          <div>
            <span className={cn('inline-flex h-6 items-center rounded-full px-2.5 text-[12px] font-bold', STATE_TONE[w.state])}>{stateLabel(w.state)}</span>
            {w.legacy && <span className="ml-2 text-[12.5px] text-fg-muted">{t('tray.legacyHint')}</span>}
          </div>

          <NoJobsNotice worker={w} />

          <WorkerActions worker={w} onRemoved={onClose} />

          <section aria-labelledby="tray-sheet-identity">
            <h3 id="tray-sheet-identity" className="m-0 mb-3 text-[14px] font-bold">{t('tray.sheet.identity')}</h3>
            <Figures
              items={[
                [t('tray.sheet.id'), w.workerId],
                [t('tray.sheet.address'), <CarteLink worker={w} />],
                [t('tray.sheet.version'), w.pdiVersion],
                [t('tray.sheet.java'), w.javaVersion],
                [t('tray.sheet.os'), w.os],
                [t('tray.sheet.cores'), w.cpuCores?.toString()],
                [t('tray.sheet.uptime'), m ? formatUptime(m.uptimeMs) : undefined],
                [t('tray.sheet.registered'), when(w.registeredAt)],
                [t('tray.sheet.labels'), labelPairs(w.labels).join(', ') || undefined],
              ]}
            />
            <p className="m-0 mt-3 text-[12.5px] text-fg-muted">{t('tray.carte.note')}</p>
          </section>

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
