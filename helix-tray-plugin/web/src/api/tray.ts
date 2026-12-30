/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { createContext, createElement, useContext, type ReactNode } from 'react';
import { useInfiniteQuery, useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { z } from 'zod';
import { ApiError, CONTEXT_ROOT, deleteApi, getApiJson, postApiJson, sendApiJson, TRAY_API } from './http';

/*
 * Tray: the Carte worker registry. This plugin's TrayResource proxies /pentaho/plugin/helix-tray/api/* to Tray's
 * /api/v1 with an admin token (CWDI-173, CWDI-185); only users with Administer Tray (tray.admin) reach it. Shapes follow the Tray contract,
 * https://github.com/rmansoor/kettle-tray/blob/main/api/openapi.yaml.
 *
 * Proxy errors carry a code: tray_disabled (503, not configured), tray_unreachable / tray_error (502),
 * tray_auth_failed (502, Tray refused the server's admin token).
 */

/**
 * A state as Tray names it. A newer Tray can have one this page doesn't know: that shows as text, and must never make a
 * whole list unreadable.
 */
type OpenState<Known extends string> = Known | (string & {});
const openState = <Known extends string>() => z.string() as unknown as z.ZodType<OpenState<Known>, string>;

export const WORKER_STATES = ['PENDING', 'ONLINE', 'DRAINING', 'STALE', 'OFFLINE', 'DEREGISTERED'] as const;
export type WorkerState = OpenState<(typeof WORKER_STATES)[number]>;

const workerState = openState<WorkerState>();
const instant = z.string();

export const trayConfigSchema = z.object({
  enabled: z.boolean(),
  url: z.string().optional(),
  usable: z.boolean().optional(),
  problem: z.string().optional(),
});
export type TrayConfig = z.infer<typeof trayConfigSchema>;

/** CWBA-901: the Tray page's settings as the Administration form edits them; the key itself never comes back. */
export const traySettingsSchema = z.object({
  enabled: z.boolean(),
  url: z.string(),
  tokenSet: z.boolean(),
  timeoutMs: z.number(),
  appliesWithoutRestart: z.boolean().optional(),
});
export type TraySettings = z.infer<typeof traySettingsSchema>;

/** A change to save: `adminToken` absent keeps the saved key (only for the address it was saved for). */
export interface TraySettingsChange {
  enabled: boolean;
  url: string;
  adminToken?: string;
  removeToken?: boolean;
}

export const traySettingsTestSchema = z.object({ ok: z.boolean(), message: z.string(), field: z.string().optional() });
export type TraySettingsTest = z.infer<typeof traySettingsTestSchema>;

export const metricsSchema = z.object({
  heapUsedBytes: z.number(),
  heapMaxBytes: z.number(),
  cpuProcessMillis: z.number().optional(),
  loadAverage: z.number().optional(),
  threadCount: z.number(),
  uptimeMs: z.number(),
  slotsInUse: z.number(),
});
export type WorkerMetrics = z.infer<typeof metricsSchema>;

export const snapshotSchema = z.object({ at: instant, metrics: metricsSchema, runningCount: z.number() });

/** A run of the Pentaho Server still going on a worker when its approval ended (CWDI-384). */
export const stillGoingSchema = z.object({
  jobId: z.string(),
  runId: z.string().nullish(),
  name: z.string().nullish(),
  ownerName: z.string().nullish(),
  state: z.string(),
  since: instant.nullish(),
});
export type StillGoing = z.infer<typeof stillGoingSchema>;

/**
 * Whether Tray may send the worker runs of the Pentaho Server: `not_offered`, `not_secure`, `needs_approval` or
 * `approved`. `stillGoing` and `more` come only in the answer to ending the approval (CWDI-384).
 */
export const serverRunsSchema = z.object({
  state: z.string(),
  reason: z.string().nullish(),
  fingerprint: z.string().nullish(),
  approvedBy: z.string().nullish(),
  approvedAt: instant.nullish(),
  stillGoing: z.array(stillGoingSchema).nullish(),
  more: z.boolean().nullish(),
});
export type ServerRuns = z.infer<typeof serverRunsSchema>;

export const workerSchema = z.object({
  workerId: z.string(),
  name: z.string(),
  advertisedUrl: z.string(),
  state: workerState,
  legacy: z.boolean(),
  pdiVersion: z.string().optional(),
  javaVersion: z.string().optional(),
  os: z.string().optional(),
  cpuCores: z.number().optional(),
  maxHeapBytes: z.number().optional(),
  slots: z.number(),
  labels: z.record(z.string(), z.string()),
  /** What the worker's Tray plugin can do (CWDI-217); absent from Trays older than that. */
  capabilities: z.array(z.string()).optional(),
  /**
   * The plugins the worker reported at registration (CWDI-364); absent when its Tray plugin reports none (older
   * plugins, or plugins it couldn't read) and from older Trays.
   */
  plugins: z
    .array(
      z.object({
        id: z.string(),
        version: z.string().nullish(),
        source: z.string(),
        folder: z.string().nullish(),
        steps: z.array(z.string()).nullish(),
        jobEntries: z.array(z.string()).nullish(),
      }),
    )
    .nullish(),
  startedAt: instant.optional(),
  registeredAt: instant,
  lastHeartbeatAt: instant.nullish(),
  leaseExpiresAt: instant.nullish(),
  heartbeatSeconds: z.number().optional(),
  snapshot: snapshotSchema.nullish(),
  /** Why Tray can't send this worker jobs, in Tray's words (CWDI-236); absent when it can, and from older Trays. */
  dispatchProblem: z.string().nullish(),
  /** True while the worker finishes its runs before it stops (CWDI-181); absent otherwise, and from older Trays. */
  shuttingDown: z.boolean().nullish(),
  /** The worker rests after failed runs it caused (CWDI-335); absent when it doesn't, and from older Trays. */
  resting: z
    .object({
      until: instant,
      failures: z.number(),
      lastFailure: z.string().nullish(),
    })
    .nullish(),
  /** Runs of the Pentaho Server on this worker; absent from older Trays. */
  serverRuns: serverRunsSchema.nullish(),
  /**
   * A restart an admin asked for here (CWDI-459): under way, or done with a note from the worker, such as runs that
   * didn't stop. Absent otherwise, and from older Trays.
   */
  restart: z
    .object({
      restarting: z.boolean(),
      requestedBy: z.string().nullish(),
      requestedAt: instant.nullish(),
      note: z.string().nullish(),
      noteAt: instant.nullish(),
    })
    .nullish(),
});
export type TrayWorker = z.infer<typeof workerSchema>;

/** What Tray answers when the worker took a restart (CWDI-459): the runs it stops. */
export const restartStartedSchema = z.object({ workerId: z.string(), stopping: z.number() });
export type RestartStarted = z.infer<typeof restartStartedSchema>;

/** Whether the worker answers on its address now (CWDI-459). */
export const reachableSchema = z.object({ reachable: z.boolean(), restarting: z.boolean().nullish(), why: z.string().nullish() });
export type WorkerReachable = z.infer<typeof reachableSchema>;

export const workerEventSchema = z.object({
  at: instant,
  fromState: workerState.nullish(),
  toState: workerState,
  reason: z.string().optional(),
  actor: z.string().optional(),
});
export type WorkerEvent = z.infer<typeof workerEventSchema>;

export const workerDetailSchema = workerSchema.extend({ events: z.array(workerEventSchema) });
export type TrayWorkerDetail = z.infer<typeof workerDetailSchema>;

export const environmentSchema = z.object({
  at: instant,
  workers: z.record(workerState, z.number()),
  slots: z.object({ inUse: z.number(), total: z.number() }),
  queueDepth: z.number(),
  runs24h: z.object({ total: z.number(), failed: z.number() }),
  oldestHeartbeatAgeSeconds: z.number().nullable(),
  approvalRequired: z.boolean(),
});
export type TrayEnvironment = z.infer<typeof environmentSchema>;

const workerList = z.object({ workers: z.array(workerSchema) });

/* Jobs (CWDI-187..191): Tray's queue. Values of parameters and variables never leave Tray, only their names. */
export const JOB_STATES = ['QUEUED', 'DISPATCHED', 'RUNNING', 'FINISHED', 'FAILED', 'CANCELLED', 'LOST'] as const;
export type JobState = OpenState<(typeof JOB_STATES)[number]>;
/** Jobs that haven't ended: the queue view shows these. */
export const ACTIVE_JOB_STATES: JobState[] = ['QUEUED', 'DISPATCHED', 'RUNNING'];

export const jobSchema = z.object({
  jobId: z.string(),
  state: openState<JobState>(),
  kind: z.enum(['trans', 'job']),
  name: z.string(),
  source: z.object({ type: z.string(), path: z.string() }).passthrough(),
  parameterNames: z.array(z.string()),
  variableNames: z.array(z.string()),
  requiredLabels: z.record(z.string(), z.string()),
  priority: z.number(),
  timeoutSeconds: z.number().nullable(),
  maxAttempts: z.number(),
  attempts: z.number(),
  submittedAt: instant,
  submittedBy: z.string(),
  workerId: z.string().nullable(),
  carteId: z.string().nullable(),
  dispatchedAt: instant.nullable(),
  startedAt: instant.nullable(),
  endedAt: instant.nullable(),
  placement: z.string().nullable(),
  error: z.string().nullable(),
  /** Why Tray gave it up, as a code (CWDI-340); see errorText. */
  errorCode: z.string().nullish(),
  /**
   * What Tray expects of the job, from its pipeline's last runs (CWDI-333); absent until 3 runs have finished. Times
   * are measured; memory and processor time are estimates and absent until 3 runs were measured.
   */
  expected: z
    .object({
      durationMs: z.number(),
      p90DurationMs: z.number(),
      basedOnRuns: z.number(),
      heapBytes: z.number().nullish(),
      cpuMs: z.number().nullish(),
      usageBasedOnRuns: z.number(),
      basis: z.string(),
    })
    .passthrough()
    .nullish(),
  /**
   * How long a queued job will probably wait for a worker (CWDI-336): a range, never a promise. maxMs is null when
   * work ahead has no history yet, so the high end is open.
   */
  expectedWait: z
    .object({ minMs: z.number(), maxMs: z.number().nullish(), unknownAhead: z.number(), basis: z.string() })
    .passthrough()
    .nullish(),
});
export type TrayJob = z.infer<typeof jobSchema>;
export type JobExpectation = NonNullable<TrayJob['expected']>;

const jobList = z.object({ jobs: z.array(jobSchema) });

export const RUN_STATES = ['waiting', 'running', 'paused', 'stopped', 'finished', 'failed', 'lost'] as const;
export type RunState = OpenState<(typeof RUN_STATES)[number]>;

/** A transformation or job a worker reported running (CWDI-175), as Tray keeps it. */
export const runSchema = z.object({
  workerId: z.string(),
  workerName: z.string().optional(),
  carteId: z.string(),
  trayJobId: z.string().nullable().optional(),
  kind: z.enum(['job', 'trans']),
  name: z.string(),
  state: openState<RunState>(),
  status: z.string(),
  error: z.string().nullable().optional(),
  /** Why Tray gave it up, as a code (CWDI-340); see errorText. */
  errorCode: z.string().nullish(),
  startedAt: instant.nullable().optional(),
  endedAt: instant.nullable().optional(),
  durationMs: z.number().nullable().optional(),
});
export type TrayRun = z.infer<typeof runSchema>;
export const runPageSchema = z.object({ runs: z.array(runSchema), nextCursor: z.string().nullable().optional() });
export type RunPage = z.infer<typeof runPageSchema>;

/** Part of a run's log (CWDI-230). `more`: the next part is ready now; `truncated`: lines are or may be missing. */
export const runLogSchema = z.object({
  text: z.string(),
  nextLine: z.number().int().min(0),
  truncated: z.boolean(),
  more: z.boolean(),
  running: z.boolean(),
});
export type RunLogPart = z.infer<typeof runLogSchema>;

const runPartState = openState<RunState>();
const count = z.number().int().min(0);

/** One step of a transformation, its copies added up (CWDI-247). */
export const runStepSchema = z.object({
  name: z.string(),
  state: runPartState,
  read: count,
  written: count,
  input: count,
  output: count,
  updated: count,
  rejected: count,
  errors: count,
  ms: count,
  rowsPerSecond: count.optional(),
});
export type RunStep = z.infer<typeof runStepSchema>;

/** One entry of a job, as its latest execution. `opens`: it ran something that can be looked into. */
export const runEntrySchema = z.object({
  name: z.string(),
  copy: count,
  execution: count,
  state: runPartState,
  started: instant,
  ended: instant.optional(),
  ms: count.optional(),
  result: z.boolean().optional(),
  errors: count.optional(),
  opens: z.boolean(),
});
export type RunEntry = z.infer<typeof runEntrySchema>;

const place = z.number().int();
export const runLayoutSchema = z.object({
  nodes: z.array(
    z.object({ name: z.string(), copy: count, type: z.string().optional(), category: z.string().optional(), missing: z.boolean(), x: place, y: place, copies: count.optional() }),
  ),
  hops: z.array(
    z.object({ from: z.string(), fromCopy: count, to: z.string(), toCopy: count, kind: z.enum(['normal', 'error', 'success', 'failure', 'unconditional']), enabled: z.boolean() }),
  ),
  notes: z.array(z.object({ text: z.string(), x: place, y: place, width: place, height: place })),
  truncated: z.boolean(),
});
export type RunLayout = z.infer<typeof runLayoutSchema>;

/** A run, or a sub-run of a job, as it is now. `layout` is left out when the page has it already. */
export const runDetailsSchema = z.object({
  kind: z.enum(['job', 'trans']),
  state: runPartState,
  execution: z.object({ number: count, started: instant, ended: instant.optional() }).optional(),
  layoutId: z.string().optional(),
  layout: runLayoutSchema.optional(),
  steps: z.array(runStepSchema).optional(),
  entries: z.array(runEntrySchema).optional(),
});
export type RunDetails = z.infer<typeof runDetailsSchema>;

/** Whether Tray keeps the log of an ended run (CWDI-250), until when, and if not, why. */
export const keptLogSchema = z.object({
  state: z.enum(['off', 'none', 'wanted', 'kept', 'locked', 'unavailable', 'expired', 'dropped']),
  /** For `off` no_key or bad_key, for `locked` the key's id, otherwise the code of the last error. */
  reason: z.string().optional(),
  keptAt: instant.optional(),
  expiresAt: instant.optional(),
  shortened: z.boolean(),
  truncated: z.boolean(),
  details: z.boolean(),
  retentionDays: z.number().int(),
});
export type KeptLog = z.infer<typeof keptLogSchema>;

/** An entry that leads into a job's sub-run. A job can hold two entries of the same name, so the copy counts too. */
export interface RunPart {
  name: string;
  copy: number;
}

/** Whether this worker's plugin also offers a run's steps or entries, and its layout. */
export const offersRunDetails = (w: TrayWorker | undefined): boolean => offersRunLog(w) && !!w?.capabilities?.includes('run-details');

/** Whether this worker's plugin lets Tray stop, pause and resume a run. Unlike its log, that needs no https. */
export const offersRunControl = (w: TrayWorker | undefined): boolean =>
  !!w?.capabilities?.includes('run-control') && w.state !== 'PENDING' && w.state !== 'DEREGISTERED';

export type RunAction = 'stop' | 'pause' | 'resume';

/** What the worker answered: whether it did anything, and how the run is right after. `stopping` until it has ended. */
export const runControlSchema = z.object({
  applied: z.boolean(),
  state: openState<RunState | 'stopping'>(),
  jobCancelled: z.boolean(),
});
export type RunControl = z.infer<typeof runControlSchema>;

/** Whether Tray can fetch logs from this worker: its plugin offers them, and Tray may ask it. */
export const offersRunLog = (w: TrayWorker | undefined): boolean =>
  !!w?.capabilities?.includes('run-log') && w.state !== 'PENDING' && w.state !== 'DEREGISTERED';

export interface RunFilter {
  state?: RunState;
  workerId?: string;
  /** Only runs of the last 24 hours: the same runs that the summary's `runs24h` counts. */
  last24h?: boolean;
}

/** What Tray's run list is asked for. `from`: started (or first heard of) at or after this moment. */
export interface RunQuery {
  state?: RunState;
  workerId?: string;
  from?: string;
  limit?: number;
}

/** Runs that can still change. */
export const ACTIVE_RUN_STATES: readonly RunState[] = ['waiting', 'running', 'paused'];
/** Tray hears nothing from this worker, so what its runs are doing now isn't known (CWDI-340). */
export const isUnreachable = (w: TrayWorker | undefined): boolean => w?.state === 'OFFLINE' || w?.state === 'DEREGISTERED';

export const isActiveRun = (run: { state: string }) => (ACTIVE_RUN_STATES as readonly string[]).includes(run.state);

export const METRIC_STEPS = ['1m', '5m', '1h'] as const;
export type MetricStep = (typeof METRIC_STEPS)[number];
export const STEP_MS: Record<MetricStep, number> = { '1m': 60_000, '5m': 300_000, '1h': 3_600_000 };

/** One step of a worker's metric series (CWDI-176): averages and peaks. Load is absent when the OS gives none. */
export const metricPointSchema = z.object({
  at: instant,
  cpuLoadAvg: z.number().optional(),
  cpuLoadMax: z.number().optional(),
  heapUsedAvg: z.number().optional(),
  heapUsedMax: z.number().optional(),
  slotsInUseAvg: z.number().optional(),
  slotsInUseMax: z.number().optional(),
  threadsAvg: z.number().optional(),
  threadsMax: z.number().optional(),
});
export type MetricPoint = z.infer<typeof metricPointSchema>;

export const metricSeriesSchema = z.object({ workerId: z.string(), step: z.enum(METRIC_STEPS), points: z.array(metricPointSchema) });
export type MetricSeries = z.infer<typeof metricSeriesSchema>;

/** The ranges the worker sheet offers, and the step each asks for (60 to 288 points). */
export const METRIC_RANGES = {
  '1h': { ms: 3_600_000, step: '1m' },
  '24h': { ms: 86_400_000, step: '5m' },
  '7d': { ms: 7 * 86_400_000, step: '1h' },
} as const satisfies Record<string, { ms: number; step: MetricStep }>;
export type MetricRange = keyof typeof METRIC_RANGES;

/** What reads rows from a transformation (CWDI-331): reports, CDA files, dashboards, action sequences. */
const readerUse = z.object({
  target: z.string(),
  state: z.enum(['PATH', 'INSIDE', 'COMPUTED', 'OUTSIDE']),
  rows: z.boolean(),
  job: z.boolean(),
  via: z.string().nullable(),
  exists: z.boolean().nullable(),
});
const readerEntry = z.object({ kind: z.enum(['report', 'cda', 'dashboard', 'action']), path: z.string(), owner: z.string().nullable(), uses: z.array(readerUse) });
export const pipelineReadersSchema = z.object({
  state: z.enum(['none', 'busy', 'running', 'done', 'failed']),
  result: z
    .object({
      finished: z.string(),
      looked: z.number(),
      entries: z.array(readerEntry),
      unreadable: z.array(z.string()),
      tooLarge: z.array(z.string()).default([]),
      notYours: z.number(),
      cut: z.boolean(),
    })
    .optional(),
});
export type PipelineReaders = z.infer<typeof pipelineReadersSchema>;
export type ReaderEntry = z.infer<typeof readerEntry>;
const scanStarted = z.object({ state: z.literal('running') });

/*
 * CWDI-366: the plugins Tray keeps workers in step with (Tray's GET /api/v1/plugins/packages, /wanted and /status, as in
 * its OpenAPI). Read only here: an administrator changes them with Tray's command line.
 */
export const pluginPackageSchema = z.object({
  sha256: z.string(),
  id: z.string(),
  version: z.string(),
  kind: z.string(),
  fileName: z.string(),
  size: z.number(),
  uploadedAt: z.string().nullish(),
  uploadedBy: z.string().nullish(),
});
export const wantedSetSchema = z.object({
  selector: z.string(),
  plugins: z.record(z.string(), z.string()),
  removeOthers: z.boolean(),
  updatedAt: z.string().nullish(),
  updatedBy: z.string().nullish(),
});
export const PLUGIN_SYNC_STATES = ['in_step', 'differs', 'queued', 'staging', 'waiting_for_runs', 'restarting', 'failed', 'conflict', 'not_supported'] as const;
export const pluginStatusSchema = z.object({
  workerId: z.string(),
  name: z.string().nullish(),
  labels: z.record(z.string(), z.string()).nullish(),
  selectors: z.array(z.string()),
  wanted: z.record(z.string(), z.string()),
  removeOthers: z.boolean().nullish(),
  reported: z.record(z.string(), z.string()).nullable().optional(),
  changes: z.array(z.object({ kind: z.enum(['install', 'change', 'remove']), id: z.string(), from: z.string().nullish(), to: z.string().nullish() })),
  // a state a newer Tray adds shows as it is, not as an error
  state: z.union([z.enum(PLUGIN_SYNC_STATES), z.string()]),
  message: z.string().nullish(),
  waitingRuns: z.number().nullish(),
  since: z.string().nullish(),
  wantedId: z.string().nullish(),
});
export type PluginPackage = z.infer<typeof pluginPackageSchema>;
export type WantedSet = z.infer<typeof wantedSetSchema>;
export type PluginStatus = z.infer<typeof pluginStatusSchema>;
export interface TrayPlugins {
  packages: PluginPackage[];
  wanted: WantedSet[];
  workers: PluginStatus[];
}
const pluginPackagesSchema = z.object({ packages: z.array(pluginPackageSchema) });
const wantedSetsSchema = z.object({ wanted: z.array(wantedSetSchema) });
const pluginStatusesSchema = z.object({ workers: z.array(pluginStatusSchema) });

/** Whether pipelines may run inside this server (CWDI-327); the platform's /api/pipeline-runs/server-runs, for administrators. */
export const runsInServerSchema = z.object({
  allowed: z.boolean(),
  decided: z.boolean(),
  source: z.enum(['ADMINISTRATOR', 'CONFIGURATION', 'OLDER_SETTING', 'NOT_SET']),
  changedBy: z.string().nullable(),
  changedAt: z.string().nullable(),
  notice: z.string().optional(),
});
export type RunsInServer = z.infer<typeof runsInServerSchema>;
const RUNS_IN_SERVER_API = `${CONTEXT_ROOT}/api/pipeline-runs/server-runs`;

export interface TraySource {
  getConfig(signal?: AbortSignal): Promise<TrayConfig>;
  getSettings(signal?: AbortSignal): Promise<TraySettings>;
  saveSettings(change: TraySettingsChange): Promise<TraySettings>;
  testSettings(test: { url: string; adminToken?: string }): Promise<TraySettingsTest>;
  getEnvironment(signal?: AbortSignal): Promise<TrayEnvironment>;
  listWorkers(signal?: AbortSignal): Promise<TrayWorker[]>;
  getWorker(id: string, signal?: AbortSignal): Promise<TrayWorkerDetail>;
  listJobs(states: JobState[], signal?: AbortSignal): Promise<TrayJob[]>;
  cancelJob(id: string): Promise<TrayJob>;
  getMetrics(id: string, from: Date, step: MetricStep, signal?: AbortSignal): Promise<MetricSeries>;
  listRuns(query: RunQuery, cursor: string | null, signal?: AbortSignal): Promise<RunPage>;
  /** The log from `fromLine` on; 0 starts at its end. Not for React Query: log text must not stay in a cache. */
  getRunLog(workerId: string, carteId: string, fromLine: number, signal?: AbortSignal): Promise<RunLogPart>;
  getRunDetails(workerId: string, carteId: string, path: RunPart[], layoutId: string | undefined, signal?: AbortSignal): Promise<RunDetails>;
  controlRun(workerId: string, carteId: string, action: RunAction): Promise<RunControl>;
  getKeptLog(workerId: string, carteId: string, signal?: AbortSignal): Promise<KeptLog>;
  /** The kept log from its start; `from` is the last answer's `nextLine`. Like {@link getRunLog}, not for React Query. */
  getKeptLogText(workerId: string, carteId: string, from: number, signal?: AbortSignal): Promise<RunLogPart>;
  getKeptDetails(workerId: string, carteId: string, path: RunPart[], signal?: AbortSignal): Promise<RunDetails>;
  drainWorker(id: string): Promise<TrayWorker>;
  resumeWorker(id: string): Promise<TrayWorker>;
  removeWorker(id: string): Promise<void>;
  approveWorker(id: string): Promise<TrayWorker>;
  /** Ends a worker's rest after failed runs (CWDI-335). */
  clearWorkerRest(id: string): Promise<TrayWorker>;
  /** Restarts the worker in place (CWDI-459). */
  restartWorker(id: string): Promise<RestartStarted>;
  /** Whether the worker answers on its address, for an offline one (CWDI-459). */
  workerReachable(id: string, signal?: AbortSignal): Promise<WorkerReachable>;
  /** Approves runs of the Pentaho Server on a worker, for the keys whose fingerprint the administrator compared. */
  approveServerRuns(id: string, fingerprint: string): Promise<TrayWorker>;
  /** Ends that approval; the answer lists the worker's server runs still going (CWDI-384). */
  endServerRuns(id: string): Promise<TrayWorker>;
  getPipelineReaders(signal?: AbortSignal): Promise<PipelineReaders>;
  getPluginPackages(signal?: AbortSignal): Promise<PluginPackage[]>;
  getWantedPlugins(signal?: AbortSignal): Promise<WantedSet[]>;
  getPluginStatus(signal?: AbortSignal): Promise<PluginStatus[]>;
  scanPipelineReaders(): Promise<void>;
  getRunsInServer(signal?: AbortSignal): Promise<RunsInServer>;
  setRunsInServer(allowed: boolean): Promise<RunsInServer>;
}

const keptPath = (workerId: string, carteId: string) => `${TRAY_API}/runs/${encodeURIComponent(workerId)}/${encodeURIComponent(carteId)}/kept`;

export const httpTraySource: TraySource = {
  getConfig: (signal) => getApiJson(`${TRAY_API}/config`, trayConfigSchema, signal),
  getSettings: (signal) => getApiJson(`${TRAY_API}/settings`, traySettingsSchema, signal),
  saveSettings: (change) => sendApiJson('PUT', `${TRAY_API}/settings`, traySettingsSchema, change),
  testSettings: (test) => sendApiJson('POST', `${TRAY_API}/settings/test`, traySettingsTestSchema, test),
  getEnvironment: (signal) => getApiJson(`${TRAY_API}/environment`, environmentSchema, signal),
  listWorkers: async (signal) => (await getApiJson(`${TRAY_API}/workers`, workerList, signal)).workers,
  getWorker: (id, signal) => getApiJson(`${TRAY_API}/workers/${encodeURIComponent(id)}`, workerDetailSchema, signal),
  listJobs: async (states, signal) =>
    (await getApiJson(`${TRAY_API}/jobs?${states.map((s) => `state=${s}`).join('&')}&limit=500`, jobList, signal)).jobs,
  cancelJob: (id) => postApiJson(`${TRAY_API}/jobs/${encodeURIComponent(id)}/cancel`, jobSchema),
  getMetrics: (id, from, step, signal) =>
    getApiJson(
      `${TRAY_API}/workers/${encodeURIComponent(id)}/metrics?from=${encodeURIComponent(from.toISOString())}&step=${step}`,
      metricSeriesSchema,
      signal,
    ),
  listRuns: (query, cursor, signal) => {
    const q = new URLSearchParams({ limit: String(query.limit ?? 50) });
    if (query.state) q.set('status', query.state);
    if (query.workerId) q.set('worker', query.workerId);
    if (query.from) q.set('from', query.from);
    if (cursor) q.set('cursor', cursor);
    return getApiJson(`${TRAY_API}/runs?${q}`, runPageSchema, signal);
  },
  getKeptLog: (workerId, carteId, signal) => getApiJson(`${keptPath(workerId, carteId)}`, keptLogSchema, signal),
  getKeptLogText: (workerId, carteId, from, signal) => getApiJson(`${keptPath(workerId, carteId)}/log?from=${from}`, runLogSchema, signal),
  getKeptDetails: (workerId, carteId, path, signal) =>
    getApiJson(`${keptPath(workerId, carteId)}/details?${path.map((p) => `path=${encodeURIComponent(`${p.copy}:${p.name}`)}`).join('&')}`, runDetailsSchema, signal),
  getRunLog: (workerId, carteId, fromLine, signal) =>
    getApiJson(`${TRAY_API}/runs/${encodeURIComponent(workerId)}/${encodeURIComponent(carteId)}/log?fromLine=${fromLine}`, runLogSchema, signal),
  getRunDetails: (workerId, carteId, path, layoutId, signal) => {
    const q = new URLSearchParams(path.map((p) => ['path', `${p.copy}:${p.name}`]));
    if (layoutId) q.set('layoutId', layoutId);
    return getApiJson(`${TRAY_API}/runs/${encodeURIComponent(workerId)}/${encodeURIComponent(carteId)}/details?${q}`, runDetailsSchema, signal);
  },
  controlRun: (workerId, carteId, action) =>
    postApiJson(`${TRAY_API}/runs/${encodeURIComponent(workerId)}/${encodeURIComponent(carteId)}/${action}`, runControlSchema),
  drainWorker: (id) => postApiJson(`${TRAY_API}/workers/${encodeURIComponent(id)}/drain`, workerSchema),
  resumeWorker: (id) => postApiJson(`${TRAY_API}/workers/${encodeURIComponent(id)}/resume`, workerSchema),
  removeWorker: (id) => deleteApi(`${TRAY_API}/workers/${encodeURIComponent(id)}`),
  approveWorker: (id) => postApiJson(`${TRAY_API}/workers/${encodeURIComponent(id)}/approve`, workerSchema),
  clearWorkerRest: (id) => postApiJson(`${TRAY_API}/workers/${encodeURIComponent(id)}/clear-rest`, workerSchema),
  restartWorker: (id) => postApiJson(`${TRAY_API}/workers/${encodeURIComponent(id)}/restart`, restartStartedSchema),
  workerReachable: (id, signal) => getApiJson(`${TRAY_API}/workers/${encodeURIComponent(id)}/reachable`, reachableSchema, signal),
  approveServerRuns: (id, fingerprint) =>
    sendApiJson('PUT', `${TRAY_API}/workers/${encodeURIComponent(id)}/server-runs`, workerSchema, { fingerprint }),
  endServerRuns: (id) => sendApiJson('DELETE', `${TRAY_API}/workers/${encodeURIComponent(id)}/server-runs`, workerSchema),
  getPipelineReaders: (signal) => getApiJson(`${TRAY_API}/pipeline-readers`, pipelineReadersSchema, signal),
  getPluginPackages: async (signal) => (await getApiJson(`${TRAY_API}/plugins/packages`, pluginPackagesSchema, signal)).packages,
  getWantedPlugins: async (signal) => (await getApiJson(`${TRAY_API}/plugins/wanted`, wantedSetsSchema, signal)).wanted,
  getPluginStatus: async (signal) => (await getApiJson(`${TRAY_API}/plugins/status`, pluginStatusesSchema, signal)).workers,
  scanPipelineReaders: async () => void (await postApiJson(`${TRAY_API}/pipeline-readers/scan`, scanStarted)),
  getRunsInServer: (signal) => getApiJson(RUNS_IN_SERVER_API, runsInServerSchema, signal),
  setRunsInServer: (allowed) => sendApiJson('PUT', RUNS_IN_SERVER_API, runsInServerSchema, { allowed }),
};

const Context = createContext<TraySource>(httpTraySource);

export function TraySourceProvider({ source, children }: { source: TraySource; children: ReactNode }) {
  return createElement(Context.Provider, { value: source }, children);
}

export const useTraySource = () => useContext(Context);

export const trayKeys = {
  all: ['tray'] as const,
  config: ['tray', 'config'] as const,
  settings: ['tray', 'settings'] as const,
  environment: ['tray', 'environment'] as const,
  workers: ['tray', 'workers'] as const,
  worker: (id: string) => ['tray', 'worker', id] as const,
  reachable: (id: string) => ['tray', 'worker', id, 'reachable'] as const,
  queue: ['tray', 'queue'] as const,
  metrics: (id: string, range: MetricRange) => ['tray', 'metrics', id, range] as const,
  runs: (filter: RunFilter) => ['tray', 'runs', filter.state ?? '', filter.workerId ?? '', filter.last24h ?? false] as const,
  details: (workerId: string, carteId: string, path: RunPart[]) => ['tray', 'details', workerId, carteId, ...path.flatMap((p) => [p.copy, p.name])] as const,
  run: (workerId: string, carteId: string) => ['tray', 'run', workerId, carteId] as const,
  readers: ['tray', 'pipeline-readers'] as const,
  plugins: ['tray', 'plugins'] as const,
  runsInServer: ['tray', 'runs-in-server'] as const,
};

/** Every 10 s while the page is shown; React Query pauses polling while the browser tab is hidden. */
const POLL_MS = 10_000;

export function useTrayConfig() {
  const s = useTraySource();
  return useQuery({ queryKey: trayKeys.config, queryFn: ({ signal }) => s.getConfig(signal) });
}

export function useTraySettings() {
  const s = useTraySource();
  return useQuery({ queryKey: trayKeys.settings, queryFn: ({ signal }) => s.getSettings(signal) });
}

/** Saves the form; afterwards everything on the page is read again, with the new settings. */
export function useSaveTraySettings() {
  const s = useTraySource();
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: (change: TraySettingsChange) => s.saveSettings(change),
    onSuccess: (saved) => {
      queryClient.setQueryData(trayKeys.settings, saved);
      void queryClient.invalidateQueries({ queryKey: trayKeys.all });
    },
  });
}

