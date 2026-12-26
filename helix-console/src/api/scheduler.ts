import { z } from 'zod/mini';
import { ApiError, getJson, getResponse, getText, PLUGIN_ROOT, send, sendOk, type Schema } from './http';
import { toPathId } from './repo';
import { fetchClusterHealth, fetchFailedOnce, fetchJobEvents } from './scheduler-cluster';
import { currentLocale, t, type MessageKey } from '../i18n';

/*
 * Scheduler plugin REST API (v1): /pentaho/plugin/scheduler-plugin/api/scheduler/...
 *
 * The server logs every v1 call as deprecated in favour of /api/v2/scheduler, but no 11.1 build
 * ships v2 yet (404), so this client targets v1 and keeps the mapping here in one place.
 *
 * Live 11.1 shapes: GET /getJobs -> {job: Job | Job[]}, numbers and dates as strings,
 * jobParams as {jobParams: [{name, value}]}, state NORMAL | PAUSED | COMPLETE | ERROR | BLOCKED.
 * POST /pauseJob, /resumeJob, /triggerNow take {"jobId"} and answer text/plain.
 */

const BASE = `${PLUGIN_ROOT}/scheduler-plugin/api/scheduler`;

export type JobState = 'active' | 'paused' | 'complete' | 'error' | 'blocked' | 'unknown';

/**
 * What happened at one due time of a schedule (CWBA-608, scheduler cluster): skipped because its previous run was
 * still going, missed (no server ran it in time), skipped while paused for all servers; from the run journal
 * (CWBA-606): RAN (server: the one that ran it; detail RUNNING, DONE or FAILED), RECOVERED (cut off when its server
 * stopped and run again; server: the one that ran it again; detail: the one it was cut off on) and INTERRUPTED (cut
 * off and not run again; server: the one it was cut off on). `at` is always the due time.
 * QUEUED (CWBA-612): waiting in the run queue; detail `owner:<n>` (its owner has n runs going) or `server` (waiting for a
 * free server); server: the one it was cut off on, if it was.
 */
export type ScheduleEventKind = 'SKIPPED_OVERLAP' | 'MISSED' | 'SKIPPED_PAUSED' | 'RAN' | 'RECOVERED' | 'INTERRUPTED' | 'QUEUED';
/**
 * A schedule's history (CWBA-608). skippedRecorded is false on a single server: it lists the runs, but records no
 * skipped or missed due times (CWBA-1012).
 */
export interface JobHistory {
  events: ScheduleEvent[];
  skippedRecorded: boolean;
}

export interface ScheduleEvent {
  /** The due time. */
  at: Date;
  kind: ScheduleEventKind | 'OTHER';
  server: string | null;
  detail: string | null;
  /** CWBA-1023, a failed run, for its owner and administrators only: the action's sentence. */
  reason?: string | null;
  /** CWBA-1023: why as a code; null for others, and from a server without it. */
  reasonCode?: FailureCode | null;
}

/**
 * CWBA-1023: why a run failed, when the action gave no sentence (ACTION: it did). From the server's checks only, never
 * an exception's message; only the schedule's owner and administrators get it.
 */
export type FailureCode = 'ACTION' | 'NOT_FOUND' | 'NOT_ALLOWED' | 'INTERRUPTED' | 'OTHER';
export const FAILURE_CODES: readonly FailureCode[] = ['ACTION', 'NOT_FOUND', 'NOT_ALLOWED', 'INTERRUPTED', 'OTHER'];

/** A code from the server: one this console knows, OTHER for a newer one, null for none. */
export function failureCode(code: string | null | undefined): FailureCode | null {
  if (!code) return null;
  return (FAILURE_CODES as readonly string[]).includes(code) ? (code as FailureCode) : 'OTHER';
}

