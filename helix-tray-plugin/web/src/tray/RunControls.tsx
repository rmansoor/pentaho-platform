import { useLayoutEffect, useRef, useState } from 'react';
import { Pause, Play, Square } from 'lucide-react';
import { Button } from '@helix/ui';
import { ApiError } from '../api/http';
import { isActiveRun, useRunControl, type RunAction, type RunControl, type RunState, type TrayRun } from '../api/tray';
import { t, type MessageKey } from '../i18n';

const ACTIONS = {
  stop: { icon: Square, label: 'tray.control.stop', ask: 'tray.control.stopAsk', go: 'tray.control.stopDo' },
  pause: { icon: Pause, label: 'tray.control.pause', ask: 'tray.control.pauseAsk', go: 'tray.control.pauseDo' },
  resume: { icon: Play, label: 'tray.control.resume', ask: 'tray.control.resumeAsk', go: 'tray.control.resumeDo' },
} as const;

/** Refused, or never sent: the run goes on as it was. */
const NOT_DONE: Record<string, MessageKey> = {
  unknown_run: 'tray.control.errors.gone',
  unknown_worker: 'tray.control.errors.gone',
  run_gone: 'tray.control.errors.gone',
  run_control_unsupported: 'tray.control.errors.unsupported',
  run_control_unavailable: 'tray.control.errors.unavailable',
  worker_unreachable: 'tray.control.errors.unreachable',
  invalid_state: 'tray.control.errors.state',
  // A Tray from before CWDI-247 has no such endpoint.
  not_found: 'tray.control.errors.unsupported',
};

/** What went wrong. Unless it is sure that nothing happened, this says that nobody knows. */
function problem(error: unknown): string {
  if (error instanceof ApiError) {
    if (error.code && NOT_DONE[error.code]) return t(NOT_DONE[error.code]!);
    if (error.status === 401 || error.status === 403) return error.message;
  }
  return t('tray.control.errors.unknown');
}

/** What the worker said, in words. Never more than that. */
function told({ applied, state, jobCancelled }: RunControl): string {
  const text =
    state === 'stopping'
      ? t('tray.control.stopping')
      : !isActiveRun({ state })
        ? t('tray.control.ended', { state: t(`tray.runs.state.${state}`) })
        : applied && state !== 'waiting'
          ? t(state === 'paused' ? 'tray.control.paused' : 'tray.control.running')
          : t('tray.control.nothing', { state: t(`tray.runs.state.${state}`) });
  return jobCancelled ? `${text} ${t('tray.control.jobCancelled')}` : text;
}

/** How long the worker's answer counts for more than the list, which learns of it with the worker's next heartbeat. */
const ANSWER_MS = 30_000;

/**
 * Stop, pause and resume for the open run (CWDI-247). Each asks first. Afterwards this shows what the worker answered,
 * so a run that ended by itself isn't called stopped, and no answer isn't taken for a yes or a no.
 */
export function RunControls({ run, now }: { run: TrayRun; now: number }) {
  const [asking, setAsking] = useState<RunAction | null>(null);
  const [answer, setAnswer] = useState<(RunControl & { at: number }) | null>(null);
  const control = useRunControl();
  const box = useRef<HTMLDivElement>(null);
  /** The button to go to once the question is gone, or the question itself. Null: leave the focus alone. */
  const focus = useRef<RunAction | 'keep' | 'result' | null>(null);

  useLayoutEffect(() => {
    if (!focus.current) return;
    box.current?.querySelector<HTMLElement>(`[data-focus="${focus.current}"]`)?.focus();
    focus.current = null;
  });

  if (!isActiveRun(run)) return null;

  // A stop can't be taken back; anything else may have changed since.
  const fresh = answer && (answer.state === 'stopping' || now - answer.at < ANSWER_MS) ? answer : null;
  const state: RunState | 'stopping' = fresh?.state ?? run.state;
  const actions: RunAction[] = state === 'running' ? (run.kind === 'trans' ? ['pause', 'stop'] : ['stop']) : state === 'paused' ? ['resume', 'stop'] : [];

  const ask = (action: RunAction | null, then: RunAction | 'keep') => {
    focus.current = then;
    setAsking(action);
  };
  const go = (action: RunAction) => {
    setAnswer(null);
    control.mutate(
      { run, action },
      {
        onSuccess: (said) => {
          focus.current = 'result';
          setAnswer({ ...said, at: now });
        },
        onError: () => void (focus.current = action),
        onSettled: () => setAsking(null),
      },
    );
  };

  return (
    <div ref={box} className="flex w-full flex-col gap-2">
      {asking ? (
        <div role="group" aria-labelledby="tray-run-ask" className="flex flex-col gap-2 rounded-card bg-bg p-3">
          <p id="tray-run-ask" className="m-0 max-w-[70ch] text-[13px]">
            {t(ACTIONS[asking].ask, { name: run.name })}
            {asking === 'stop' && run.trayJobId && ` ${t('tray.control.stopAskJob')}`}
          </p>
          <div className="flex gap-2">
            <Button size="sm" disabled={control.isPending} className={asking === 'stop' ? 'bg-danger-bg text-danger-fg' : undefined} onClick={() => go(asking)}>
              {t(control.isPending ? 'tray.control.asking' : ACTIONS[asking].go)}
            </Button>
            <Button size="sm" variant="ghost" data-focus="keep" disabled={control.isPending} onClick={() => ask(null, asking)}>
              {t('tray.control.keep')}
            </Button>
          </div>
        </div>
      ) : (
        actions.length > 0 && (
          <div className="flex flex-wrap gap-2">
            {actions.map((a) => {
              const Icon = ACTIONS[a].icon;
              return (
                <Button key={a} size="sm" data-focus={a} icon={<Icon size={14} aria-hidden="true" />} onClick={() => ask(a, 'keep')}>
                  {t(ACTIONS[a].label)}
                </Button>
              );
            })}
          </div>
        )
      )}
      {/* Always there, so a screen reader hears the result. */}
      <p role="status" tabIndex={-1} data-focus="result" className="m-0 max-w-[70ch] text-[12.5px] text-fg-soft outline-none empty:hidden">
        {fresh && told(fresh)}
      </p>
      {control.isError && !asking && (
        <p role="alert" className="m-0 max-w-[70ch] rounded-control bg-warning-bg px-3 py-2 text-[12.5px] text-warning-fg">{problem(control.error)}</p>
      )}
    </div>
  );
}