export function useTestTraySettings() {
  const s = useTraySource();
  return useMutation({ mutationFn: (test: { url: string; adminToken?: string }) => s.testSettings(test) });
}

export function useTrayEnvironment(enabled: boolean) {
  const s = useTraySource();
  return useQuery({ queryKey: trayKeys.environment, queryFn: ({ signal }) => s.getEnvironment(signal), enabled, refetchInterval: POLL_MS });
}

export function useTrayWorkers(enabled: boolean) {
  const s = useTraySource();
  return useQuery({ queryKey: trayKeys.workers, queryFn: ({ signal }) => s.listWorkers(signal), enabled, refetchInterval: POLL_MS });
}

export function useTrayWorker(id: string | null) {
  const s = useTraySource();
  return useQuery({ queryKey: trayKeys.worker(id ?? ''), queryFn: ({ signal }) => s.getWorker(id!, signal), enabled: !!id, refetchInterval: POLL_MS });
}

/** A worker's metrics over the last {@code range}; refreshed every minute, the finest step Tray keeps. */
export function useTrayMetrics(id: string | null, range: MetricRange, enabled: boolean) {
  const s = useTraySource();
  return useQuery({
    queryKey: trayKeys.metrics(id ?? '', range),
    queryFn: ({ signal }) => s.getMetrics(id!, new Date(Date.now() - METRIC_RANGES[range].ms), METRIC_RANGES[range].step, signal),
    enabled: enabled && !!id,
    refetchInterval: 60_000,
  });
}

