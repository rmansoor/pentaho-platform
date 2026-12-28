/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { useCallback, useEffect, useRef, useState } from 'react';
import { useQuery } from '@tanstack/react-query';
import { cancelJob, getJobsConfig, jobContentUrl, jobStatus, startJob, type JobStatus } from '../../api/report-jobs';
import { reportUrl, type ReportValues } from '../../api/reports';

/** What the viewer shows for a run (CWBA-365). */
/**
 * The reporting engine's reason for a failed run is its own text ("Failed to parse query", a formula error naming the
 * model's internal ids). Readers get a plain sentence instead (CWBA-904); the engine's text stays in the server log,
 * and administrators can still read it under Technical details. A failure getting the report's data most often means
 * the report uses fields or data the reader may not see.
 */
export function runFailureKey(message: string): 'files.report.noData' | 'files.report.tooLong' | 'files.report.runFailed' {
  if (/timed? ?out|timeout/i.test(message)) return 'files.report.tooLong';
  return /parse (the )?query|SqlOpenFormula|PentahoMetadata|MetadataQuery|ReportDataFactory/i.test(message) ? 'files.report.noData' : 'files.report.runFailed';
}

export type RunView =
  /** The server has no background runs: the frame loads the report itself, as before. */
  | { kind: 'direct'; src: string }
  /** Running: progress once it has gone on long enough to be worth showing. */
  | { kind: 'running'; status: JobStatus | null; showProgress: boolean }
  | { kind: 'done'; src: string; rowLimitReached: boolean }
  | { kind: 'failed'; message: string }
  | { kind: 'cancelled' };

export interface RunRequest {
  values: ReportValues;
  format: string;
  page: number;
  nonce: number;
}

const sleep = (ms: number) => new Promise((r) => setTimeout(r, ms));

/**
 * Runs the report in the background (the reporting plugin's jobs, as the classic viewer did) so
 * progress shows and the run can be cancelled; on a server without them, the frame loads it directly.
 * A run that is replaced (new values, page, format) or left (the tab closes) is cancelled on the server.
 */
export function useReportRun(file: string, run: RunRequest | null) {
  const config = useQuery({ queryKey: ['report-jobs-config'], queryFn: ({ signal }) => getJobsConfig(signal), staleTime: Infinity, retry: false });
  const [view, setView] = useState<RunView | null>(null);
  const stop = useRef<(() => void) | null>(null);
  const key = run ? JSON.stringify([run.values, run.format, run.page, run.nonce]) : null;

  useEffect(() => {
    stop.current = null;
    if (!run) {
      setView(null);
      return;
    }
    if (config.isPending) {
      setView({ kind: 'running', status: null, showProgress: false });
      return;
    }
    if (!config.data?.async) {
      const src = reportUrl(file, run.values, { format: run.format, page: run.page });
      setView({ kind: 'direct', src: run.nonce ? `${src}&_=${run.nonce}` : src });
      return;
    }
    const { pollMs, showProgressAfterMs } = config.data;
    let alive = true;
    let id: string | null = null;
    let ended = false;
    setView({ kind: 'running', status: null, showProgress: showProgressAfterMs === 0 });
    const reveal = setTimeout(() => alive && setView((v) => (v?.kind === 'running' ? { ...v, showProgress: true } : v)), showProgressAfterMs);
    const end = (next: RunView) => {
      ended = true;
      alive = false;
      clearTimeout(reveal);
      setView(next);
    };
    stop.current = () => {
      if (id) void cancelJob(id);
      end({ kind: 'cancelled' });
    };
    void (async () => {
      try {
        id = await startJob(file, run.values, { format: run.format, page: run.page });
        if (!alive) {
          void cancelJob(id);
          return;
        }
        while (alive) {
          const status = await jobStatus(id);
          if (!alive) return;
          if (status.state === 'FINISHED') return end({ kind: 'done', src: `${jobContentUrl(id)}?_=${Date.now()}`, rowLimitReached: status.rowLimitReached });
          if (status.state === 'FAILED') return end({ kind: 'failed', message: status.error ?? '' });
          if (status.state === 'CANCELED') return end({ kind: 'cancelled' });
          setView((v) => ({ kind: 'running', status, showProgress: v?.kind === 'running' && v.showProgress }));
          await sleep(pollMs);
        }
      } catch (e) {
        if (alive) end({ kind: 'failed', message: (e as Error).message });
      }
    })();
    return () => {
      alive = false;
      clearTimeout(reveal);
      if (id && !ended) void cancelJob(id);
    };
    // The run is identified by its key; `run` itself is a new object on every render.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [key, file, config.isPending, config.data]);

  const cancel = useCallback(() => stop.current?.(), []);
  return { view, cancel };
}
