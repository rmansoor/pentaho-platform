/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { beforeAll, describe, expect, it } from 'vitest';
import {
  addressProblem,
  toJobParameters,
  buildScheduleRequest,
  describeForm,
  formFromJob,
  newScheduleForm,
  scheduleFormProblem,
  weekdaysToCron,
  type ScheduleForm,
} from './schedule-form';
import { type ScheduledJob } from '../../api/scheduler';
import { parseJobsResponse } from '../../api/scheduler-http';
import { loadTexts } from '../../i18n';

// The Schedules texts load with their area (not in the first download).
beforeAll(() => loadTexts('schedules'));
import { parameterUiUrl } from './ReportParameters';

const base = (over: Partial<ScheduleForm> = {}): ScheduleForm => ({
  ...newScheduleForm('/public/Reports/Sales.prpt', '/home/admin', new Date(2026, 10, 25, 9, 30)),
  timeZone: 'America/New_York',
  ...over,
});

describe('buildScheduleRequest', () => {
  it('daily: simpleJobTrigger with java.util.Date start offsets and the owner parameter', () => {
    const body = buildScheduleRequest(base({ startDate: '2026-11-26', startTime: '06:15' }), '/public/Reports/Sales.prpt', 'admin');
    expect(body).toEqual({
      jobName: 'Sales',
      inputFile: '/public/Reports/Sales.prpt',
      outputFile: '/home/admin',
      timeZone: 'America/New_York',
      simpleJobTrigger: {
        uiPassParam: 'DAILY',
        repeatInterval: 86400,
        repeatCount: -1,
        startHour: 6,
        startMin: 15,
        startYear: 126,
        startMonth: 10,
        startDay: 26,
        endTime: null,
      },
      // the output's options as the scheduler reads them: typed job parameters (it ignores top-level fields)
      jobParameters: [
        { name: 'autoCreateUniqueFilename', type: 'boolean', stringValue: ['true'] },
        { name: 'ActionAdapterQuartzJob-ActionUser', type: 'string', stringValue: ['admin'] },
      ],
    });
  });

  it("sends the timestamp and overwrite as the scheduler reads them, never as top-level fields", () => {
    const body = buildScheduleRequest(base({ dateFormat: 'yyyy-MM-dd', overwrite: true }), '/f.prpt', 'admin');
    expect(body.jobParameters).toEqual(
      expect.arrayContaining([
        { name: 'appendDateFormat', type: 'string', stringValue: ['yyyy-MM-dd'] },
        { name: 'autoCreateUniqueFilename', type: 'boolean', stringValue: ['false'] },
      ]),
    );
    expect(body).not.toHaveProperty('overwriteFile');
    expect(body).not.toHaveProperty('appendDateFormat');
  });

  it('once and every N hours', () => {
    const once = buildScheduleRequest(base({ repeat: 'once', endDate: '2026-12-31' }), '/f.prpt', 'admin');
    expect(once.simpleJobTrigger).toMatchObject({ uiPassParam: 'RUN_ONCE', repeatInterval: 0, repeatCount: 0, endTime: null });
    const hours = buildScheduleRequest(base({ repeat: 'hours', interval: 3, endDate: '2026-12-31' }), '/f.prpt', 'admin');
    expect(hours.simpleJobTrigger).toMatchObject({ uiPassParam: 'HOURS', repeatInterval: 10800, repeatCount: -1, endTime: '2026-12-31T23:59:59' });
  });

  it('weekly uses numeric Quartz days (immune to the named-day bug), monthly uses day of month', () => {
    const weekly = buildScheduleRequest(base({ repeat: 'weekly', weekdays: [6, 2, 3, 4, 5], startTime: '07:00' }), '/f.prpt', 'admin');
    expect(weekly.cronJobTrigger).toMatchObject({ uiPassParam: 'CRON', cronString: '0 0 7 ? * 2-6 *' });
    const someDays = buildScheduleRequest(base({ repeat: 'weekly', weekdays: [2, 4, 1], startTime: '18:30' }), '/f.prpt', 'admin');
    expect(someDays.cronJobTrigger?.cronString).toBe('0 30 18 ? * 1,2,4 *');
    const monthly = buildScheduleRequest(base({ repeat: 'monthly', dayOfMonth: 15, startTime: '08:05' }), '/f.prpt', 'admin');
    expect(monthly.cronJobTrigger?.cronString).toBe('0 5 8 15 * ? *');
  });

  it('adds the jobId for updates', () => {
    expect(buildScheduleRequest(base(), '/f.prpt', 'admin', 'admin\tSales\t1')).toHaveProperty('jobId', 'admin\tSales\t1');
  });
});