/** Run history, newest first, 50 at a time; the first page refreshes with the page. */
export function useTrayRuns(filter: RunFilter, enabled: boolean) {
  const s = useTraySource();
  const queryClient = useQueryClient();
  return useInfiniteQuery({
    queryKey: trayKeys.runs(filter),
    queryFn: ({ signal, pageParam }) => {
      const { last24h, ...query } = filter;
      if (!last24h) return s.listRuns(query, pageParam, signal);
      // By Tray's clock, as the summary's count is: this browser's may differ.
      const at = queryClient.getQueryData<TrayEnvironment>(trayKeys.environment)?.at;
      const from = new Date((at ? Date.parse(at) : Date.now()) - 86_400_000).toISOString();
      return s.listRuns({ ...query, from }, pageParam, signal);
    },
    initialPageParam: null as string | null,
    getNextPageParam: (last) => last.nextCursor ?? undefined,
    enabled,
    refetchInterval: POLL_MS,
  });
}

const FIND_PAGE = 500;
/** How many of a worker's newest runs {@link findRun} looks through. */
export const FIND_LIMIT = 10 * FIND_PAGE;

/**
 * One run by its ids. Tray's contract has no such call, so this looks through the worker's runs, newest first.
 * Null when it isn't among the newest FIND_LIMIT. A run last seen in an active state (`known`) is looked for among the
 * few in that state first, so following one stays cheap.
 */
