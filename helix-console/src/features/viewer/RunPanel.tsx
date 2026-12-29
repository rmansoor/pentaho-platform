/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { useRef, useState, type ReactNode } from 'react';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { FileText, Play, RotateCw, Square } from 'lucide-react';
import { Button } from '@helix/ui';
import { ApiError } from '../../api/http';
import { LOG_LINES, pipelineRuns, RunRefused, type PipelineRun, type RunsStatus, type RunState } from '../../api/pipeline-runs';
import { displayFolder } from '../files/columns';
import { formatDateTime } from '../files/format';
import { runs as texts } from '../../i18n/en/runs';
import { t } from '../../i18n';

type ReasonKey = keyof typeof texts.reasons;

/** The reason in words: ours for a code we know, else the server's sentence. */
function reasonText(code?: string | null, reason?: string | null): string {
  if (code && code in texts.reasons) return t(`runs.reasons.${code as ReasonKey}`);
  return reason || t('runs.reasons.other');
}

const TONE: Record<RunState, string> = {
  WAITING: 'bg-warning-bg text-warning-fg',
  PREPARING: 'bg-divider text-fg-soft',
  RUNNING: 'bg-accent-soft text-accent',
  PAUSED: 'bg-warning-bg text-warning-fg',
  STOPPING: 'bg-warning-bg text-warning-fg',
  FINISHED: 'bg-success-bg text-success-fg',
  FAILED: 'bg-danger-bg text-danger-fg',
  STOPPED: 'bg-warning-bg text-warning-fg',
  LOST: 'bg-danger-bg text-danger-fg',
  EXPIRED: 'bg-danger-bg text-danger-fg',
};

const Row = ({ label, children }: { label: string; children: ReactNode }) => (
  <>
    <dt className="text-fg-muted">{label}</dt>
    <dd className="m-0 min-w-0 break-words">{children}</dd>
  </>
);

const Problem = ({ children }: { children: ReactNode }) => (
  <p role="alert" className="m-0 rounded-control bg-danger-bg px-3 py-2 text-danger-fg">
    {children}
  </p>
);

export interface RunPanelProps {
  path: string;
  status: RunsStatus;
  /** Parameter values from the address: a link can set them, so they are shown before anything runs. */
  values?: Record<string, string[]>;
  /** The run this page shows; kept in the address, so that a reload shows it again instead of starting another. */
  runId?: string;
  onRun: (id: string) => void;
}

/**
 * Runs a transformation or job on a worker and shows how it goes (CWDI-326), in place of the plugin's page, which ran
 * the file by being opened. Nothing runs before somebody presses Run.
 */
export function RunPanel({ path, status, values = {}, runId, onRun }: RunPanelProps) {
  const queryClient = useQueryClient();
  const job = path.toLowerCase().endsWith('.kjb');
  const parameters = Object.fromEntries(Object.entries(values).map(([name, v]) => [name, v.at(-1) ?? '']));
  // One id for one intended run: pressing again after a lost answer gives the same run.
  const request = useRef<string | null>(null);

  const run = useQuery({
    queryKey: ['pipeline-runs', runId],
    queryFn: ({ signal }) => pipelineRuns.get(runId!, signal),
    enabled: !!runId,
    // until it has ended; a failed call doesn't end the watching
    refetchInterval: (query) => (query.state.data?.ended || isGone(query.state.error) ? false : 2_000),
    staleTime: 0,
  });
  const start = useMutation({
    mutationFn: () => pipelineRuns.start(path, parameters, (request.current ??= crypto.randomUUID())),
    onSuccess: (started) => {
      request.current = null;
      queryClient.setQueryData(['pipeline-runs', started.id], started);
      onRun(started.id);
    },
    onError: (e) => {
      // refused: nothing runs, so the next press is a new one
      if (e instanceof RunRefused) request.current = null;
    },
  });
  const stop = useMutation({
    mutationFn: () => pipelineRuns.stop(runId!),
    onSettled: () => queryClient.invalidateQueries({ queryKey: ['pipeline-runs', runId] }),
  });

  const current = runId ? run.data : undefined;
  const canStart = status.enabled && status.ready;
  const startButton = (label: string) => (
    <Button variant="primary" icon={<Play size={15} aria-hidden="true" />} disabled={!canStart || start.isPending} onClick={() => start.mutate()}>
      {start.isPending ? t('runs.starting') : label}
    </Button>
  );

  return (
    <section aria-label={t(job ? 'runs.title.job' : 'runs.title.transformation')} className="mx-auto flex h-full max-w-[860px] flex-col gap-5 overflow-auto px-4 py-8 md:px-8">
      {!runId && (
        <div>
          <h2 className="m-0 text-[18px] font-bold">{t(job ? 'runs.title.job' : 'runs.title.transformation')}</h2>
          <p className="m-0 mt-1 text-fg-muted">{t('runs.intro')}</p>
        </div>
      )}

      <dl className="m-0 grid grid-cols-[max-content_minmax(0,1fr)] gap-x-6 gap-y-2">
        <Row label={t('runs.file')}>
          {displayFolder(path.slice(0, path.lastIndexOf('/')) || '/')} / {path.slice(path.lastIndexOf('/') + 1)}
        </Row>
        {current && <RunFacts run={current} />}
      </dl>

      {Object.keys(parameters).length > 0 && !current && (
        <div className="rounded-card border border-border p-4">
          <h3 className="m-0 text-[14px] font-bold">{t('runs.values')}</h3>
          <p className="m-0 mt-1 text-fg-muted">{t('runs.valuesHint')}</p>
          <dl className="m-0 mt-3 grid grid-cols-[max-content_minmax(0,1fr)] gap-x-6 gap-y-1">
            {Object.entries(parameters).map(([name, value]) => (
              <Row key={name} label={name}>
                {value || '—'}
              </Row>
            ))}
          </dl>
        </div>
      )}

      {runId && run.isPending && <p className="m-0 text-fg-muted">{t('common.loading')}</p>}
      {runId && run.isError && <Problem>{isGone(run.error) ? t('runs.notFound') : t('runs.loadFailed')}</Problem>}
      {start.isError && (
        <Problem>{start.error instanceof RunRefused ? t('runs.unavailable', { reason: reasonText(start.error.code, start.error.message) }) : start.error.message}</Problem>
      )}
      {!canStart && (!runId || current?.ended) && <Problem>{t('runs.unavailable', { reason: reasonText(status.reasonCode, status.reason) })}</Problem>}

      <div className="flex flex-wrap gap-2">
        {!runId && startButton(t('runs.run'))}
        {(current?.ended || (runId && isGone(run.error))) && startButton(t('runs.runAgain'))}
        {current && !current.ended && (
          <Button icon={<Square size={14} aria-hidden="true" />} disabled={stop.isPending || current.state === 'STOPPING'} onClick={() => stop.mutate()}>
            {stop.isPending || current.state === 'STOPPING' ? t('runs.stopping') : t('runs.stop')}
          </Button>
        )}
      </div>

      {current && <RunLog key={current.id} id={current.id} />}
    </section>
  );
}