/** Why this server has stopped picking up runs (CWBA-608). */
export type HoldReason = 'CLOCK' | 'VERSION' | 'PAUSED_FOR_ALL';
/** The scheduler cluster as this server sees it (CWBA-608); `clustered: false` when it runs alone. */
export interface ClusterHealth {
  clustered: boolean;
  checkedAt: Date | null;
  pausedForAll: boolean;
  pausedBy: string | null;
  pausedSince: Date | null;
  thisServer: {
    name: string;
    clockOffsetMs: number | null;
    clockWarnMs: number | null;
    clockStopMs: number | null;
    clockState: 'OK' | 'WARN' | 'STOPPED' | 'UNKNOWN';
    pickingUpRuns: boolean;
    holdReasons: HoldReason[];
    /** CWBA-603: false when this server is set not to run schedules (`scheduler.runSchedules=false`). */
    runsSchedules: boolean;
    version: string | null;
  } | null;
  servers: Array<{ name: string; version: string | null; sameVersion: boolean }>;
}

export interface ScheduledJob {
  id: string;
  name: string;
  owner: string;
  state: JobState;
  /** The report or transformation the schedule runs. */
  inputFile?: string;
  nextRun: Date | null;
  lastRun: Date | null;
  /** Plain-language recurrence ("Every day at 6:00 AM"). */
  recurrence: string;
  /** The latest due time no server ran (CWBA-608; scheduler cluster only): skipped or missed, and when. */
  lastSkipped?: { kind: ScheduleEventKind; at: Date } | null;
  /**
   * CWBA-504: the last run, when it failed. `reason` is the action's own sentence for people; null when it gave none,
   * or when the reader is neither the schedule's owner nor an administrator (the server leaves it out).
   */
  lastFailure?: { at: Date; reason: string | null; reasonCode?: FailureCode | null } | null;
  /** Folder the output is written to, from the stream provider parameter. */
  outputFolder?: string;
  /** Set for system jobs that run an action class instead of a file (e.g. the content cleaner). */
  actionClass?: string;
  /** Job parameters by name (string values; the first one for lists). */
  params: Record<string, string>;
  /** Every job parameter with all of its values, for editing report parameters. */
  paramLists?: Record<string, string[]>;
  /** Raw trigger fields, for editing. */
  trigger: {
    type: string;
    uiPassParam?: string;
    cronString?: string;
    timeZone?: string;
    startTime?: Date | null;
    endTime?: Date | null;
    repeatInterval?: number;
    /** -1 forever, 0 once. */
    repeatCount?: number;
    /** Blockouts only: how long each blockout lasts, in milliseconds. */
    duration?: number;
  };
}

const loose = z.nullish(z.union([z.string(), z.number()]));
const asNumber = (v: string | number | null | undefined) => (v === null || v === undefined || v === '' ? undefined : Number(v));
const asDate = (v: string | number | null | undefined) => {
  if (v === null || v === undefined || v === '') return null;
  const d = new Date(typeof v === 'number' || /^\d+$/.test(String(v)) ? Number(v) : String(v));
  return Number.isNaN(d.getTime()) ? null : d;
};

const triggerSchema = z.looseObject({
  '@type': z.nullish(z.string()),
  uiPassParam: z.nullish(z.string()),
  cronString: z.nullish(z.string()),
  cronDescription: z.nullish(z.string()),
  repeatInterval: loose,
  repeatCount: loose,
  startTime: loose,
  endTime: loose,
  timeZone: z.nullish(z.string()),
  duration: loose,
});

const paramSchema = z.object({ name: z.string(), value: z.unknown() });

const jobSchema = z.object({
  jobId: z.string(),
  jobName: z.nullish(z.string()),
  userName: z.nullish(z.string()),
  state: z.nullish(z.string()),
  nextRun: loose,
  lastRun: loose,
  jobTrigger: z.nullish(triggerSchema),
  // CWBA-608: never let a field the list doesn't need break it
  lastSkipped: z.catch(z.nullish(z.object({ kind: z.string(), at: z.number() })), null),
  lastFailure: z.catch(z.nullish(z.object({ at: z.number(), reason: z.nullish(z.string()), reasonCode: z.nullish(z.string()) })), null),
  jobParams: z.nullish(z.object({ jobParams: z.nullish(z.union([paramSchema, z.array(paramSchema)])) })),
});

const jobsSchema = z.object({
  job: z.pipe(z.nullish(z.union([jobSchema, z.array(jobSchema)])), z.transform((v) => (v == null ? [] : Array.isArray(v) ? v : [v]))),
});