export async function findRun(source: TraySource, workerId: string, carteId: string, known?: TrayRun | null, signal?: AbortSignal): Promise<TrayRun | null> {
  if (known && isActiveRun(known)) {
    const same = await source.listRuns({ workerId, state: known.state, limit: FIND_PAGE }, null, signal);
    const run = same.runs.find((r) => r.carteId === carteId);
    if (run) return run;
  }
  let cursor: string | null = null;
  for (let seen = 0; seen < FIND_LIMIT; seen += FIND_PAGE) {
    const page: RunPage = await source.listRuns({ workerId, limit: FIND_PAGE }, cursor, signal);
    const run = page.runs.find((r) => r.carteId === carteId);
    if (run) return run;
    if (!page.nextCursor) return null;
    cursor = page.nextCursor;
  }
  return null;
}

/**
 * The open run, refreshed while it can still change. A run opened from a list starts with what the list knew
 * ({@link useRememberRun}); one opened by its address is looked up. An ended run isn't read again.
 */
export function useTrayRun(id: { workerId: string; carteId: string } | null) {
  const s = useTraySource();
  const queryClient = useQueryClient();
  return useQuery({
    queryKey: trayKeys.run(id?.workerId ?? '', id?.carteId ?? ''),
    queryFn: ({ signal, queryKey }) => findRun(s, id!.workerId, id!.carteId, queryClient.getQueryData<TrayRun | null>(queryKey), signal),
    enabled: !!id,
    staleTime: (q) => (q.state.data && !isActiveRun(q.state.data) ? Infinity : 0),
    refetchInterval: (q) => (q.state.data && isActiveRun(q.state.data) ? POLL_MS : false),
  });
}