describe('form helpers', () => {
  it('compresses contiguous weekdays into a range', () => {
    expect(weekdaysToCron([2, 3, 4, 5, 6])).toBe('2-6');
    expect(weekdaysToCron([1, 7])).toBe('1,7');
    expect(weekdaysToCron([3, 4])).toBe('3,4');
  });

  it('explains what is missing', () => {
    expect(scheduleFormProblem(base({ name: ' ' }))).toBe('Enter a name for the output file');
    expect(scheduleFormProblem(base({ repeat: 'weekly', weekdays: [] }))).toBe('Choose at least one day');
    expect(scheduleFormProblem(base({ outputFolder: 'home' }))).toBe('Choose a folder for the output');
    expect(scheduleFormProblem(base({ endDate: '2020-01-01' }))).toBe('The end date is before the start date');
    expect(scheduleFormProblem(base())).toBeNull();
  });

  it('describes the schedule in words', () => {
    expect(describeForm(base({ repeat: 'weekly', weekdays: [2, 3, 4, 5, 6], startTime: '07:00' }))).toBe('Weekdays at 7:00 AM');
    expect(describeForm(base({ repeat: 'minutes', interval: 15 }))).toBe('Every 15 minutes');
  });

  it('uses the display title for a new schedule when given', () => {
    expect(newScheduleForm('/r/Top Customers (report).prpt', '/h', new Date(), 'Top Customers').name).toBe('Top Customers');
    expect(newScheduleForm('/r/Top Customers (report).prpt', '/h').name).toBe('Top Customers (report)');
  });

  it('shows an existing start time as wall-clock time in the schedule time zone', () => {
    const job: ScheduledJob = {
      id: 'x', name: 'n', owner: 'a', state: 'active', inputFile: '/f.prpt', nextRun: null, lastRun: null, recurrence: '', params: {},
      trigger: { type: 'simpleJobTrigger', repeatInterval: 86400, timeZone: 'Europe/London', startTime: new Date('2026-11-26T06:30:00Z') },
    };
    expect(formFromJob(job, '/h')).toMatchObject({ repeat: 'daily', startDate: '2026-11-26', startTime: '06:30', timeZone: 'Europe/London' });
    const tokyo = { ...job, trigger: { ...job.trigger, timeZone: 'Asia/Tokyo' } };
    expect(formFromJob(tokyo, '/h')).toMatchObject({ startDate: '2026-11-26', startTime: '15:30' });
  });

  it('reads an existing job back into the form', () => {
    const job = (trigger: ScheduledJob['trigger']): ScheduledJob => ({
      id: 'x',
      name: 'Weekday sales',
      owner: 'admin',
      state: 'active',
      inputFile: '/public/Reports/Sales.prpt',
      outputFolder: '/home/admin/out',
      nextRun: null,
      lastRun: null,
      recurrence: '',
      params: {},
      trigger,
    });
    const weekly = formFromJob(job({ type: 'complexJobTrigger', cronString: '0 0 7 ? * 2-6 *', timeZone: 'Europe/London' }), '/home/admin');
    expect(weekly).toMatchObject({ repeat: 'weekly', weekdays: [2, 3, 4, 5, 6], startTime: '07:00', outputFolder: '/home/admin/out', timeZone: 'Europe/London' });
    expect(formFromJob(job({ type: 'simpleJobTrigger', repeatInterval: 7200 }), '/h')).toMatchObject({ repeat: 'hours', interval: 2 });
    expect(formFromJob(job({ type: 'complexJobTrigger', cronString: '0 5 8 15 * ? *' }), '/h')).toMatchObject({ repeat: 'monthly', dayOfMonth: 15, startTime: '08:05' });
    expect(formFromJob(job({ type: 'complexJobTrigger', cronString: '0 0/5 * * * ?' }), '/h')).toMatchObject({ repeat: 'cron', cron: '0 0/5 * * * ?' });
  });
});

