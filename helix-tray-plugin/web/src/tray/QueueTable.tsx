/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { useState } from 'react';
import { Button, Card, cn } from '@helix/ui';
import { useCancelJob, type JobExpectation, type TrayJob, type TrayWorker } from '../api/tray';
import { t } from '../i18n';
import { formatSize } from '../ui/format';
import { ago, duration, errorText, jobStateLabel, span } from './format';

/** Badge colours per job state, in the workers' tone family. */
const JOB_TONE: Record<string, string | undefined> = {
  QUEUED: 'bg-divider text-fg-soft',
  DISPATCHED: 'bg-accent-soft text-accent',
  RUNNING: 'bg-success-bg text-success-fg',
};

/** Seconds from an instant to now, never negative. */
const since = (at: string | null, now: number) => (at ? Math.max(0, Math.round((now - Date.parse(at)) / 1000)) : null);

/** Queued: how long it has waited. Dispatched: since it was sent. Running: since it started. */
function timing(job: TrayJob, now: number): string {
  if (job.state === 'RUNNING') {
    const s = since(job.startedAt ?? job.dispatchedAt, now);
    return s === null ? '—' : t('tray.queue.runningFor', { time: duration(s) });
  }
  if (job.state === 'DISPATCHED') {
    const s = since(job.dispatchedAt, now);
    return s === null ? '—' : t('tray.queue.sent', { time: ago(s) });
  }
  const s = since(job.submittedAt, now);
  return s === null ? '—' : t('tray.queue.waiting', { time: duration(s) });
}

/**
 * What Tray expects from the pipeline's past runs (CWDI-333, CWDI-336): the usual time, and, when Tray could measure
 * them, memory and processor time, always called an estimate.
 */
function Expected({ e }: { e: JobExpectation }) {
  const time = t('tray.queue.expected.time', { typical: span(e.durationMs), most: span(e.p90DurationMs) });
  const usage =
    e.heapBytes != null && e.cpuMs != null
      ? t('tray.queue.expected.usage', { memory: formatSize(e.heapBytes), cpu: span(e.cpuMs) })
      : null;
  return (
    <span className="mt-0.5 block text-[11.5px] text-fg-muted" title={t('tray.queue.expected.basis', { runs: e.basedOnRuns })}>
      {time}
      {usage && <span className="block">{usage}</span>}
    </span>
  );
}

/** A queued job's probable wait (CWDI-336), as a range; Tray never promises a start time. */
function waitText(w: NonNullable<TrayJob['expectedWait']>): string {
  if (w.maxMs == null) return w.minMs > 0 ? t('tray.queue.wait.atLeast', { min: span(w.minMs) }) : '';
  if (w.maxMs < 1000) return t('tray.queue.wait.now');
  if (span(w.minMs) === span(w.maxMs)) return t('tray.queue.wait.about', { time: span(w.maxMs) });
  return t('tray.queue.wait.range', { min: span(w.minMs), max: span(w.maxMs) });
}

/** Why the job is where it is: Tray's placement note, or that the next dispatch pass will place it. */
function reason(job: TrayJob): { text: string; waiting: boolean } {
  if (job.placement?.startsWith('waiting: ')) return { text: job.placement.slice('waiting: '.length), waiting: true };
  if (job.placement) return { text: job.placement, waiting: false };
  return { text: t('tray.queue.nextPass'), waiting: false };
}

function CancelCell({ job, onError }: { job: TrayJob; onError: (message: string | null) => void }) {
  const [confirming, setConfirming] = useState(false);
  const cancel = useCancelJob();
  if (!confirming) {
    return (
      <Button size="sm" onClick={() => setConfirming(true)} aria-label={t('tray.queue.cancelJob', { name: job.name })}>
        {t('tray.queue.cancel')}
      </Button>
    );
  }
  return (
    <div className="flex items-center gap-1.5">
      <Button
        size="sm"
        disabled={cancel.isPending}
        className="bg-danger-bg text-danger-fg"
        aria-label={t('tray.queue.confirmJob', { name: job.name })}
        onClick={() => {
          onError(null);
          cancel.mutate(job.jobId, {
            onError: (e) => onError(t('tray.queue.cancelFailed', { name: job.name, message: e instanceof Error ? e.message : String(e) })),
            onSettled: () => setConfirming(false),
          });
        }}
      >
        {job.state === 'QUEUED' ? t('tray.queue.confirm') : t('tray.queue.confirmStop')}
      </Button>
      <Button size="sm" variant="ghost" onClick={() => setConfirming(false)}>
        {t('tray.queue.keep')}
      </Button>
    </div>
  );
}

/**
 * Tray's queue (CWDI-191): every job that hasn't ended, queued ones first in the order Tray will send them. Each row
 * says where the job runs or why it is still waiting, and an admin can cancel it; Tray stops it on Carte if a worker
 * already holds it.
 */