const isGone = (e: unknown) => e instanceof ApiError && e.status === 404;

function RunFacts({ run }: { run: PipelineRun }) {
  const ended = run.state in texts.ended ? t(`runs.ended.${run.state as keyof typeof texts.ended}`) : null;
  return (
    <>
      <Row label={t('runs.state')}>
        <span role="status" className="flex flex-col items-start gap-1">
          <span className={`rounded-control px-2 py-0.5 text-[13px] font-semibold ${TONE[run.state]}`}>{t(`runs.states.${run.state}`)}</span>
          {(run.reasonCode || run.reason) && <span>{reasonText(run.reasonCode, run.reason)}</span>}
          {ended && <span>{ended}</span>}
        </span>
      </Row>
      <Row label={t('runs.submitted')}>{t('runs.submittedValue', { user: run.user, when: formatDateTime(run.submittedAt) ?? '—' })}</Row>
      {run.startedAt && <Row label={t('runs.began')}>{formatDateTime(run.startedAt)}</Row>}
      {run.endedAt && <Row label={t('runs.finishedAt')}>{formatDateTime(run.endedAt)}</Row>}
      {run.worker && <Row label={t('runs.worker')}>{run.worker}</Row>}
      <Row label={t('runs.id')}>
        <code className="text-[13px]">{run.id}</code>
      </Row>
    </>
  );
}

/** Loaded when somebody asks, never by itself: the server records each read. */
function RunLog({ id }: { id: string }) {
  const [open, setOpen] = useState(false);
  const log = useMutation({ mutationFn: () => pipelineRuns.log(id) });
  return (
    <div className="flex flex-col gap-2">
      <div className="flex flex-wrap gap-2">
        <Button
          size="sm"
          icon={<FileText size={15} aria-hidden="true" />}
          aria-expanded={open}
          onClick={() => {
            if (!open) log.mutate();
            setOpen(!open);
          }}
        >
          {t(open ? 'runs.hideLog' : 'runs.showLog')}
        </Button>
        {open && (
          <Button size="sm" variant="ghost" icon={<RotateCw size={15} aria-hidden="true" />} disabled={log.isPending} onClick={() => log.mutate()}>
            {t('runs.refreshLog')}
          </Button>
        )}
      </div>
      {open && (
        <>
          <p className="m-0 text-[13px] text-fg-muted">{t('runs.logNote', { lines: LOG_LINES })}</p>
          {log.isError ? (
            <Problem>{t('runs.logFailed')}</Problem>
          ) : log.data === undefined ? (
            <p className="m-0 text-fg-muted">{t('common.loading')}</p>
          ) : (
            <pre tabIndex={0} role="region" aria-label={t('runs.log')} className="m-0 max-h-[50vh] overflow-auto rounded-card border border-border bg-bg p-3 text-[12.5px] whitespace-pre-wrap">
              {log.data || t('runs.logEmpty')}
            </pre>
          )}
        </>
      )}
    </div>
  );
}
