import type { ScheduledJob, ScheduleEvent, ScheduleEventKind } from '../../api/scheduler';

/** One line of a schedule's history: an event, or back-to-back missed due times as one. */
export interface HistoryRow {
  kind: ScheduleEvent['kind'];
  /** The (latest) due time. */
  at: Date;
  /** For grouped missed due times: the earliest. */
  from?: Date;
  count: number;
  server: string | null;
  detail: string | null;
}

/** Events come newest first; neighbouring MISSED ones become one row (a server down overnight misses many). */
export function historyRows(events: ScheduleEvent[]): HistoryRow[] {
  const rows: HistoryRow[] = [];
  for (const e of events) {
    const last = rows[rows.length - 1];
    if (e.kind === 'MISSED' && last?.kind === 'MISSED') {
      last.from = e.at;
      last.count += 1;
    } else {
      rows.push({ kind: e.kind, at: e.at, count: 1, server: e.server, detail: e.detail });
    }
  }
  return rows;
}

/** A queued run's reason (CWBA-612): its owner's limit, or no free server; null for anything else. */
export function queuedReason(detail: string | null): { owner: number } | 'server' | null {
  if (detail === 'server') return 'server';
  const m = /^owner:(\d+)$/.exec(detail ?? '');
  return m ? { owner: Number(m[1]) } : null;
}

/** The text key's last part for a kind. */
export const KIND_KEY = {
  SKIPPED_OVERLAP: 'skippedOverlap',
  MISSED: 'missed',
  SKIPPED_PAUSED: 'skippedPaused',
  RAN: 'ran',
  RECOVERED: 'recovered',
  INTERRUPTED: 'interrupted',
  QUEUED: 'queued',
  OTHER: 'other',
} as const satisfies Record<ScheduleEvent['kind'], string>;

/** The skip to show under "Last run": only when it is later than the last run (a run since then says it's fine). */
export function lastSkipOf(job: ScheduledJob): { kind: ScheduleEventKind; at: Date } | null {
  const skip = job.lastSkipped;
  if (!skip || skip.kind === 'RAN') return null;
  if (job.lastRun && job.lastRun.getTime() >= skip.at.getTime()) return null;
  return skip;
}

/** The "Last run" note's text key for a kind (a run is never a skip). */
export function lastSkipKey(kind: ScheduleEvent['kind']): Exclude<(typeof KIND_KEY)[keyof typeof KIND_KEY], 'ran'> {
  const key = KIND_KEY[kind];
  return key === 'ran' ? 'other' : key;
}
