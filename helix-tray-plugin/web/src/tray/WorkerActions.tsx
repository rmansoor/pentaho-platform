/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { useState } from 'react';
import { Button } from '@helix/ui';
import { useWorkerAction, useWorkerReachable, type TrayWorker, type WorkerAction } from '../api/tray';
import { t } from '../i18n';
import { formatClock } from '../ui/format';

/**
 * The actions that fit the worker's state. A worker that is shutting down can't be resumed (Tray refuses it) and gets no
 * new jobs anyway, so there is nothing to drain or resume; only an approval still counts, for when it is back.
 */
function actionsFor(worker: TrayWorker): WorkerAction[] {
  if (worker.state === 'PENDING') return ['approve', 'reject'];
  if (worker.shuttingDown) return [];
  if (worker.state === 'ONLINE' || worker.state === 'STALE') return ['drain'];
  if (worker.state === 'DRAINING') return ['resume'];
  if (worker.state === 'OFFLINE' || worker.state === 'DEREGISTERED') return ['remove'];
  return [];
}

/** Resume undoes a drain and needs no second click; the others ask first, in place. */
const ASKS: Record<WorkerAction, boolean> = { drain: true, resume: false, remove: true, approve: true, reject: true, clearRest: false, restart: true };

/** States in which a restart from here can reach the worker; an OFFLINE one only when it still answers (CWDI-459). */
const RESTARTABLE = new Set<TrayWorker['state']>(['ONLINE', 'STALE', 'DRAINING']);
export const RESTART_CAPABILITY = 'worker-restart';

const CONFIRM = {
  drain: 'tray.actions.drainConfirm',
  remove: 'tray.actions.removeConfirm',
  approve: 'tray.actions.approveConfirm',
  reject: 'tray.actions.rejectConfirm',
  restart: 'tray.actions.restartConfirm',
} as const;
const DO = {
  drain: 'tray.actions.drainDo',
  remove: 'tray.actions.removeDo',
  approve: 'tray.actions.approveDo',
  reject: 'tray.actions.rejectDo',
  restart: 'tray.actions.restartDo',
} as const;
const DANGER = new Set<WorkerAction>(['remove', 'reject', 'restart']);

/**
 * What an admin can do with a worker: drain, resume or remove it (CWDI-177), and approve or reject a pending one
 * (CWDI-179). Drain stops new jobs (the worker finishes what it runs); remove and reject forget the worker in Tray.
 * Restart (CWDI-459) stops its runs and starts it again in place, also when it is offline in Tray but still answers.
 */
