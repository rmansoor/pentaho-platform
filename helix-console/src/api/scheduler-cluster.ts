import { z } from 'zod';
import { ApiError, getResponse } from './http';
import type { ClusterHealth, HoldReason, ScheduleEvent, ScheduleEventKind } from './scheduler';

/*
 * CWBA-608: what the scheduler cluster reports, from the scheduler plugin (CWBA-690/691/604):
 *   GET .../scheduler/jobs/{jobId}/events?limit=  -> {events: [{at, kind, server, detail}]}, newest first, 30 days
 *   GET .../scheduler/cluster/health              -> {clustered, checkedAt, pausedForAll, pausedBy, pausedSince,
 *                                                     thisServer: {...}, servers: [{name, version, sameVersion}]}
 * Without a cluster both answer (no events, clustered false). A server without these endpoints answers 404, and
 * health is for administrators (403 otherwise): both mean "nothing to show". Loaded on demand (./scheduler.ts).
 */

const EVENT_KINDS: readonly ScheduleEventKind[] = ['SKIPPED_OVERLAP', 'MISSED', 'SKIPPED_PAUSED', 'RAN', 'RECOVERED'];
const HOLD_REASONS: readonly HoldReason[] = ['CLOCK', 'VERSION', 'PAUSED_FOR_ALL'];
const CLOCK_STATES = ['OK', 'WARN', 'STOPPED', 'UNKNOWN'] as const;

const millis = z
  .number()
  .nullish()
  .transform((v) => (v == null ? null : new Date(v)));

const eventsSchema = z.object({
  events: z
    .array(
      z.object({
        at: z.number(),
        kind: z.string(),
        server: z.string().nullish(),
        detail: z.string().nullish(),
      }),
    )
    .nullish(),
});

const healthSchema = z.object({
  clustered: z.boolean(),
  checkedAt: millis,
  pausedForAll: z.boolean().nullish(),
  pausedBy: z.string().nullish(),
  pausedSince: millis,
  thisServer: z
    .object({
      name: z.string(),
      clockOffsetMs: z.number().nullish(),
      clockWarnMs: z.number().nullish(),
      clockStopMs: z.number().nullish(),
      clockState: z.string().nullish(),
      pickingUpRuns: z.boolean().nullish(),
      holdReasons: z.array(z.string()).nullish(),
      version: z.string().nullish(),
    })
    .nullish(),
  servers: z.array(z.object({ name: z.string(), version: z.string().nullish(), sameVersion: z.boolean().nullish() })).nullish(),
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
          version: s.version ?? null,
        }
      : null,
    servers: (h.servers ?? []).map((x) => ({ name: x.name, version: x.version ?? null, sameVersion: x.sameVersion ?? true })),
  };
}

export async function fetchJobEvents(path: string, signal?: AbortSignal): Promise<ScheduleEvent[] | null> {
  const json = await read(path, signal);
  return json === null ? null : parseJobEvents(json);
}

export async function fetchClusterHealth(path: string, signal?: AbortSignal): Promise<ClusterHealth | null> {
  const json = await read(path, signal);
  return json === null ? null : parseClusterHealth(json);
}
