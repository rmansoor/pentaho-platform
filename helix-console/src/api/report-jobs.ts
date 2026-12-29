/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { z } from 'zod';
import { getJson, PLUGIN_ROOT, send, sendOk } from './http';
import { toPathId } from './repo';
import { reportQuery, type ReportValues } from './reports';

/*
 * The reporting plugin's background runs (CWBA-365), the ones the classic report viewer used: a run
 * reserves an id (POST /plugin/reporting/api/jobs/reserveId), starts (POST /api/repos/{file}/reportjob
 * with the report's form and that id), reports its progress (GET jobs/{id}/status), can be cancelled
 * (GET jobs/{id}/cancel), and its output is GET jobs/{id}/content once FINISHED.
 */

const JOBS = `${PLUGIN_ROOT}/reporting/api/jobs`;

const configSchema = z.object({
  supportAsync: z.boolean().nullish(),
  pollingIntervalMilliseconds: z.number().nullish(),
  dialogThresholdMilliseconds: z.number().nullish(),
});

export interface JobsConfig {
  /** Background runs are on: off, the viewer loads the report straight into its frame as before. */
  async: boolean;
  /** How often to ask for progress. */
  pollMs: number;
  /** How long a run goes before its progress is shown (quick reports never flash it). */
  showProgressAfterMs: number;
}

export async function getJobsConfig(signal?: AbortSignal): Promise<JobsConfig> {
  const c = await getJson(`${JOBS}/config`, configSchema, signal);
  return {
    async: c.supportAsync === true,
    pollMs: Math.max(200, c.pollingIntervalMilliseconds ?? 500),
    showProgressAfterMs: Math.max(0, c.dialogThresholdMilliseconds ?? 1500),
  };
}

export type JobState = 'QUEUED' | 'WORKING' | 'CONTENT_AVAILABLE' | 'FINISHED' | 'FAILED' | 'CANCELED' | 'SCHEDULED' | 'PRE_SCHEDULED';

const statusSchema = z.looseObject({
  status: z.string(),
  progress: z.number().nullish(),
  row: z.number().nullish(),
  totalRows: z.number().nullish(),
  generatedPage: z.number().nullish(),
  totalPages: z.number().nullish(),
  activity: z.string().nullish(),
  errorMessage: z.string().nullish(),
  isQueryLimitReached: z.boolean().nullish(),
});

export interface JobStatus {
  state: JobState;
  /** 0–100. */
  progress: number;
  row: number;
  totalRows: number;
  pages: number;
  /** A message key such as AsyncGeneratingContentTitle; null while the query runs. */
  activity: string | null;
  error: string | null;
  /** The report stopped at its row limit: not every row is shown. */
  rowLimitReached: boolean;
}

export function parseJobStatus(json: unknown): JobStatus {
  const s = statusSchema.parse(json);
  return {
    state: s.status as JobState,
    progress: Math.max(0, Math.min(100, s.progress ?? 0)),
    row: s.row ?? 0,
    totalRows: s.totalRows ?? 0,
    pages: Math.max(s.generatedPage ?? 0, s.totalPages ?? 0),
    activity: s.activity ?? null,
    error: s.errorMessage ?? null,
    rowLimitReached: s.isQueryLimitReached === true,
  };
}

/** Starts a run of `file` with these values; resolves with the run's id. */
export async function startJob(file: string, values: ReportValues, options: { format: string; page?: number }): Promise<string> {
  const reserved = await (await send('POST', `${JOBS}/reserveId`, { accept: 'application/json' })).json();
  const id = z.object({ reservedId: z.string() }).parse(reserved).reservedId;
  const body = reportQuery(values, options);
  body.set('reservedId', id);
  await sendOk('POST', `/repos/${toPathId(file)}/reportjob`, { body: body.toString(), contentType: 'application/x-www-form-urlencoded' });
  return id;
}

export async function jobStatus(id: string, signal?: AbortSignal): Promise<JobStatus> {
  return parseJobStatus(await getJson(`${JOBS}/${encodeURIComponent(id)}/status`, z.unknown(), signal));
}

/** Stops a run; a run that has already ended is left alone. */
export async function cancelJob(id: string): Promise<void> {
  await fetch(`${JOBS}/${encodeURIComponent(id)}/cancel`, { credentials: 'same-origin', cache: 'no-store' }).catch(() => undefined);
}

/** Where a finished run's output is (GET, so a frame can show it, PDFs included). */
export const jobContentUrl = (id: string) => `${JOBS}/${encodeURIComponent(id)}/content`;

/** Drops the reports' cached query results, so the next run reads the database (the classic Refresh). */
export async function clearReportDataCache(): Promise<void> {
  await sendOk('POST', `${PLUGIN_ROOT}/reporting/api/cache/clear`);
}

export const ENDED: readonly JobState[] = ['FINISHED', 'FAILED', 'CANCELED', 'SCHEDULED'];