const STATE: Record<string, JobState> = {
  NORMAL: 'active',
  PAUSED: 'paused',
  COMPLETE: 'complete',
  ERROR: 'error',
  BLOCKED: 'blocked',
};

const timeFormat = () => new Intl.DateTimeFormat(currentLocale(), { hour: 'numeric', minute: '2-digit' });
const dateFormat = () => new Intl.DateTimeFormat(currentLocale(), { dateStyle: 'medium', timeStyle: 'short' });

const UNIT: Record<number, MessageKey> = {
  1: 'schedules.describe.seconds',
  60: 'schedules.describe.minutes',
  3600: 'schedules.describe.hours',
  86400: 'schedules.describe.days',
  604800: 'schedules.describe.weeks',
};

const DAY_NAMES = (days: number[]) =>
  new Intl.ListFormat(currentLocale(), { style: 'short', type: 'unit' }).format(
    days.map((d) => new Intl.DateTimeFormat(currentLocale(), { weekday: 'short', timeZone: 'UTC' }).format(Date.UTC(2026, 10, d))),
  );

/** The weekly and monthly cron expressions the console writes, described in the console's language. */
function describeCron(cron: string): string | null {
  const pad = (n: string) => n.padStart(2, '0');
  const weekly = /^0 (\d+) (\d+) \? \* ([\d,-]+)(?: \*)?$/.exec(cron.trim());
  if (weekly) {
    const days = weekly[3]!.split(',').flatMap((part) => {
      const [a, b] = part.split('-').map(Number) as [number, number | undefined];
      return b === undefined ? [a] : Array.from({ length: b - a + 1 }, (_, i) => a + i);
    });
    const sorted = [...days.filter((d) => d !== 1), ...days.filter((d) => d === 1)];
    const names = weekly[3] === '2-6' ? t('schedules.describe.weekdays') : DAY_NAMES(sorted);
    return t('schedules.describe.weekly', { days: names, time: `${pad(weekly[2]!)}:${pad(weekly[1]!)}` });
  }
  const monthly = /^0 (\d+) (\d+) (\d+) \* \?(?: \*)?$/.exec(cron.trim());
  if (monthly) return t('schedules.describe.monthly', { day: Number(monthly[3]), time: `${pad(monthly[2]!)}:${pad(monthly[1]!)}` });
  return null;
}

/** A schedule's recurrence in plain words, from the fields the server sends. */
export function describeRecurrence(trigger: z.output<typeof triggerSchema> | null | undefined): string {
  if (!trigger) return '—';
  const start = asDate(trigger.startTime);
  const type = trigger['@type'] ?? '';
  const count = asNumber(trigger.repeatCount);
  const interval = asNumber(trigger.repeatInterval) ?? 0;

  if (trigger.uiPassParam === 'RUN_ONCE' || (type === 'simpleJobTrigger' && count === 0)) {
    return start ? t('schedules.describe.onceAt', { when: dateFormat().format(start) }) : t('schedules.describe.onceBare');
  }
  if (type === 'simpleJobTrigger' && interval > 0) {
    // Largest unit that divides the interval evenly: 86400 -> "day", 7200 -> "2 hours".
    const size = [604800, 86400, 3600, 60, 1].find((s) => interval % s === 0) ?? 1;
    const n = interval / size;
    const every = t(UNIT[size]!, { count: n });
    return size >= 86400 && start ? t('schedules.describe.atTime', { every, time: timeFormat().format(start) }) : every;
  }
  const own = trigger.cronString ? describeCron(trigger.cronString) : null;
  if (own) return own;
  // The server describes other expressions in English only.
  if (trigger.cronDescription && currentLocale().startsWith('en')) {
    const text = trigger.cronDescription.trim();
    return text.charAt(0).toUpperCase() + text.slice(1);
  }
  if (trigger.cronString) return t('schedules.describe.cron', { cron: trigger.cronString });
  return '—';
}

