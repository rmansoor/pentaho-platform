/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { z } from 'zod/mini';
import { ApiError, getResponse } from './http';
import { failureCode } from './scheduler';
import type { ClusterHealth, FailedOnce, HoldReason, JobHistory, ScheduleEvent, ScheduleEventKind } from './scheduler';

/*
 * CWBA-608: what the scheduler cluster reports, from the scheduler plugin (CWBA-690/691/604):
 *   GET .../scheduler/jobEvents?jobId=&limit=     -> {events: [{at, kind, server, detail}], skippedRecorded}, newest
 *                                                    first, 30 days; skippedRecorded false on a single server (CWBA-1012)
 *   GET .../scheduler/cluster/health              -> {clustered, checkedAt, pausedForAll, pausedBy, pausedSince,
 *                                                     thisServer: {...}, servers: [{name, version, sameVersion}]}
 * clockOffsetMs > 0: this server's clock is ahead of the database's. Without a cluster both answer (no events, clustered false). A server without these endpoints answers 404, and
 * health is for administrators (403 otherwise): both mean "nothing to show". zod/mini, as in the first download (quality/README.md).
 */

const EVENT_KINDS: readonly ScheduleEventKind[] = ['SKIPPED_OVERLAP', 'MISSED', 'SKIPPED_PAUSED', 'RAN', 'RECOVERED', 'INTERRUPTED', 'QUEUED'];
const HOLD_REASONS: readonly HoldReason[] = ['CLOCK', 'VERSION', 'PAUSED_FOR_ALL'];
const CLOCK_STATES = ['OK', 'WARN', 'STOPPED', 'UNKNOWN'] as const;

const millis = z.pipe(
  z.nullish(z.number()),
  z.transform((v) => (v == null ? null : new Date(v))),
);

const eventsSchema = z.object({
  events: z.nullish(
    z.array(
      z.object({
        at: z.number(),
        kind: z.string(),
        server: z.nullish(z.string()),
        detail: z.nullish(z.string()),
        reason: z.nullish(z.string()),
        reasonCode: z.nullish(z.string()),
      }),
    ),
  ),
  skippedRecorded: z.nullish(z.boolean()),
});

const healthSchema = z.object({
  clustered: z.boolean(),
  checkedAt: millis,
  pausedForAll: z.nullish(z.boolean()),
  pausedBy: z.nullish(z.string()),
  pausedSince: millis,
  thisServer: z.nullish(
    z.object({
      name: z.string(),
      clockOffsetMs: z.nullish(z.number()),
      clockWarnMs: z.nullish(z.number()),
      clockStopMs: z.nullish(z.number()),
      clockState: z.nullish(z.string()),
      pickingUpRuns: z.nullish(z.boolean()),
      holdReasons: z.nullish(z.array(z.string())),
      runsSchedules: z.nullish(z.boolean()),
      version: z.nullish(z.string()),
    }),
  ),
  servers: z.nullish(z.array(z.object({ name: z.string(), version: z.nullish(z.string()), sameVersion: z.nullish(z.boolean()) }))),
});

/** The response's JSON, or null for 403/404 (not there, or not allowed). */
async function read(path: string, signal?: AbortSignal): Promise<unknown> {
  const response = await getResponse(path, signal);
  if (response.status === 403 || response.status === 404) return null;
  if (!response.ok) throw new ApiError(response.status, response.url, `${response.status} ${response.statusText}`.trim());
  return response.json();
}

export function parseJobEvents(json: unknown): ScheduleEvent[] {
  return (eventsSchema.parse(json).events ?? []).map((e) => ({
    at: new Date(e.at),
    kind: (EVENT_KINDS as readonly string[]).includes(e.kind) ? (e.kind as ScheduleEventKind) : 'OTHER',
    server: e.server ?? null,
    detail: e.detail ?? null,
    ...(e.reason || e.reasonCode ? { reason: e.reason || null, reasonCode: failureCode(e.reasonCode) } : {}),
  }));
}

export function parseClusterHealth(json: unknown): ClusterHealth {
  const h = healthSchema.parse(json);
  const s = h.thisServer;
  return {
    clustered: h.clustered,
    checkedAt: h.checkedAt,
    pausedForAll: h.pausedForAll ?? false,
    pausedBy: h.pausedBy ?? null,
    pausedSince: h.pausedSince,
    thisServer: s
      ? {
          name: s.name,
          clockOffsetMs: s.clockOffsetMs ?? null,
          clockWarnMs: s.clockWarnMs ?? null,
          clockStopMs: s.clockStopMs ?? null,
          clockState: (CLOCK_STATES as readonly string[]).includes(s.clockState ?? '') ? (s.clockState as (typeof CLOCK_STATES)[number]) : 'UNKNOWN',
          // not said counts as picking up: only a server that says it stopped gets the warning
          pickingUpRuns: s.pickingUpRuns ?? true,
          holdReasons: (s.holdReasons ?? []).filter((r): r is HoldReason => (HOLD_REASONS as readonly string[]).includes(r)),
          // CWBA-603: not said (an older plugin) counts as running schedules
          runsSchedules: s.runsSchedules ?? true,
          version: s.version ?? null,
        }
      : null,
    servers: (h.servers ?? []).map((x) => ({ name: x.name, version: x.version ?? null, sameVersion: x.sameVersion ?? true })),
  };
}

/** A schedule's history; a server that doesn't say (before CWBA-1012) is taken to record skipped runs. */
export function parseJobHistory(json: unknown): JobHistory {
  return { events: parseJobEvents(json), skippedRecorded: eventsSchema.parse(json).skippedRecorded ?? true };
}

export async function fetchJobEvents(path: string, signal?: AbortSignal): Promise<JobHistory | null> {
  const json = await read(path, signal);
  return json === null ? null : parseJobHistory(json);
}

export async function fetchClusterHealth(path: string, signal?: AbortSignal): Promise<ClusterHealth | null> {
  const json = await read(path, signal);
  return json === null ? null : parseClusterHealth(json);
}

/** CWBA-504: GET .../scheduler/failedOnce -> {failures: [{jobId, jobName, owner, inputFile, at, reason}]}, newest first. */
const failedOnceSchema = z.object({
  failures: z.nullish(
    z.array(
      z.object({
        jobId: z.string(),
        jobName: z.nullish(z.string()),
        owner: z.nullish(z.string()),
        inputFile: z.nullish(z.string()),
        at: z.number(),
        reason: z.nullish(z.string()),
        reasonCode: z.nullish(z.string()),
      }),
    ),
  ),
});

export function parseFailedOnce(json: unknown): FailedOnce[] {
  return (failedOnceSchema.parse(json).failures ?? []).map((f) => ({
    jobId: f.jobId,
    name: f.jobName || f.jobId.split('\t')[1] || f.jobId,
    owner: f.owner ?? '',
    ...(f.inputFile ? { inputFile: f.inputFile } : {}),
    at: new Date(f.at),
    reason: f.reason || null,
    reasonCode: failureCode(f.reasonCode),
  }));
}

/** An older server without the endpoint (404) has nothing to show. */
export async function fetchFailedOnce(path: string, signal?: AbortSignal): Promise<FailedOnce[]> {
  const json = await read(path, signal);
  return json === null ? [] : parseFailedOnce(json);
}
