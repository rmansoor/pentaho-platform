/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import type { FailureCode, ScheduledJob, ScheduleEvent, ScheduleEventKind } from '../../api/scheduler';
import { formatDateTime } from '../files/format';
import { t } from '../../i18n';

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
  reason?: string | null;
  reasonCode?: FailureCode | null;
}

/**
 * CWBA-1023: a failed run's reason in words: the action's sentence, else the server's code; null when neither was
 * sent (the caller isn't the owner or an administrator, or an older server).
 */
export function failureText(reason: string | null | undefined, code: FailureCode | null | undefined, at: Date): string | null {
  if (reason) return reason;
  if (!code || code === 'ACTION') return null;
  return t(`schedules.failureCode.${code}`, { when: formatDateTime(at) ?? '' });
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
      rows.push({
        kind: e.kind,
        at: e.at,
        count: 1,
        server: e.server,
        detail: e.detail,
        ...(e.reason || e.reasonCode ? { reason: e.reason ?? null, reasonCode: e.reasonCode ?? null } : {}),
      });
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