describe('report parameters and email', () => {
  it('types prompt values the way the GWT dialog does and skips system parameters', () => {
    const date = new Date(2026, 10, 26, 9, 30, 0, 0);
    const params = toJobParameters({
      LINE: 'Ships',
      LIMIT: 10,
      FLAG: false,
      WHEN: date,
      CODES: ['a', 'b'],
      EMPTY: [],
      NOTHING: null,
      _SCH_EMAIL_TO: 'x@y.z',
      'ActionAdapterQuartzJob-ActionUser': 'pat',
    });
    expect(params.map((p) => [p.name, p.type])).toEqual([
      ['LINE', 'string'],
      ['LIMIT', 'number'],
      ['FLAG', 'boolean'],
      ['WHEN', 'date'],
      ['CODES', 'string[]'],
    ]);
    expect(params[3]!.stringValue[0]).toMatch(/^2026-11-26T09:30:00\.000[+-]\d{2}:\d{2}$/);
  });

  it('round-trips email settings and saved report values through an existing job', () => {
    const form = newScheduleForm('/public/r.prpt', '/home/admin');
    form.email = { ...form.email, enabled: true, to: 'a@b.co', message: 'Hi' };
    const request = buildScheduleRequest(form, '/public/r.prpt', 'admin', undefined, [{ name: 'LINE', type: 'string', stringValue: ['Ships'] }]);
    const params = request.jobParameters;
    const job = parseJobsResponse({
      job: [
        {
          jobId: 'admin\tr\t1',
          jobName: 'r',
          jobParams: {
            jobParams: [
              ...params.map((p) => ({ name: p.name, value: p.stringValue[0] })),
              { name: 'CODES', value: ['a', 'b'] },
              { name: 'lineage-id', value: 'L1' },
            ],
          },
          jobTrigger: { '@type': 'simpleJobTrigger', uiPassParam: 'DAILY', repeatInterval: 86400 },
        },
      ],
    })[0]!;
    const edited = formFromJob(job, '/home/admin');
    expect(edited.email).toMatchObject({ enabled: true, to: 'a@b.co', message: 'Hi', subject: 'r' });
    expect(edited.savedParameters).toEqual({ LINE: ['Ships'], CODES: ['a', 'b'] });
    expect(edited.keep).toEqual([{ name: 'lineage-id', type: 'string', stringValue: ['L1'] }]);
    expect(parameterUiUrl('/public/r.prpt', edited.savedParameters)).toBe('/pentaho/api/repos/:public:r.prpt/parameterUi?LINE=Ships&CODES=a&CODES=b');
  });

  it('keeps the scheduler\'s marks for a missing engine through an edit, never as report parameters (CWBA-1032)', () => {
    const job = parseJobsResponse({
      job: {
        jobId: 'admin\tr\t1',
        jobName: 'r',
        state: 'PAUSED',
        jobParams: {
          jobParams: [
            { name: 'LINE', value: 'Ships' },
            { name: 'helix.pausedFor', value: 'reporting' },
            { name: 'helix.pausedAt', value: '1800000000000' },
            { name: 'helix.missedRuns', value: '2' },
            { name: 'helix.pausedForPermission', value: 'pipelines.run' },
            { name: 'helix.pausedForPermissionName', value: 'Run pipelines' },
          ],
        },
        jobTrigger: { '@type': 'simpleJobTrigger', uiPassParam: 'DAILY', repeatInterval: 86400 },
      },
    })[0]!;
    const edited = formFromJob(job, '/home/admin');
    expect(edited.savedParameters).toEqual({ LINE: ['Ships'] });
    expect(edited.keep).toEqual([
      { name: 'helix.pausedFor', type: 'string', stringValue: ['reporting'] },
      { name: 'helix.pausedAt', type: 'string', stringValue: ['1800000000000'] },
      { name: 'helix.pausedForPermission', type: 'string', stringValue: ['pipelines.run'] },
      { name: 'helix.pausedForPermissionName', type: 'string', stringValue: ['Run pipelines'] },
    ]);
  });

  it('checks email addresses', () => {
    const form = newScheduleForm('/public/r.prpt', '/home/admin');
    expect(scheduleFormProblem({ ...form, email: { ...form.email, enabled: true } })).toBe('Enter valid email addresses to send to');
    expect(scheduleFormProblem({ ...form, email: { ...form.email, enabled: true, to: 'a@b.co; c@d.org' } })).toBeNull();
    expect(scheduleFormProblem({ ...form, email: { ...form.email, enabled: true, to: 'a@b.co', cc: 'nope' } })).toBe('Check the Cc and Bcc addresses');
    expect(addressProblem('', true)).toBe(false);
  });
});