/** "input file = /a/b.prpt:outputFile = /home/admin/Name.*" -> "/home/admin". */
export function outputFolderOf(streamProvider: string | undefined): string | undefined {
  const match = streamProvider ? /outputFile\s*=\s*(.+)$/.exec(streamProvider) : null;
  if (!match) return undefined;
  const out = match[1]!.trim();
  return out.slice(0, out.lastIndexOf('/')) || '/';
}

/** Parses GET /getJobs. Exported for tests. */
export function parseJobsResponse(json: unknown): ScheduledJob[] {
  return jobsSchema.parse(json).job.map((job) => {
    const raw = job.jobParams?.jobParams;
    const params = raw == null ? [] : Array.isArray(raw) ? raw : [raw];
    const param = (name: string) => {
      const value = params.find((p) => p.name === name)?.value;
      return typeof value === 'string' ? value : Array.isArray(value) ? String(value[0] ?? '') : undefined;
    };
    return {
      id: job.jobId,
      name: job.jobName || job.jobId.split('\t')[1] || job.jobId,
      owner: job.userName || param('ActionAdapterQuartzJob-ActionUser') || '',
      state: STATE[job.state ?? ''] ?? 'unknown',
      inputFile: param('ActionAdapterQuartzJob-StreamProvider-InputFile') || undefined,
      nextRun: asDate(job.nextRun),
      lastRun: asDate(job.lastRun),
      recurrence: describeRecurrence(job.jobTrigger),
      lastSkipped: job.lastSkipped ? { kind: job.lastSkipped.kind as ScheduleEventKind, at: new Date(job.lastSkipped.at) } : null,
      lastFailure: job.lastFailure
        ? { at: new Date(job.lastFailure.at), reason: job.lastFailure.reason || null, reasonCode: failureCode(job.lastFailure.reasonCode) }
        : null,
      outputFolder: outputFolderOf(param('ActionAdapterQuartzJob-StreamProvider')),
      actionClass: param('ActionAdapterQuartzJob-ActionClass') || undefined,
      params: Object.fromEntries(
        params.flatMap((p) => {
          const v = Array.isArray(p.value) ? p.value[0] : p.value;
          return typeof v === 'string' || typeof v === 'number' ? [[p.name, String(v)]] : [];
        }),
      ),
      paramLists: Object.fromEntries(
        params.map((p) => [p.name, (Array.isArray(p.value) ? p.value : p.value == null ? [] : [p.value]).map(String)]),
      ),
      trigger: {
        type: job.jobTrigger?.['@type'] ?? '',
        uiPassParam: job.jobTrigger?.uiPassParam ?? undefined,
        cronString: job.jobTrigger?.cronString ?? undefined,
        timeZone: job.jobTrigger?.timeZone ?? undefined,
        startTime: asDate(job.jobTrigger?.startTime),
        endTime: asDate(job.jobTrigger?.endTime),
        repeatInterval: asNumber(job.jobTrigger?.repeatInterval),
        repeatCount: asNumber(job.jobTrigger?.repeatCount),
        duration: asNumber(job.jobTrigger?.duration) ?? asNumber(param('DURATION_PARAM')),
      },
    };
  });
}

export type SchedulerStatus = 'running' | 'paused' | 'stopped' | 'unknown';

