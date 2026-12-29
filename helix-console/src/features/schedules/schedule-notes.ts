/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { useQuery } from '@tanstack/react-query';
import { useRepoSource, useSession } from '../../api/repo-context';
import { schedulerKeys } from '../../api/scheduler-context';
import type { ScheduledJob } from '../../api/scheduler';
import { formatDateTime } from '../files/format';
import { t } from '../../i18n';

/*
 * What the last run of a schedule left for its owner, in the owner's own user setting on the server: a JSON object
 * from the schedule's lineage-id to a note. The next run without the problem takes it away. Nobody sees another
 * user's notes. Two write it:
 * - the Studio plugins (CWBA-446, ScheduleNotes.java in studio-common): {kind: 'rows-may-differ', at}, and the last
 *   scheduled summary (CWBA-1028): {kind: 'summary', label?, text, at}, or on a rows note as summary: {label?, text, at}.
 *   label and text are already in words (the server's language); a "Summary skipped" line has no label.
 * - the platform, for transformations and jobs that run on workers (CWDI-326, ScheduleRunNotes.java):
 *   {kind: 'run-failed', reason, at, run} and {kind: 'run-skipped', at, run}. The reason is a code, put in words here.
 */
export const NOTES_SETTING = 'studio.schedule-notes';

const KINDS = ['rows-may-differ', 'run-failed', 'run-skipped', 'summary'] as const;
/** The server's codes: how the run ended, or why it wasn't started (PipelineRunState, PipelineRunRefused.Kind). */
const REASONS = ['FAILED', 'STOPPED', 'LOST', 'EXPIRED', 'NOT_ALLOWED', 'NOT_FOUND', 'INVALID', 'TOO_MANY', 'NOT_CONFIGURED', 'UNREACHABLE', 'APPROVAL_NEEDED'] as const;

export interface ScheduleNote {
  kind: (typeof KINDS)[number];
  /** For 'run-failed'; 'other' for a code this console doesn't know. */
  reason?: (typeof REASONS)[number] | 'other';
  at?: Date;
  /** The run's id: the failed one, or the one that hadn't ended when the next was skipped. */
  run?: string;
  /** The last run's scheduled summary: on its own ('summary'), or next to a 'rows-may-differ' note. */
  summary?: Summary;
}

export interface Summary {
  /** "Summary written by the AI assistant (date)"; none for a "Summary skipped" line. */
  label?: string;
  text: string;
}

/** Longer than any summary the server writes: anything past it is cut. */
const MAX_SUMMARY = 2000;

function readSummary(raw: unknown): Summary | undefined {
  const s = (raw ?? {}) as Record<string, unknown>;
  if (typeof s.text !== 'string' || !s.text.trim()) return undefined;
  const label = typeof s.label === 'string' && s.label.trim() ? s.label.slice(0, 200) : undefined;
  return { ...(label ? { label } : {}), text: s.text.slice(0, MAX_SUMMARY) };
}

/** The notes by lineage-id; kinds this console doesn't know are left out, and so is anything unreadable. */
export function parseNotes(text: string | null): Record<string, ScheduleNote> {
  try {
    const all: unknown = JSON.parse(text ?? '{}');
    if (!all || typeof all !== 'object') return {};
    return Object.fromEntries(
      Object.entries(all).flatMap(([id, note]): [string, ScheduleNote][] => {
        const raw = (note ?? {}) as Record<string, unknown>;
        const kind = KINDS.find((k) => k === raw.kind);
        if (!kind) return [];
        if (kind === 'summary') {
          const summary = readSummary(raw);
          return summary ? [[id, { kind, summary }]] : [];
        }
        if (kind === 'rows-may-differ') {
          const summary = readSummary(raw.summary);
          return [[id, { kind, ...(summary ? { summary } : {}) }]];
        }
        const at = typeof raw.at === 'string' ? new Date(raw.at) : undefined;
        return [
          [
            id,
            {
              kind,
              ...(kind === 'run-failed' ? { reason: REASONS.find((r) => r === raw.reason) ?? 'other' } : {}),
              ...(at && !Number.isNaN(at.getTime()) ? { at } : {}),
              ...(typeof raw.run === 'string' && raw.run ? { run: raw.run } : {}),
            },
          ],
        ];
      }),
    );
  } catch {
    return {};
  }
}

/** The note in words: what happened, when, and the run's id to give to an administrator. Empty for a summary alone. */
export function describeNote(note: ScheduleNote): string {
  if (note.kind === 'summary') return '';
  if (note.kind === 'rows-may-differ') return t('schedules.note.rows-may-differ');
  return [
    note.kind === 'run-skipped' ? t('schedules.note.run-skipped') : t(`schedules.note.reason.${note.reason ?? 'other'}`),
    note.at && t('schedules.note.when', { when: formatDateTime(note.at) ?? '' }),
    note.run && t('schedules.note.run', { id: note.run }),
  ]
    .filter(Boolean)
    .join(' ');
}

/** The note on a schedule, for its owner. */
export function useScheduleNotes(): (job: ScheduledJob) => ScheduleNote | undefined {
  const source = useRepoSource();
  const user = useSession().data?.userName;
  const notes = useQuery({
    queryKey: [...schedulerKeys.all, 'notes', user],
    queryFn: async ({ signal }) => parseNotes(await source.getUserSetting(NOTES_SETTING, signal)),
    enabled: !!user,
    refetchInterval: 60_000,
  });
  return (job) => (job.owner === user ? notes.data?.[job.params['lineage-id'] ?? ''] : undefined);
}