describe('More recurrences (CWBA-33, SWZ-02)', () => {
  const jobWith = (trigger: Record<string, unknown>): ScheduledJob => ({
    id: 'x',
    name: 'Sales',
    owner: 'admin',
    state: 'active',
    inputFile: '/f.prpt',
    outputFolder: '/home/admin',
    nextRun: null,
    lastRun: null,
    recurrence: '',
    params: {},
    trigger: { timeZone: 'America/New_York', ...trigger } as ScheduledJob['trigger'],
  });
  /** Build the request, read it back as the server reports it, and get the same form. */
  const roundTrip = (form: ScheduleForm) => {
    const request = buildScheduleRequest(form, '/f.prpt', 'admin');
    const trigger = request.cronJobTrigger
      ? { type: 'complexJobTrigger', cronString: request.cronJobTrigger.cronString }
      : { type: 'simpleJobTrigger', uiPassParam: request.simpleJobTrigger!.uiPassParam, repeatInterval: request.simpleJobTrigger!.repeatInterval };
    return { request, back: formFromJob(jobWith(trigger), '/home/admin') };
  };

  it('every N seconds', () => {
    const { request, back } = roundTrip(base({ repeat: 'seconds', interval: 30 }));
    expect(request.simpleJobTrigger).toMatchObject({ uiPassParam: 'SECONDS', repeatInterval: 30, repeatCount: -1 });
    expect(back).toMatchObject({ repeat: 'seconds', interval: 30 });
    expect(describeForm(base({ repeat: 'seconds', interval: 30 }))).toBe('Every 30 seconds');
  });

  it('monthly on the Nth weekday, and on the last one', () => {
    const second = roundTrip(base({ repeat: 'monthly', monthlyBy: 'weekday', monthWeek: 2, monthWeekday: 3, startTime: '09:15' }));
    expect(second.request.cronJobTrigger).toMatchObject({ cronString: '0 15 9 ? * 3#2 *' });
    expect(second.back).toMatchObject({ repeat: 'monthly', monthlyBy: 'weekday', monthWeek: 2, monthWeekday: 3, startTime: '09:15' });
    expect(describeForm(base({ repeat: 'monthly', monthlyBy: 'weekday', monthWeek: 2, monthWeekday: 3, startTime: '09:15' }))).toBe('Monthly on the second Tuesday at 9:15 AM');

    const last = roundTrip(base({ repeat: 'monthly', monthlyBy: 'weekday', monthWeek: 5, monthWeekday: 6, startTime: '17:00' }));
    expect(last.request.cronJobTrigger).toMatchObject({ cronString: '0 0 17 ? * 6L *' });
    expect(last.back).toMatchObject({ monthlyBy: 'weekday', monthWeek: 5, monthWeekday: 6 });
    // By day still round-trips as before.
    expect(roundTrip(base({ repeat: 'monthly', monthlyBy: 'day', dayOfMonth: 15, startTime: '08:05' })).back).toMatchObject({ repeat: 'monthly', monthlyBy: 'day', dayOfMonth: 15 });
  });

  it('yearly', () => {
    const { request, back } = roundTrip(base({ repeat: 'yearly', month: 3, dayOfMonth: 14, startTime: '08:30' }));
    expect(request.cronJobTrigger).toMatchObject({ cronString: '0 30 8 14 3 ? *' });
    expect(back).toMatchObject({ repeat: 'yearly', month: 3, dayOfMonth: 14, startTime: '08:30' });
    expect(describeForm(base({ repeat: 'yearly', month: 3, dayOfMonth: 14, startTime: '08:30' }))).toBe('Every year on March 14 at 8:30 AM');
    expect(scheduleFormProblem(base({ repeat: 'yearly', month: 2, dayOfMonth: 30 }))).toBe('Choose a day of the month');
    expect(scheduleFormProblem(base({ repeat: 'yearly', month: 2, dayOfMonth: 29 }))).toBeNull();
  });
});
