/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import type { DatasetRefresh, DatasetSchedule } from '../../api/datasets';
import type { ScheduledJob } from '../../api/scheduler';
import { cronFor, describeForm, newScheduleForm, recurrenceFromJob, type Recurrence, type Repeat } from '../schedules/schedule-form';

/** A dataset's schedule is a cron expression alone, so these are the recurrences it offers. */
export const DATASET_REPEATS: Repeat[] = ['daily', 'weekly', 'monthly', 'cron'];

/** Defaults for a new dataset schedule: daily at the next whole hour, in the browser's time zone. */
export function newDatasetRecurrence(now = new Date()): Recurrence {
  const { repeat: _ignored, ...form } = newScheduleForm('/dataset', '/', now);
  return { ...form, repeat: 'daily' };
}

/**
 * The Quartz cron for a dataset schedule, with the year field (the 11.1 scheduler reads every job's
 * cron back with a parser that requires it).
 */
export function datasetCron(r: Recurrence): string {
  if (r.repeat === 'daily') {
    const [h, m] = r.startTime.split(':').map(Number) as [number, number];
    return `0 ${m} ${h} * * ? *`;
  }
  return cronFor(r);
}

/** A saved schedule back onto the recurrence fields: daily, weekly and monthly where it is one, otherwise as typed. */
export function recurrenceFromSchedule(schedule: DatasetSchedule, base: Recurrence): Recurrence {
  const daily = /^0 (\d+) (\d+) \* \* \?(?: \*)?$/.exec(schedule.cron.trim());
  const timeZone = schedule.timeZone ?? base.timeZone;
  if (daily) {
    return { ...base, timeZone, repeat: 'daily', startTime: `${daily[2]!.padStart(2, '0')}:${daily[1]!.padStart(2, '0')}` };
  }
  const job = { trigger: { type: 'complexJobTrigger', cronString: schedule.cron, timeZone } } as unknown as ScheduledJob;
  return { ...recurrenceFromJob(job, base), startDate: base.startDate, endDate: '' };
}

/** "Every day at 06:00", "Weekdays at 07:30"…, in the console's language. */
export function describeSchedule(schedule: DatasetSchedule): string {
  return describeForm(recurrenceFromSchedule(schedule, newDatasetRecurrence()));
}

/** How long a load took, in whole seconds (at least 1), when it finished. */
export function secondsTaken(r: DatasetRefresh): number | null {
  if (!r.finished) return null;
  const ms = Date.parse(r.finished) - Date.parse(r.started);
  return Number.isFinite(ms) ? Math.max(1, Math.round(ms / 1000)) : null;
}
