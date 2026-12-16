import { useQuery } from '@tanstack/react-query';
import { useRepoSource, useSession } from '../../api/repo-context';
import { schedulerKeys } from '../../api/scheduler-context';
import type { ScheduledJob } from '../../api/scheduler';

/*
 * What the last run of a schedule left for its owner (CWBA-446). The Studio plugins write it on the server
 * (ScheduleNotes.java in studio-common) to the owner's own user setting: a JSON object from the schedule's
 * lineage-id to {kind, at}. The next run without the problem takes it away. Nobody sees another user's notes.
 */
export const NOTES_SETTING = 'studio.schedule-notes';

const KINDS = ['rows-may-differ'] as const;
export type ScheduleNote = (typeof KINDS)[number];

/** The notes by lineage-id; kinds this console doesn't know are left out, and so is anything unreadable. */
export function parseNotes(text: string | null): Record<string, ScheduleNote> {
  try {
    const all: unknown = JSON.parse(text ?? '{}');
    if (!all || typeof all !== 'object') return {};
    return Object.fromEntries(
      Object.entries(all).flatMap(([id, note]) => {
        const kind = KINDS.find((k) => k === (note as { kind?: unknown } | null)?.kind);
        return kind ? [[id, kind]] : [];
      }),
    );
  } catch {
    return {};
  }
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