/** How often the open run's figures are read again while it runs. */
export const DETAILS_POLL_MS = 5_000;

/**
 * The steps or entries of the open run, or of a sub-run of it, refreshed while the run can still change and the browser
 * tab is shown. The layout is sent once; later answers get it from the one before. Forgotten when the panel closes.
 */
export function useRunDetails(run: Pick<TrayRun, 'workerId' | 'carteId' | 'state'>, path: RunPart[], enabled = true, kept = false) {
  const s = useTraySource();
  const queryClient = useQueryClient();
  return useQuery({
    queryKey: [...trayKeys.details(run.workerId, run.carteId, path), kept],
    enabled,
    queryFn: async ({ signal, queryKey }) => {
      if (kept) return s.getKeptDetails(run.workerId, run.carteId, path, signal);
      const before = queryClient.getQueryData<RunDetails>(queryKey);
      const now = await s.getRunDetails(run.workerId, run.carteId, path, before?.layoutId, signal);
      return now.layout || now.layoutId !== before?.layoutId ? now : { ...now, layout: before?.layout };
    },
    gcTime: 0,
    // Asking again doesn't bring back what is gone.
    retry: false,
    refetchInterval: (q) => {
      if (kept || (!q.state.data && q.state.error)) return false;
      return isActiveRun(run) || (q.state.data && isActiveRun(q.state.data)) ? DETAILS_POLL_MS : false;
    },
  });
}

