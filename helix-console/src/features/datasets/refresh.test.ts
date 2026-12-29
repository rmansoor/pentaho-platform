/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { beforeAll, describe, expect, it } from 'vitest';
import { loadTexts } from '../../i18n';

// The Schedules texts load with their area (not in the first download).
beforeAll(() => loadTexts('schedules'));
import { datasetCron, describeSchedule, newDatasetRecurrence, recurrenceFromSchedule, secondsTaken } from './refresh';

const base = newDatasetRecurrence(new Date(2026, 10, 28, 9, 20));

describe('dataset schedules', () => {
  it('starts daily at the next whole hour', () => {
    expect(base).toMatchObject({ repeat: 'daily', startTime: '10:00' });
  });

  it('writes seven-field cron for every recurrence', () => {
    expect(datasetCron({ ...base, repeat: 'daily', startTime: '06:05' })).toBe('0 5 6 * * ? *');
    expect(datasetCron({ ...base, repeat: 'weekly', weekdays: [2, 3, 4, 5, 6], startTime: '07:30' })).toBe('0 30 7 ? * 2-6 *');
    expect(datasetCron({ ...base, repeat: 'monthly', dayOfMonth: 1, startTime: '00:00' })).toBe('0 0 0 1 * ? *');
    expect(datasetCron({ ...base, repeat: 'cron', cron: '0 0/30 8-18 ? * 2-6' })).toBe('0 0/30 8-18 ? * 2-6 *');
  });

  it('reads a saved schedule back onto the fields', () => {
    expect(recurrenceFromSchedule({ cron: '0 5 6 * * ? *', timeZone: 'Europe/Berlin' }, base)).toMatchObject({ repeat: 'daily', startTime: '06:05', timeZone: 'Europe/Berlin' });
    expect(recurrenceFromSchedule({ cron: '0 30 7 ? * 2,4 *' }, base)).toMatchObject({ repeat: 'weekly', weekdays: [2, 4], startTime: '07:30' });
    expect(recurrenceFromSchedule({ cron: '0 0 0 15 * ? *' }, base)).toMatchObject({ repeat: 'monthly', dayOfMonth: 15, startTime: '00:00' });
    expect(recurrenceFromSchedule({ cron: '0 0/30 8-18 ? * 2-6 *' }, base)).toMatchObject({ repeat: 'cron', cron: '0 0/30 8-18 ? * 2-6 *' });
  });

  it('round-trips through the fields', () => {
    for (const cron of ['0 5 6 * * ? *', '0 30 7 ? * 2-6 *', '0 0 0 15 * ? *']) {
      expect(datasetCron(recurrenceFromSchedule({ cron }, base))).toBe(cron);
    }
  });

  it('describes a schedule', () => {
    expect(describeSchedule({ cron: '0 0 6 * * ? *' })).toBe('Every day at 6:00 AM');
    expect(describeSchedule({ cron: '0 30 7 ? * 2-6 *' })).toBe('Weekdays at 7:30 AM');
  });

  it('says how long a load took', () => {
    expect(secondsTaken({ id: 'r', mode: 'LOAD', trigger: 'USER', state: 'SUCCEEDED', warnings: [], started: '2026-11-28T09:00:00Z', finished: '2026-11-28T09:00:03.400Z' })).toBe(3);
    expect(secondsTaken({ id: 'r', mode: 'LOAD', trigger: 'USER', state: 'SUCCEEDED', warnings: [], started: '2026-11-28T09:00:00Z', finished: '2026-11-28T09:00:00.100Z' })).toBe(1);
  });
});
