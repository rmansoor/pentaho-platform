import { Button, cn, Dialog } from '@helix/ui';
import { useTrayWorker, type TrayWorker } from '../../../api/tray';
import { formatUptime } from '../../../api/pdi-status';
import { formatDateTime, formatSize } from '../../files/format';
import { QueryError } from '../../files/QueryError';
import { t } from '../../../i18n';
import { labelPairs, STATE_TONE, stateLabel } from './format';

function Figures({ items }: { items: Array<[string, string | undefined]> }) {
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
      title={t('admin.tray.sheet.title', { name: worker?.name ?? '' })}
      actions={<Button onClick={onClose}>{t('admin.tray.sheet.close')}</Button>}
    >
      {w && (
        <div className="flex flex-col gap-6">
          <div>
            <span className={cn('inline-flex h-6 items-center rounded-full px-2.5 text-[12px] font-bold', STATE_TONE[w.state])}>{stateLabel(w.state)}</span>
            {w.legacy && <span className="ml-2 text-[12.5px] text-fg-muted">{t('admin.tray.legacyHint')}</span>}
          </div>

          <section aria-labelledby="tray-sheet-identity">
            <h3 id="tray-sheet-identity" className="m-0 mb-3 text-[14px] font-bold">{t('admin.tray.sheet.identity')}</h3>
            <Figures
              items={[
                [t('admin.tray.sheet.id'), w.workerId],
                [t('admin.tray.sheet.address'), w.advertisedUrl],
                [t('admin.tray.sheet.version'), w.pdiVersion],
                [t('admin.tray.sheet.java'), w.javaVersion],
                [t('admin.tray.sheet.os'), w.os],
                [t('admin.tray.sheet.cores'), w.cpuCores?.toString()],
                [t('admin.tray.sheet.uptime'), m ? formatUptime(m.uptimeMs) : undefined],
                [t('admin.tray.sheet.registered'), when(w.registeredAt)],
                [t('admin.tray.sheet.labels'), labelPairs(w.labels).join(', ') || undefined],
              ]}
            />
          </section>

          <section aria-labelledby="tray-sheet-now">
            <h3 id="tray-sheet-now" className="m-0 mb-3 text-[14px] font-bold">{t('admin.tray.sheet.now')}</h3>
            {m ? (
              <Figures
                items={[
                  [t('admin.tray.sheet.heap'), `${formatSize(m.heapUsedBytes)} / ${formatSize(m.heapMaxBytes)}`],
                  [t('admin.tray.sheet.load'), m.loadAverage !== undefined && m.loadAverage >= 0 ? m.loadAverage.toFixed(2) : undefined],
                  [t('admin.tray.sheet.threads'), m.threadCount.toString()],
                  [t('admin.tray.sheet.slots'), `${m.slotsInUse} / ${w.slots}`],
                  [t('admin.tray.sheet.running'), w.snapshot?.runningCount.toString()],
                ]}
              />
            ) : (
              <p className="m-0 text-fg-muted">{t('admin.tray.sheet.noFigures')}</p>
            )}
          </section>

          <section aria-labelledby="tray-sheet-history">
            <h3 id="tray-sheet-history" className="m-0 mb-3 text-[14px] font-bold">{t('admin.tray.sheet.history')}</h3>
            {detail.isPending ? (
              <p className="m-0 text-fg-muted">{t('admin.tray.sheet.loading')}</p>
            ) : detail.isError ? (
              <QueryError error={detail.error} onRetry={() => void detail.refetch()} />
            ) : detail.data.events.length === 0 ? (
              <p className="m-0 text-fg-muted">{t('admin.tray.sheet.noHistory')}</p>
            ) : (
              <ol className="m-0 flex list-none flex-col gap-2.5 p-0" aria-label={t('admin.tray.sheet.history')}>
                {detail.data.events.map((e, i) => (
                  <li key={`${e.at}-${i}`} className="border-l-2 border-divider pl-3">
                    <p className="m-0 font-semibold">
                      {e.fromState ? t('admin.tray.sheet.event', { from: stateLabel(e.fromState), to: stateLabel(e.toState) }) : t('admin.tray.sheet.eventFirst', { to: stateLabel(e.toState) })}
                    </p>
                    <p className="m-0 text-[12.5px] text-fg-muted">
                      {when(e.at)}
                      {e.reason ? ` · ${t('admin.tray.sheet.by', { reason: e.reason, actor: e.actor ?? '' })}` : ''}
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