export function WorkerActions({ worker, onRemoved }: { worker: TrayWorker; onRemoved: () => void }) {
  const [confirming, setConfirming] = useState<Exclude<WorkerAction, 'resume' | 'clearRest'> | null>(null);
  const [error, setError] = useState<string | null>(null);
  const run = useWorkerAction();
  const actions = actionsFor(worker);
  const resting = worker.resting && !worker.legacy ? worker.resting : null;
  // CWDI-459: restart in place, for a worker whose plugin can, and that Tray can reach
  const canRestart = !worker.legacy && (worker.capabilities ?? []).includes(RESTART_CAPABILITY);
  const offline = worker.state === 'OFFLINE';
  const reachable = useWorkerReachable(worker.workerId, canRestart && offline && !worker.restart?.restarting);
  const answersOffline = offline && reachable.data?.reachable === true;
  const restarting = worker.restart?.restarting ? worker.restart : null;
  const note = worker.restart?.note ?? null;
  const offerRestart = !worker.legacy && !worker.shuttingDown && !restarting && (RESTARTABLE.has(worker.state) || (canRestart && answersOffline));
  if ((actions.length === 0 && !worker.shuttingDown && !resting && !offerRestart && !restarting && !note) || worker.legacy) return null;

  const go = (action: WorkerAction) => {
    setError(null);
    run.mutate(
      { action, id: worker.workerId },
      {
        onSuccess: () => {
          if (action === 'remove' || action === 'reject') onRemoved();
        },
        onError: (e) => setError(t('tray.actions.failed', { message: e instanceof Error ? e.message : String(e) })),
        onSettled: () => setConfirming(null),
      },
    );
  };

  return (
    <section aria-labelledby="tray-sheet-actions" className="flex flex-col gap-2">
      <h3 id="tray-sheet-actions" className="sr-only">{t('tray.actions.title')}</h3>
      {worker.shuttingDown && <p className="m-0 rounded-control bg-accent-soft px-3 py-2 text-[12.5px] text-accent">{t('tray.actions.shuttingDown')}</p>}
      {resting && (
        <div className="flex flex-col gap-2 rounded-control bg-danger-bg px-3 py-2 text-[12.5px] text-danger-fg">
          <p className="m-0 font-semibold">{t('tray.actions.resting', { until: formatClock(new Date(resting.until)), count: resting.failures })}</p>
          <p className="m-0">{t('tray.actions.restingHint')}</p>
          {resting.lastFailure && <p className="m-0 break-words font-mono text-[11.5px]">{t('tray.actions.restingLast', { failure: resting.lastFailure })}</p>}
          <div className="flex items-center gap-3">
            <Button size="sm" disabled={run.isPending} onClick={() => go('clearRest')}>
              {t('tray.actions.clearRest')}
            </Button>
            <span className="text-fg-muted">{t('tray.actions.clearRestHint')}</span>
          </div>
        </div>
      )}
      {restarting && (
        <p className="m-0 rounded-control bg-accent-soft px-3 py-2 text-[12.5px] text-accent">
          {t('tray.actions.restarting', {
            who: restarting.requestedBy ?? t('tray.actions.anAdmin'),
            at: restarting.requestedAt ? formatClock(new Date(restarting.requestedAt)) : '',
          })}
        </p>
      )}
      {note && (
        <div className="flex flex-col gap-1 rounded-control bg-danger-bg px-3 py-2 text-[12.5px] text-danger-fg">
          <p className="m-0 font-semibold">{note}</p>
          <p className="m-0">{t('tray.actions.restartNoteHint')}</p>
        </div>
      )}
      {answersOffline && !confirming && <p className="m-0 text-[12.5px] text-fg-muted">{t('tray.actions.offlineAnswers')}</p>}
      {actions.length === 0 && !offerRestart ? null : confirming ? (
        <div className="flex flex-col gap-2 rounded-card bg-bg p-3">
          <p className="m-0 text-[13px]">{t(CONFIRM[confirming], { name: worker.name, count: worker.snapshot?.runningCount ?? 0 })}</p>
          <div className="flex gap-2">
            <Button
              size="sm"
              disabled={run.isPending}
              className={DANGER.has(confirming) ? 'bg-danger-bg text-danger-fg' : undefined}
              onClick={() => go(confirming)}
            >
              {t(DO[confirming])}
            </Button>
            <Button size="sm" variant="ghost" onClick={() => setConfirming(null)}>
              {t('tray.actions.keep')}
            </Button>
          </div>
        </div>
      ) : (
        <div className="flex flex-wrap items-center gap-3">
          {actions.map((a) => (
            <Button key={a} size="sm" disabled={run.isPending} onClick={() => (a === 'resume' || a === 'clearRest' || !ASKS[a] ? go(a) : setConfirming(a as Exclude<WorkerAction, 'resume' | 'clearRest'>))}>
              {t(`tray.actions.${a}`)}
            </Button>
          ))}
          {offerRestart && (
            <Button size="sm" disabled={run.isPending || !canRestart} onClick={() => setConfirming('restart')}>
              {t('tray.actions.restart')}
            </Button>
          )}
          {actions.length > 0 && (
            <p className="m-0 text-[12.5px] text-fg-muted">{t(`tray.actions.${actions[0] as Exclude<WorkerAction, 'reject' | 'clearRest' | 'restart'>}Hint`)}</p>
          )}
          {offerRestart && (
            <p className="m-0 basis-full text-[12.5px] text-fg-muted">{t(canRestart ? 'tray.actions.restartHint' : 'tray.actions.restartUnsupported')}</p>
          )}
        </div>
      )}
      {error && <p role="alert" className="m-0 text-[12.5px] text-danger-fg">{error}</p>}
    </section>
  );
}