/** Whether Tray keeps an ended run's log. Asked again while Tray is still getting it. */
export function useKeptLog(run: Pick<TrayRun, 'workerId' | 'carteId' | 'state'>) {
  const s = useTraySource();
  return useQuery({
    queryKey: ['tray', 'kept', run.workerId, run.carteId],
    queryFn: ({ signal }) => s.getKeptLog(run.workerId, run.carteId, signal),
    enabled: !isActiveRun(run),
    gcTime: 0,
    // An older Tray has no such endpoint; the worker is asked then, as before.
    retry: false,
    refetchInterval: (q) => (q.state.data?.state === 'wanted' ? DETAILS_POLL_MS : false),
  });
}

/** Stops, pauses or resumes a run, then refreshes everything that shows it. */
export function useRunControl() {
  const s = useTraySource();
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: ({ run, action }: { run: Pick<TrayRun, 'workerId' | 'carteId'>; action: RunAction }) => s.controlRun(run.workerId, run.carteId, action),
    onSettled: (_data, _error, { run }) => {
      void queryClient.invalidateQueries({ queryKey: trayKeys.run(run.workerId, run.carteId) });
      void queryClient.invalidateQueries({ queryKey: trayKeys.details(run.workerId, run.carteId, []) });
      void queryClient.invalidateQueries({ queryKey: ['tray', 'runs'] });
      void queryClient.invalidateQueries({ queryKey: trayKeys.queue });
      void queryClient.invalidateQueries({ queryKey: trayKeys.environment });
    },
  });
}

