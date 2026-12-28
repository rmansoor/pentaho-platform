/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { ChevronLeft } from 'lucide-react';
import { useCallback, useState } from 'react';
import { Button, Dialog } from '@helix/ui';
import { FIND_LIMIT, isActiveRun, offersRunControl, offersRunDetails, useKeptLog, useRunDetails, useTrayRun, type TrayRun, type TrayWorker } from '../api/tray';
import { formatDateTime } from '../ui/format';
import { CopyButton } from '../ui/CopyButton';
import { Figures } from '../ui/Figures';
import { QueryError } from '../ui/QueryError';
import { t } from '../i18n';
import { KeptNote } from './Kept';
import { errorText } from './format';
import { NoLogsNotice, noLogsReason } from './NoLogs';
import { goTo, type Place } from './place';
import { RunBadge, runUnreachable, took, UnreachableNote } from './RunBadge';
import { RunControls } from './RunControls';
import { RunDetails, type ChosenPart } from './RunDetails';
import { RunLog } from './RunLog';

type RunId = NonNullable<Place['run']>;

/**
 * One run, the same wherever it was opened (CWDI-246): how it went, why it failed, and its log. Opened from a worker it
 * lies over that worker's panel, which stays as it was: going back finds its scroll position and focus.
 */
export function RunSheet({ run: id, from, workers, now }: { run: RunId | null; from: string | null; workers: TrayWorker[]; now: number }) {
  const query = useTrayRun(id);
  const run = query.data;
  const worker = workers.find((w) => w.workerId === id?.workerId);
  const workerName = worker?.name ?? run?.workerName ?? id?.workerId ?? '';
  const close = () => goTo({});

  return (
    <Dialog
      open={!!id}
      onClose={close}
      variant="sheet"
      wide
      title={run ? t('tray.run.title', { name: run.name }) : t('tray.run.titleUnknown')}
      leading={
        from && (
          <Button size="sm" icon={<ChevronLeft size={16} aria-hidden="true" />} className="shrink-0" onClick={() => goTo({ workerId: from })}>
            {t('tray.run.back', { name: workerName })}
          </Button>
        )
      }
      actions={<Button onClick={close}>{t('tray.sheet.close')}</Button>}
    >
      {!id ? null : run ? (
        <RunView key={`${id.workerId}/${id.carteId}`} run={run} worker={worker} workerName={workerName} now={now} />
      ) : query.isPending ? (
        <p className="m-0 text-fg-muted">{t('tray.run.loading')}</p>
      ) : query.isError ? (
        <QueryError error={query.error} onRetry={() => void query.refetch()} />
      ) : (
        <div role="alert" className="py-10 text-center">
          <p className="m-0 font-semibold">{t('tray.run.notFound')}</p>
          <p className="m-0 mx-auto mt-1 max-w-[60ch] text-fg-muted">{t('tray.run.notFoundHint', { count: FIND_LIMIT })}</p>
        </div>
      )}
    </Dialog>
  );
}

const when = (iso?: string | null) => (iso ? formatDateTime(new Date(iso)) : undefined);