export function QueueTable({ jobs, workers, now }: { jobs: TrayJob[]; workers: TrayWorker[]; now: number }) {
  const [error, setError] = useState<string | null>(null);
  const names = new Map(workers.map((w) => [w.workerId, w.name]));
  const queued = jobs.filter((j) => j.state === 'QUEUED').length;
  const held = jobs.length - queued;

  return (
    <Card className="overflow-hidden">
      <div className="flex flex-wrap items-baseline gap-3 border-b border-divider px-[18px] py-3">
        <h2 className="m-0 text-[15px] font-bold">{t('tray.queue.title')}</h2>
        <p className="m-0 text-[12.5px] text-fg-muted">{t('tray.queue.counts', { queued, held })}</p>
      </div>
      {error && (
        <p role="alert" className="m-0 border-b border-divider bg-danger-bg px-[18px] py-2 text-danger-fg">
          {error}
        </p>
      )}
      {jobs.length === 0 ? (
        <div className="px-[18px] py-10 text-center">
          <p className="m-0 font-semibold">{t('tray.queue.empty')}</p>
          <p className="m-0 mx-auto mt-1 max-w-[60ch] text-fg-muted">{t('tray.queue.emptyHint')}</p>
        </div>
      ) : (
        <div className="overflow-x-auto">
          <table className="w-full min-w-[980px] border-collapse text-left">
            <caption className="sr-only">{t('tray.queue.title')}</caption>
            <thead>
              <tr className="whitespace-nowrap text-[12.5px] font-semibold text-fg-muted">
                <th scope="col" className="px-[18px] py-2.5 font-semibold">{t('tray.queue.columns.job')}</th>
                <th scope="col" className="px-3 py-2.5 font-semibold">{t('tray.queue.columns.state')}</th>
                <th scope="col" className="px-3 py-2.5 font-semibold">{t('tray.queue.columns.priority')}</th>
                <th scope="col" className="px-3 py-2.5 font-semibold">{t('tray.queue.columns.worker')}</th>
                <th scope="col" className="px-3 py-2.5 font-semibold">{t('tray.queue.columns.time')}</th>
                <th scope="col" className="px-3 py-2.5 font-semibold">{t('tray.queue.columns.reason')}</th>
                <th scope="col" className="px-3 py-2.5 font-semibold">{t('tray.queue.columns.attempts')}</th>
                <th scope="col" className="px-[18px] py-2.5 font-semibold"><span className="sr-only">{t('tray.queue.columns.actions')}</span></th>
              </tr>
            </thead>
            <tbody>
              {jobs.map((j) => {
                const r = reason(j);
                return (
                  <tr key={j.jobId} className="border-t border-divider align-middle hover:bg-bg">
                    <th scope="row" className="px-[18px] py-2.5 font-normal">
                      <span className="block font-semibold text-fg">{j.name}</span>
                      <span className="block max-w-[260px] truncate font-mono text-[11.5px] text-fg-muted" title={j.source.path}>
                        {t(`tray.queue.kind.${j.kind}`)} · {j.source.path}
                      </span>
                    </th>
                    <td className="px-3 py-2.5">
                      <span className={cn('inline-flex h-6 items-center rounded-full px-2.5 text-[12px] font-bold', JOB_TONE[j.state] ?? 'bg-divider text-fg-soft')}>
                        {jobStateLabel(j.state)}
                      </span>
                    </td>
                    <td className="px-3 py-2.5 tabular-nums">{j.priority}</td>
                    <td className="whitespace-nowrap px-3 py-2.5 text-[12.5px]">
                      {j.workerId ? (names.get(j.workerId) ?? <span className="font-mono">{j.workerId}</span>) : <span className="text-fg-muted">—</span>}
                    </td>
                    <td className="whitespace-nowrap px-3 py-2.5 text-[12.5px] text-fg-soft" title={j.submittedAt}>
                      {timing(j, now)}
                      {j.state === 'QUEUED' && j.expectedWait && waitText(j.expectedWait) && (
                        <span className="mt-0.5 block text-[11.5px] text-fg-soft" title={t('tray.queue.wait.basis')}>
                          {waitText(j.expectedWait)}
                        </span>
                      )}
                      {j.expected && <Expected e={j.expected} />}
                    </td>
                    <td className={cn('max-w-[340px] px-3 py-2.5 text-[12.5px]', r.waiting ? 'text-warning-fg' : 'text-fg-soft')}>
                      {r.text}
                      {errorText(j) && <span className="mt-1 block break-words text-danger-fg">{t('tray.queue.before', { error: errorText(j)! })}</span>}
                    </td>
                    <td className="px-3 py-2.5 tabular-nums text-[12.5px]">{t('tray.queue.attemptsOf', { done: j.attempts, max: j.maxAttempts })}</td>
                    <td className="px-[18px] py-2.5">
                      <CancelCell job={j} onError={setError} />
                    </td>
                  </tr>
                );
              })}
            </tbody>
          </table>
        </div>
      )}
    </Card>
  );
}