/** Keeps what a list knows about a run, so its panel shows it at once. */
export function useRememberRun() {
  const queryClient = useQueryClient();
  return (run: TrayRun) => queryClient.setQueryData(trayKeys.run(run.workerId, run.carteId), run);
}

export type WorkerAction = 'drain' | 'resume' | 'remove' | 'approve' | 'reject' | 'clearRest' | 'restart';

/** Drain, resume, remove, approve or reject a worker (CWDI-177, CWDI-179), or end its rest (CWDI-335), then refresh the workers, the summary and the open worker. */
export function useWorkerAction() {
  const s = useTraySource();
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: async ({ action, id }: { action: WorkerAction; id: string }) => {
      if (action === 'drain') await s.drainWorker(id);
      else if (action === 'resume') await s.resumeWorker(id);
      else if (action === 'approve') await s.approveWorker(id);
      else if (action === 'clearRest') await s.clearWorkerRest(id);
      else if (action === 'restart') await s.restartWorker(id);
      else await s.removeWorker(id); // remove, or reject a pending worker
    },
    onSettled: (_data, _error, { id }) => {
      void queryClient.invalidateQueries({ queryKey: trayKeys.workers });
      void queryClient.invalidateQueries({ queryKey: trayKeys.environment });
      void queryClient.invalidateQueries({ queryKey: trayKeys.worker(id) });
    },
  });
}