function RunView({ run, worker, workerName, now }: { run: TrayRun; worker: TrayWorker | undefined; workerName: string; now: number }) {
  /** The log's first error line: the reason, for a failed run whose worker reported none. */
  const [firstError, setFirstError] = useState<string | null>(null);
  /** Chosen in the run's diagram or table: the log shows its lines (CWDI-249). */
  const [part, setPart] = useState<ChosenPart | null>(null);
  const noLogs = noLogsReason(worker);
  /** Tray gave it up (CWDI-340): the worker has nothing of it any more, so it isn't asked. */
  const lost = run.state === 'lost';
  // Tray's list learns of a change with the worker's next heartbeat; the steps below come straight from the worker. The
  // same query as theirs, so the top can't say something else than they do.
  const live = useRunDetails(run, [], offersRunDetails(worker) && isActiveRun(run));

  // What Tray keeps is shown from the start. Whoever is reading the worker's log already isn't moved to the kept one,
  // unless the worker fails.
  const kept = useKeptLog(run);
  const [reading, setReading] = useState(isActiveRun(run));
  const [workerFailed, setWorkerFailed] = useState(false);
  const failed = useCallback(() => setWorkerFailed(true), []);
  if (!reading && kept.data && kept.data.state !== 'kept' && !noLogs) setReading(true);
  const deciding = !isActiveRun(run) && !reading && kept.isPending;
  const isKept = !isActiveRun(run) && kept.data?.state === 'kept' && (!reading || workerFailed);
  const asked = isActiveRun(run) && live.data && !live.error;
  const shown: TrayRun = asked ? { ...run, state: live.data.state } : run;
  const reason = errorText(run) || (run.state === 'failed' ? firstError : null);

  return (
    <div className="flex min-h-full flex-col gap-5">
      <div className="flex flex-wrap items-center gap-x-3 gap-y-1">
        <RunBadge run={shown} />
        {runUnreachable(shown, worker) && <UnreachableNote />}
        <span className="text-[16px] font-bold tabular-nums">{took(shown, now)}</span>
        {worker ? (
          <button type="button" onClick={() => goTo({ workerId: run.workerId })} className="text-accent hover:underline">
            {t('tray.run.onWorker', { name: workerName })}
          </button>
        ) : (
          <span className="text-fg-soft">{t('tray.run.onWorker', { name: workerName })}</span>
        )}
      </div>
      {offersRunControl(worker) && <RunControls run={shown} heartbeat={worker?.lastHeartbeatAt} askedAt={asked ? live.dataUpdatedAt : undefined} />}

      {reason ? (
        <section aria-labelledby="tray-run-why" className="rounded-control bg-danger-bg px-4 py-3 text-danger-fg">
          <div className="flex items-center gap-2">
            <h3 id="tray-run-why" className="m-0 flex-1 text-[14px] font-bold">{t(run.state === 'failed' ? 'tray.run.why' : lost ? 'tray.run.lost' : 'tray.run.error')}</h3>
            <CopyButton text={reason} label={t('tray.run.copyError')} />
          </div>
          <p className="m-0 mt-1 break-words whitespace-pre-wrap">{reason}</p>
        </section>
      ) : (
        run.state === 'failed' && <p className="m-0 rounded-control bg-danger-bg px-4 py-3 text-danger-fg">{t(noLogs ? 'tray.run.noReason' : 'tray.run.noReasonSeeLog')}</p>
      )}

      <Figures
        wide
        items={[
          [t('tray.run.kind'), t(`tray.queue.kind.${run.kind}`)],
          [t('tray.run.started'), when(run.startedAt)],
          [t('tray.run.ended'), when(run.endedAt)],
          [t('tray.run.startedBy'), t(run.trayJobId ? 'tray.run.tray' : 'tray.run.notTray')],
        ]}
      />

      {deciding ? null : isKept && kept.data?.details ? (
        <RunDetails key="kept" run={run} now={now} kept onChoose={setPart} />
      ) : lost ? null : offersRunDetails(worker) ? (
        <RunDetails run={run} now={now} onChoose={setPart} />
      ) : (
        !noLogs && <p className="m-0 text-[12.5px] text-fg-muted">{t('tray.run.noDetails')}</p>
      )}

      <section aria-labelledby="tray-run-log" className="flex min-h-[320px] flex-1 flex-col gap-2">
        <h3 id="tray-run-log" className="m-0 text-[14px] font-bold">{t('tray.run.log')}</h3>
        {kept.data && !isActiveRun(run) && <KeptNote kept={kept.data} />}
        {deciding ? (
          <p className="m-0 text-fg-muted">{t('tray.runLog.loading')}</p>
        ) : isKept ? (
          <RunLog key="kept" run={run} kept part={part} onFirstError={setFirstError} />
        ) : lost ? (
          !kept.data && <p className="m-0 text-fg-muted">{t('tray.runLog.errors.gone')}</p>
        ) : noLogs ? (
          <NoLogsNotice reason={noLogs} />
        ) : (
          <RunLog run={run} part={part} onFirstError={setFirstError} onFailed={failed} />
        )}
      </section>
    </div>
  );
}
