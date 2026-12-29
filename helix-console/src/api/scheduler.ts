/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import type { SchedulerSource } from './scheduler-http';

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
export type FailureCode = 'ACTION' | 'NOT_FOUND' | 'NOT_ALLOWED' | 'INTERRUPTED' | 'APPROVAL_NEEDED' | 'OTHER';
/** APPROVAL_NEEDED (CWDI-532): a run on a worker whose file waits for an administrator's approval. */
export const FAILURE_CODES: readonly FailureCode[] = ['ACTION', 'NOT_FOUND', 'NOT_ALLOWED', 'INTERRUPTED', 'APPROVAL_NEEDED', 'OTHER'];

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
  /**
   * CWBA-1032: paused by the scheduler because the engine that runs the file isn't installed; it resumes by itself
   * once the engine is back. Null for any other schedule, also one a person paused.
   */
  pausedFor?: 'reporting' | 'pipelines' | 'analysis' | null;
  /**
   * CWBA-1130: paused by the scheduler because the owner lacks a plugin permission needed to run the file; it resumes
   * by itself once they hold it again. `name` is the permission's English name. Null for any other schedule.
   */
  pausedForPermission?: { id: string; name: string } | null;
  /** CWBA-1032: due times missed while the engine was missing, set when the schedule resumed; they aren't made up. */
  missedRuns?: number | null;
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


export type { SchedulerStatus, SchedulerSource, FailedOnce, OwnerChangeResult, CloudOutputTarget } from './scheduler-http';

const http = () => import('./scheduler-http').then((m) => m.httpSchedulerSource);

/** Every call loads the HTTP implementation first, then forwards (CWBA-1058: not in the first download). */
export const httpSchedulerSource = new Proxy({} as SchedulerSource, {
  get: (_, name) => (...args: unknown[]) => http().then((source) => (source[name as keyof SchedulerSource] as (...a: unknown[]) => unknown)(...args)),
});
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