/** Approves or ends runs of the Pentaho Server on a worker, then refreshes the worker. Ending answers with the runs still going. */
export function useServerRunsAction() {
  const s = useTraySource();
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: ({ id, fingerprint }: { id: string; fingerprint?: string }) =>
      fingerprint === undefined ? s.endServerRuns(id) : s.approveServerRuns(id, fingerprint),
    onSettled: (_data, _error, { id }) => {
      void queryClient.invalidateQueries({ queryKey: trayKeys.workers });
      void queryClient.invalidateQueries({ queryKey: trayKeys.worker(id) });
    },
  });
}

/** Jobs that haven't ended, as Tray orders them: queued first (priority, then submission), then the rest. */
export function useTrayQueue(enabled: boolean) {
  const s = useTraySource();
  return useQuery({ queryKey: trayKeys.queue, queryFn: ({ signal }) => s.listJobs(ACTIVE_JOB_STATES, signal), enabled, refetchInterval: POLL_MS });
}

/** Cancels a job, then refreshes the queue and the summary (slots and queue depth change). */
export function useCancelJob() {
  const s = useTraySource();
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: (id: string) => s.cancelJob(id),
    onSettled: () => {
      void queryClient.invalidateQueries({ queryKey: trayKeys.queue });
      void queryClient.invalidateQueries({ queryKey: trayKeys.environment });
    },
  });
}

/** The last scan; asked again every 2 s while one runs. Works without Tray: it reads this server's repository. */
export function usePipelineReaders() {
  const s = useTraySource();
  return useQuery({
    queryKey: trayKeys.readers,
    queryFn: ({ signal }) => s.getPipelineReaders(signal),
    refetchInterval: (q) => (q.state.data?.state === 'running' || q.state.data?.state === 'busy' ? 2000 : false),
  });
}

export function useScanPipelineReaders() {
  const s = useTraySource();
  const queryClient = useQueryClient();
  return useMutation({ mutationFn: () => s.scanPipelineReaders(), onSettled: () => void queryClient.invalidateQueries({ queryKey: trayKeys.readers }) });
}

/** The proxy's error code for a failed Tray call, or undefined. */
export function trayErrorCode(error: unknown): string | undefined {
  return error instanceof ApiError ? error.code : undefined;
}

/** True once a worker has missed this many heartbeats; the same rule Tray uses for STALE. */
export const MISSED_BEATS_ALERT = 3;

/** Seconds since the worker's last heartbeat, or null when it never sent one. */
export function heartbeatAgeSeconds(worker: Pick<TrayWorker, 'lastHeartbeatAt'>, now: number): number | null {
  if (!worker.lastHeartbeatAt) return null;
  return Math.max(0, Math.round((now - Date.parse(worker.lastHeartbeatAt)) / 1000));
}

/**
 * True when Tray has to call this worker with the shared Carte login, because its Tray plugin can't check Tray's
 * signature (CWDI-217). False for legacy workers (no plugin at all) and when Tray doesn't report capabilities.
 */
export function usesSharedLogin(worker: Pick<TrayWorker, 'capabilities' | 'legacy'>): boolean {
  return !worker.legacy && worker.capabilities !== undefined && !worker.capabilities.includes('signed-dispatch');
}

/** True when the last heartbeat is older than MISSED_BEATS_ALERT intervals. */
export function heartbeatLate(worker: Pick<TrayWorker, 'lastHeartbeatAt' | 'heartbeatSeconds' | 'state'>, now: number): boolean {
  const age = heartbeatAgeSeconds(worker, now);
  if (age === null || worker.state === 'OFFLINE' || worker.state === 'DEREGISTERED') return false;
  return age > MISSED_BEATS_ALERT * (worker.heartbeatSeconds ?? 15);
}

export function useRunsInServer() {
  const s = useTraySource();
  return useQuery({ queryKey: trayKeys.runsInServer, queryFn: ({ signal }) => s.getRunsInServer(signal) });
}

export function useSetRunsInServer() {
  const s = useTraySource();
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: (allowed: boolean) => s.setRunsInServer(allowed),
    onSuccess: (now) => queryClient.setQueryData(trayKeys.runsInServer, now),
  });
}

/**
 * Whether an offline worker still answers on its address (CWDI-459), so the page can offer to restart it. Asked when
 * the sheet opens and every 10 s while it is open; never for a worker that can't be restarted from here.
 */
export function useWorkerReachable(id: string, enabled: boolean) {
  const s = useTraySource();
  return useQuery({
    queryKey: trayKeys.reachable(id),
    queryFn: ({ signal }) => s.workerReachable(id, signal),
    enabled,
    refetchInterval: enabled ? POLL_MS : false,
    retry: false,
  });
}

/** CWDI-366: the packages, the wanted sets and each worker against them, read together; polled like the workers. */
export function useTrayPlugins(enabled: boolean) {
  const s = useTraySource();
  return useQuery({
    queryKey: trayKeys.plugins,
    queryFn: async ({ signal }): Promise<TrayPlugins> => {
      const [packages, wanted, workers] = await Promise.all([s.getPluginPackages(signal), s.getWantedPlugins(signal), s.getPluginStatus(signal)]);
      return { packages, wanted, workers };
    },
    enabled,
    refetchInterval: POLL_MS,
  });
}
