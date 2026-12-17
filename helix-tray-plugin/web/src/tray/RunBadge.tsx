import { cn } from '@helix/ui';
import type { RunState, TrayRun } from '../api/tray';
import { t } from '../i18n';
import { duration } from './format';

/** Badge colours per run state; failures in the danger tone, runs in progress in the success tone. */
const RUN_TONE: Record<RunState, string> = {
  waiting: 'bg-divider text-fg-soft',
  running: 'bg-success-bg text-success-fg',
  paused: 'bg-warning-bg text-warning-fg',
  stopped: 'bg-warning-bg text-warning-fg',
  finished: 'bg-divider text-fg-soft',
  failed: 'bg-danger-bg text-danger-fg',
};

export function StateBadge({ state, title, label }: { state: RunState; title?: string; label?: string }) {
  return (
    <span className={cn('inline-flex h-6 shrink-0 items-center rounded-full px-2.5 text-[12px] font-bold', RUN_TONE[state])} title={title}>
      {label ?? t(`tray.runs.state.${state}`)}
    </span>
  );
}

export function RunBadge({ run }: { run: TrayRun }) {
  return <StateBadge state={run.state} title={run.status} />;
}

/** How long the run took, or has been running. */
export function took(run: TrayRun, now: number): string {
  if (run.durationMs != null) return duration(run.durationMs / 1000);
  if (run.state === 'running' && run.startedAt) return t('tray.runs.runningFor', { time: duration((now - Date.parse(run.startedAt)) / 1000) });
  return '—';
}
