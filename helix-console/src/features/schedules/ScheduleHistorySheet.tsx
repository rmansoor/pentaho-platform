/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { useQuery } from '@tanstack/react-query';
import { Dialog } from '@helix/ui';
import { schedulerKeys, useSchedulerSource } from '../../api/scheduler-context';
import type { ScheduledJob } from '../../api/scheduler';
import { formatDateTime } from '../files/format';
import { failureText, historyRows, KIND_KEY, queuedReason } from './schedule-events';
import { t } from '../../i18n';

/** What a RAN event's detail says (CWBA-606; WAITING: put back for later, CWBA-713); any other value isn't shown. */
const RAN_STATUS = ['RUNNING', 'DONE', 'FAILED', 'WAITING'] as const;

/** CWBA-608: a schedule's due times in the last 30 days that no server ran (skipped, missed) or ran again elsewhere. */
export function ScheduleHistorySheet({ target, onClose }: { target: ScheduledJob | null; onClose: () => void }) {
  return (
    <Dialog
      variant="sheet"
      open={target !== null}
      onClose={onClose}
      title={target ? t('schedules.history.title', { name: target.name }) : ''}
      description={t('schedules.history.description')}
      actions={null}
    >
      {target && <HistoryBody key={target.id} job={target} />}
    </Dialog>
  );
}

function HistoryBody({ job }: { job: ScheduledJob }) {
  const source = useSchedulerSource();
  const events = useQuery({
    queryKey: [...schedulerKeys.all, 'events', job.id],
    queryFn: ({ signal }) => source.jobEvents(job.id, signal),
    retry: false,
  });
  if (events.isPending) return <p className="text-fg-muted">{t('schedules.history.loading')}</p>;
  if (events.isError) return <p role="alert" className="text-danger-fg">{t('schedules.history.failed', { message: events.error.message })}</p>;
  if (events.data === null) return <p className="text-fg-muted">{t('schedules.history.unavailable')}</p>;
  const rows = historyRows(events.data.events);
  // CWBA-1012: a single server lists the runs, and says it doesn't record skipped runs
  const note = events.data.skippedRecorded ? null : <p className="text-fg-muted">{t('schedules.history.unavailable')}</p>;
  if (!rows.length) {
    return (
      <>
        {note}
        <p className="text-fg-muted">{t('schedules.history.none')}</p>
      </>
    );
  }
  return (
    <>
      {note}
      <ol className="m-0 flex list-none flex-col gap-2 p-0" aria-label={t('schedules.history.title', { name: job.name })}>
        {rows.map((row) => (
          <li key={`${row.kind}-${row.at.getTime()}`} className="rounded-control border border-divider px-3 py-2">
            <div className="font-semibold">
              {row.count > 1
                ? t('schedules.history.missedSpan', { count: row.count, from: formatDateTime(row.from ?? row.at) ?? '', to: formatDateTime(row.at) ?? '' })
                : t(`schedules.history.kind.${KIND_KEY[row.kind]}`)}
              {row.kind === 'RAN' && RAN_STATUS.includes(row.detail as (typeof RAN_STATUS)[number]) && (
                <span className="font-normal"> · {t(`schedules.history.ranStatus.${row.detail as (typeof RAN_STATUS)[number]}`)}</span>
              )}
            </div>
            <div className="text-[12.5px] text-fg-muted">
              {row.count === 1 && t('schedules.history.due', { when: formatDateTime(row.at) ?? '' })}
              {row.server && <span className="ml-2">{t(row.kind === 'QUEUED' ? 'schedules.history.cutOffOn' : 'schedules.history.onServer', { server: row.server })}</span>}
            </div>
            {row.kind === 'RECOVERED' && row.detail && <div className="text-[12.5px] text-fg-soft">{t('schedules.history.cutOffOn', { server: row.detail })}</div>}
            {row.kind === 'QUEUED' && <QueuedReason detail={row.detail} />}
            {row.kind === 'RAN' && row.detail === 'FAILED' && failureText(row.reason, row.reasonCode, row.at) && (
              <div className="text-[12.5px] text-danger-fg">{failureText(row.reason, row.reasonCode, row.at)}</div>
            )}
            {row.kind !== 'RAN' && row.kind !== 'RECOVERED' && row.kind !== 'QUEUED' && row.detail && <div className="text-[12.5px] text-fg-soft">{row.detail}</div>}
          </li>
        ))}
      </ol>
    </>
  );
}

/** Why a run waits in the run queue (CWBA-612). */
function QueuedReason({ detail }: { detail: string | null }) {
  const reason = queuedReason(detail);
  if (reason === null) return null;
  return (
    <div className="text-[12.5px] text-fg-soft">
      {reason === 'server' ? t('schedules.history.queuedServer') : t('schedules.history.queuedOwner', { count: reason.owner })}
    </div>
  );
}
