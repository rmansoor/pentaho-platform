/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { CircleAlert, Hourglass, X } from 'lucide-react';
import { Card, IconButton, toast } from '@helix/ui';
import { schedulerKeys, useSchedulerSource } from '../../api/scheduler-context';
import type { FailedOnce, ScheduledJob } from '../../api/scheduler';
import { useSession } from '../../api/repo-context';
import { formatDateTime } from '../files/format';
import { displayFolder } from '../files/columns';
import { t } from '../../i18n';
import { failureText } from './schedule-events';

/*
 * CWBA-504: a schedule whose last run failed, and why. The server sends the reason only to the schedule's owner and
 * administrators, and only as the action's own sentence for people; never a stack trace or SQL.
 */

/** Why (CWBA-1023: the action's sentence, else the server's code), or what to do when there is no reason to show. */
function reasonText(failure: { reason: string | null; reasonCode?: FailedOnce['reasonCode']; at: Date }, mayRead: boolean): string {
  const text = failureText(failure.reason, failure.reasonCode, failure.at);
  if (text) return text;
  return mayRead ? t('schedules.lastFailure.noReason', { when: formatDateTime(failure.at) ?? '' }) : t('schedules.lastFailure.notYours');
}

/** Under "Last run": that it failed, when, and (opened) why. */
export function LastFailureMark({ job }: { job: ScheduledJob }) {
  const session = useSession().data;
  const failure = job.lastFailure;
  if (!failure) return null;
  const mayRead = session?.isAdministrator === true || session?.userName === job.owner;
  return (
    <details className="mt-1 max-w-[320px] whitespace-normal text-[12.5px]">
      <summary className="flex cursor-pointer list-none items-center gap-1.5 font-semibold text-danger-fg [&::-webkit-details-marker]:hidden">
        <CircleAlert size={13} aria-hidden="true" className="shrink-0" />
        {t('schedules.lastFailure.mark', { when: formatDateTime(failure.at) ?? '' })}
      </summary>
      <p className="m-0 mt-1 rounded-control bg-danger-bg px-2 py-1 text-danger-fg">{reasonText(failure, mayRead)}</p>
    </details>
  );
}

/** One-time schedules whose run failed: gone from the list once run, so shown here until dismissed. */
export function FailedOnceCard() {
  const source = useSchedulerSource();
  const queryClient = useQueryClient();
  const failures = useQuery({
    queryKey: [...schedulerKeys.all, 'failedOnce'],
    queryFn: ({ signal }) => source.failedOnce(signal),
    retry: false,
  });
  const dismiss = useMutation({
    mutationFn: (f: FailedOnce) => source.dismissFailedOnce(f.jobId),
    onSettled: () => queryClient.invalidateQueries({ queryKey: [...schedulerKeys.all, 'failedOnce'] }),
    onError: (e: Error) => toast(t('schedules.failedOnce.dismissFailed', { message: e.message }), { tone: 'danger' }),
  });
  if (!failures.data?.length) return null;
  return (
    <Card className="overflow-hidden">
      <section aria-labelledby="failed-once-title">
        <div className="border-b border-divider px-[18px] py-3.5">
          <h2 id="failed-once-title" className="m-0 text-[16px] font-bold">
            {t('schedules.failedOnce.title')}
          </h2>
          <p className="m-0 text-[13px] text-fg-muted">{t('schedules.failedOnce.intro')}</p>
        </div>
        <ul aria-label={t('schedules.failedOnce.title')} className="m-0 list-none p-0">
          {failures.data.map((f) => (
            <li key={f.jobId} className="flex items-start gap-3 border-t border-divider px-[18px] py-2.5 first:border-t-0">
              <CircleAlert size={18} aria-hidden="true" className="mt-0.5 shrink-0 text-danger-fg" />
              <span className="flex min-w-0 flex-1 flex-col gap-0.5">
                <span className="truncate font-semibold">{f.name}</span>
                <span className="truncate text-[12.5px] text-fg-muted" title={f.inputFile}>
                  {t('schedules.failedOnce.when', { when: formatDateTime(f.at) ?? '', owner: f.owner })}
                  {f.inputFile ? ` · ${displayFolder(f.inputFile.slice(0, f.inputFile.lastIndexOf('/')))}` : ''}
                </span>
                <span className="text-[13px] text-danger-fg">{reasonText(f, true)}</span>
              </span>
              <IconButton
                size="sm"
                variant="ghost"
                aria-label={t('schedules.failedOnce.dismissNamed', { name: f.name })}
                title={t('schedules.failedOnce.dismiss')}
                aria-disabled={dismiss.isPending}
                onClick={() => !dismiss.isPending && dismiss.mutate(f)}
              >
                <X size={16} aria-hidden="true" />
              </IconButton>
            </li>
          ))}
        </ul>
      </section>
    </Card>
  );
}

/** The key on a run put back because its owner already had their limit of background runs going (CWBA-482). */
export const WAITING_PARAM = 'helix.waitingForSlot';

/** CWBA-482: under "Next run", that this run waits for one of its owner's other background runs to finish. */
export function WaitingMark({ job }: { job: ScheduledJob }) {
  const session = useSession().data;
  const count = Number(job.params[WAITING_PARAM]);
  if (!Number.isInteger(count) || count < 1 || job.state === 'complete') return null;
  const own = session?.userName === job.owner;
  return (
    <span
      className="mt-1 flex max-w-[320px] items-center gap-1.5 whitespace-normal text-[12.5px] text-fg-soft"
      title={t('schedules.waiting.hint', { count })}
    >
      <Hourglass size={13} aria-hidden="true" className="shrink-0" />
      {own ? t('schedules.waiting.markOwn', { count }) : t('schedules.waiting.mark', { count, owner: job.owner })}
    </span>
  );
}
