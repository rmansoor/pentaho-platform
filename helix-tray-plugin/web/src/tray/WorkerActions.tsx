import { useState } from 'react';
import { Button } from '@helix/ui';
import { useWorkerAction, type TrayWorker, type WorkerAction } from '../api/tray';
import { t } from '../i18n';

/** The one action that fits the worker's state, or none (PENDING waits for approval, CWDI-179). */
function actionFor(worker: TrayWorker): WorkerAction | null {
  if (worker.state === 'ONLINE' || worker.state === 'STALE') return 'drain';
  if (worker.state === 'DRAINING') return 'resume';
  if (worker.state === 'OFFLINE' || worker.state === 'DEREGISTERED') return 'remove';
  return null;
}

/**
 * Drain, resume or remove a worker (CWDI-177). Drain and remove ask first, in place: draining stops new jobs (the
 * worker finishes what it runs), and removing forgets the worker and its history in Tray.
 */
export function WorkerActions({ worker, onRemoved }: { worker: TrayWorker; onRemoved: () => void }) {
  const [confirming, setConfirming] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const run = useWorkerAction();
  const action = actionFor(worker);
  if (!action || worker.legacy) return null;

  const go = () => {
    setError(null);
    run.mutate(
      { action, id: worker.workerId },
      {
        onSuccess: () => {
          if (action === 'remove') onRemoved();
        },
        onError: (e) => setError(t('tray.actions.failed', { message: e instanceof Error ? e.message : String(e) })),
        onSettled: () => setConfirming(false),
      },
    );
  };

  return (
    <section aria-labelledby="tray-sheet-actions" className="flex flex-col gap-2">
      <h3 id="tray-sheet-actions" className="sr-only">{t('tray.actions.title')}</h3>
      {confirming ? (
        <div className="flex flex-col gap-2 rounded-card bg-bg p-3">
          <p className="m-0 text-[13px]">{t(action === 'remove' ? 'tray.actions.removeConfirm' : 'tray.actions.drainConfirm', { name: worker.name })}</p>
          <div className="flex gap-2">
            <Button
              size="sm"
              disabled={run.isPending}
              className={action === 'remove' ? 'bg-danger-bg text-danger-fg' : undefined}
              onClick={go}
            >
              {t(action === 'remove' ? 'tray.actions.removeDo' : 'tray.actions.drainDo')}
            </Button>
            <Button size="sm" variant="ghost" onClick={() => setConfirming(false)}>
              {t('tray.actions.keep')}
            </Button>
          </div>
        </div>
      ) : (
        <div className="flex items-center gap-3">
          <Button size="sm" disabled={run.isPending} onClick={() => (action === 'resume' ? go() : setConfirming(true))}>
            {t(`tray.actions.${action}`)}
          </Button>
          <p className="m-0 text-[12.5px] text-fg-muted">{t(`tray.actions.${action}Hint`)}</p>
        </div>
      )}
      {error && <p role="alert" className="m-0 text-[12.5px] text-danger-fg">{error}</p>}
    </section>
  );
}