export interface SchedulerSource {
  listJobs(signal?: AbortSignal): Promise<ScheduledJob[]>;
  pauseJob(id: string): Promise<void>;
  resumeJob(id: string): Promise<void>;
  runNow(id: string): Promise<void>;
  removeJob(id: string): Promise<void>;
  status(signal?: AbortSignal): Promise<SchedulerStatus>;
  /** Pause or start the whole scheduler (administrators). */
  setStatus(running: boolean): Promise<void>;
  /** POST /job; returns the new job id. */
  createJob(request: object): Promise<string>;
  /** POST /job/update; the request carries the jobId. Returns the (possibly new) job id. */
  updateJob(request: object): Promise<string>;
  /**
   * Administrators: has these schedules run as `owner` from now on (CWBA-373), POST /api/helix/schedules/owner.
   * Each answers with its new id (a schedule is keyed by its owner), or why it stayed as it was.
   */
  changeOwner(jobIds: string[], owner: string): Promise<OwnerChangeResult[]>;
  /**
   * The cloud connections a schedule's owner may save output to (CWBA-377): those an administrator allowed
   * for output and shared with them. `owner`, for an administrator scheduling as someone else.
   */
  cloudOutputTargets(owner?: string, signal?: AbortSignal): Promise<CloudOutputTarget[]>;
  /** The subfolders of a folder under a cloud connection's root ("" is the root), for the same owner. */
  cloudOutputFolders(connectionId: string, folder: string, owner?: string, signal?: AbortSignal): Promise<string[]>;
  /** GET /api/emailconfig/isValid: whether a mail server is set up, so schedules can email output. */
  emailConfigured(signal?: AbortSignal): Promise<boolean>;
  /** Whether the file prompts for parameters (GET /api/repo/files/{id}/parameterizable). */
  hasParameters(file: string, signal?: AbortSignal): Promise<boolean>;
  /** GET /blockout/blockoutjobs (administrators; others get an error). Delete with removeJob. */
  listBlockouts(signal?: AbortSignal): Promise<ScheduledJob[]>;
  /** POST /blockout/add; returns the new id. */
  createBlockout(request: object): Promise<string>;
  /** POST /blockout/update?jobid= (the server replaces the job); returns the new id. */
  updateBlockout(id: string, request: object): Promise<string>;
  /**
   * POST /blockout/blockstatus: the server's own verdict, for users who can't list blockouts.
   * Only `totallyBlocked` is reliable enough to show (see features/schedules/blockouts.ts).
   */
  blockStatus(request: object): Promise<{ totallyBlocked: boolean; partiallyBlocked: boolean }>;
  /**
   * CWBA-608: a schedule's skipped and missed due times, newest first (kept 30 days). null when the server
   * doesn't keep them (no scheduler cluster API: 404).
   */
  jobEvents(jobId: string, signal?: AbortSignal): Promise<JobHistory | null>;
  /** CWBA-608: the scheduler cluster's health (administrators). null when the server can't say or won't (403/404). */
  clusterHealth(signal?: AbortSignal): Promise<ClusterHealth | null>;
  /**
   * CWBA-504: one-time schedules whose run failed (gone from the list once run): the reader's own, all for
   * administrators. Empty when the server doesn't keep them (404).
   */
  failedOnce(signal?: AbortSignal): Promise<FailedOnce[]>;
  /** CWBA-504: dismisses a failed one-time schedule. */
  dismissFailedOnce(jobId: string): Promise<void>;
}

/** CWBA-504: a one-time schedule whose run failed. */
export interface FailedOnce {
  jobId: string;
  name: string;
  owner: string;
  inputFile?: string;
  at: Date;
  reason: string | null;
  /** CWBA-1023 */
  reasonCode?: FailureCode | null;
}

async function postJob(path: string, request: object): Promise<string> {
  const response = await send('POST', path, { body: JSON.stringify(request), contentType: 'application/json', accept: 'text/plain' });
  if (!response.ok) {
    // the platform's checks (CWBA-373/374) say why in a sentence; an error page doesn't
    const text = (await response.text().catch(() => '')).trim();
    const reason = text && text.length < 300 && !text.startsWith('<') ? text : null;
    throw new ApiError(response.status, path, reason ?? t('common.errors.scheduleRefused', { status: response.status }));
  }
  return (await response.text()).trim();
}

/** One schedule's answer to an owner change: its new id, or why it stayed as it was. */
export type OwnerChangeResult = { jobId: string; ok: true; newJobId: string } | { jobId: string; ok: false; problem: string };

const OWNER_PATH = '/helix/schedules/owner';
/** GET from data-access's cloud-output API; an error carries the server's own explanation (`{ code, message }`). */
async function getCloudJson<T>(path: string, schema: Schema<T>, signal?: AbortSignal): Promise<T> {
  const response = await getResponse(path, signal);
  const body: unknown = await response.json().catch(() => undefined);
  if (!response.ok) {
    const message = typeof body === 'object' && body && typeof (body as { message?: unknown }).message === 'string' ? (body as { message: string }).message : '';
    throw new ApiError(response.status, response.url, message || `${response.status} ${response.statusText}`.trim());
  }
  return schema.parse(body);
}

/** CWBA-573: scheduled output to cloud storage, from the cloud storage plugin. */
const CLOUD_OUTPUT = `${PLUGIN_ROOT}/helix-cloud-storage/api/v1/output/targets`;

/** A cloud connection a schedule may save its output to (data-access, CWBA-377). */
export interface CloudOutputTarget {
  id: string;
  name: string;
  type: string;
  bucket: string;
  prefix?: string;
}

const cloudTargetsSchema = z.array(
  z.object({ id: z.string(), name: z.string(), type: z.string(), bucket: z.string(), prefix: z.pipe(z.nullish(z.string()), z.transform((v) => v ?? undefined)) }),
);

const ownerQuery = (owner?: string) => (owner ? `owner=${encodeURIComponent(owner)}` : '');

const jobBody = (id: string) => ({ body: JSON.stringify({ jobId: id }), contentType: 'application/json', accept: 'text/plain' });

export const httpSchedulerSource: SchedulerSource = {
  async listJobs(signal) {
    return parseJobsResponse(await getJson(`${BASE}/getJobs`, z.unknown(), signal));
  },
  pauseJob: (id) => sendOk('POST', `${BASE}/pauseJob`, jobBody(id)),
  resumeJob: (id) => sendOk('POST', `${BASE}/resumeJob`, jobBody(id)),
  runNow: (id) => sendOk('POST', `${BASE}/triggerNow`, jobBody(id)),
  removeJob: (id) => sendOk('DELETE', `${BASE}/removeJob`, jobBody(id)),
  async status(signal) {
    const text = (await getText(`${BASE}/state`, signal, 'text/plain')).trim().toUpperCase();
    return text === 'RUNNING' ? 'running' : text === 'PAUSED' ? 'paused' : text === 'STOPPED' ? 'stopped' : 'unknown';
  },
  setStatus: (running) => sendOk('POST', `${BASE}/${running ? 'start' : 'pause'}`, { accept: 'text/plain' }),
  // CWBA-608. The query form of jobs/{jobId}/events: Tomcat refuses an encoded / in a path, and a name may hold one.
  jobEvents: (jobId, signal) => fetchJobEvents(`${BASE}/jobEvents?jobId=${encodeURIComponent(jobId)}&limit=50`, signal),
  clusterHealth: (signal) => fetchClusterHealth(`${BASE}/cluster/health`, signal),
  failedOnce: (signal) => fetchFailedOnce(`${BASE}/failedOnce`, signal),
  dismissFailedOnce: (jobId) => sendOk('DELETE', `${BASE}/failedOnce?jobId=${encodeURIComponent(jobId)}`, { accept: 'application/json' }),
  createJob: (request) => postJob(`${BASE}/job`, request),
  updateJob: (request) => postJob(`${BASE}/job/update`, request),
  async cloudOutputTargets(owner, signal) {
    const query = ownerQuery(owner);
    return getCloudJson(query ? `${CLOUD_OUTPUT}?${query}` : CLOUD_OUTPUT, cloudTargetsSchema, signal);
  },
  async cloudOutputFolders(connectionId, folder, owner, signal) {
    const query = [`folder=${encodeURIComponent(folder)}`, ownerQuery(owner)].filter(Boolean).join('&');
    return getCloudJson(`${CLOUD_OUTPUT}/${encodeURIComponent(connectionId)}/folders?${query}`, z.array(z.string()), signal);
  },
  async changeOwner(jobIds, owner) {
    const response = await send('POST', OWNER_PATH, { body: JSON.stringify({ jobIds, owner }), contentType: 'application/json', accept: 'application/json' });
    if (!response.ok) {
      const text = (await response.text().catch(() => '')).trim();
      throw new ApiError(response.status, OWNER_PATH, text && !text.startsWith('<') ? text : t('common.errors.scheduleRefused', { status: response.status }));
    }
    const body = z.object({ results: z.array(z.object({ jobId: z.string(), ok: z.boolean(), newJobId: z.nullish(z.string()), problem: z.nullish(z.string()) })) })
      .parse(await response.json());
    return body.results.map((r) =>
      r.ok ? { jobId: r.jobId, ok: true as const, newJobId: r.newJobId ?? r.jobId } : { jobId: r.jobId, ok: false as const, problem: r.problem ?? '' },
    );
  },
  async emailConfigured(signal) {
    return (await getText('/emailconfig/isValid', signal, 'text/plain')).trim() === 'true';
  },
  async hasParameters(file, signal) {
    // Action sequences have no flag; like the GWT dialog, count the visible inputs in their prompt.
    if (file.toLowerCase().endsWith('.xaction')) {
      const html = await getText(`/repos/${toPathId(file)}/parameterUi`, signal, 'text/html');
      return (html.match(/<input/g)?.length ?? 0) - (html.match(/type="hidden"/g)?.length ?? 0) > 0;
    }
    return (await getText(`/repo/files/${toPathId(file)}/parameterizable`, signal, 'text/plain')).trim() === 'true';
  },
  async listBlockouts(signal) {
    return parseJobsResponse(await getJson(`${BASE}/blockout/blockoutjobs`, z.unknown(), signal));
  },
  createBlockout: (request) => postJob(`${BASE}/blockout/add`, request),
  updateBlockout: (id, request) => postJob(`${BASE}/blockout/update?jobid=${encodeURIComponent(id)}`, request),
  async blockStatus(request) {
    const path = `${BASE}/blockout/blockstatus`;
    const response = await send('POST', path, { body: JSON.stringify(request), contentType: 'application/json', accept: 'application/json' });
    if (!response.ok) throw new ApiError(response.status, path, t('common.errors.blockoutCheck', { status: response.status }));
    const json = (await response.json()) as { totallyBlocked?: unknown; partiallyBlocked?: unknown };
    return { totallyBlocked: String(json.totallyBlocked) === 'true', partiallyBlocked: String(json.partiallyBlocked) === 'true' };
  },
};

/** Action class of the generated-content cleaner (GeneratedContentCleaner). */
export const CONTENT_CLEANER = 'org.pentaho.platform.admin.GeneratedContentCleaner';
const DAY_MS = 86_400_000;

/**
 * The scheduled (repeating) content cleaner, if any. Found from the job list rather than
 * GET /getContentCleanerJob, which returns the first cleaner job it finds, including finished
 * one-off "delete now" runs.
 */
export function findScheduledCleaner(jobs: ScheduledJob[]): { job: ScheduledJob; olderThanDays: number } | null {
  const job = jobs.find(
    (j) => j.actionClass === CONTENT_CLEANER && j.state !== 'complete' && (j.trigger.type !== 'simpleJobTrigger' || (j.trigger.repeatInterval ?? 0) > 0),
  );
  if (!job) return null;
  return { job, olderThanDays: Math.round(Number(job.params.age ?? 0) / DAY_MS) };
}

/** Request for a cleaner job: once now, or daily at a time. Same fields the GWT settings panel sends. */
export function contentCleanerRequest(olderThanDays: number, owner: string, daily?: { hour: number; minute: number; start: Date }) {
  const age = String(Math.round(olderThanDays * DAY_MS));
  const jobParameters = [
    { name: 'age', type: 'string', stringValue: [age] },
    { name: 'ActionAdapterQuartzJob-ActionUser', type: 'string', stringValue: [owner] },
  ];
  if (!daily) {
    return {
      jobName: 'Content Cleaner',
      actionClass: CONTENT_CLEANER,
      jobParameters,
      simpleJobTrigger: { endTime: null, repeatCount: 0, repeatInterval: 0, uiPassParam: 'RUN_ONCE' },
    };
  }
  return {
    jobName: 'GeneratedContentCleaner',
    actionClass: CONTENT_CLEANER,
    jobParameters,
    simpleJobTrigger: {
      endTime: null,
      repeatCount: -1,
      repeatInterval: 86400,
      uiPassParam: 'DAILY',
      startHour: daily.hour,
      startMin: daily.minute,
      startYear: daily.start.getFullYear() - 1900,
      startMonth: daily.start.getMonth(),
      startDay: daily.start.getDate(),
    },
  };
}
