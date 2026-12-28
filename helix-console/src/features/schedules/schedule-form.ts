/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import type { ScheduledJob } from '../../api/scheduler';
import { currentLocale, t } from '../../i18n';

/*
 * The schedule wizard's state and its translation to the scheduler plugin's JobScheduleRequest.
 *
 * Encoding (matches what the server accepts from the GWT dialog):
 * - once, minutes, hours, daily -> simpleJobTrigger { uiPassParam, repeatInterval (seconds),
 *   repeatCount (-1 forever, 0 once), startHour/Min/Year/Month/Day, endTime }
 * - weekly, monthly, cron -> cronJobTrigger { uiPassParam: "CRON", cronString, start..., endTime }
 *   Weekly days are sent as Quartz numbers (SUN=1..SAT=7), never names: servers without the
 *   day-of-week fix shift named days a day earlier.
 * Start fields use java.util.Date offsets: startYear = year - 1900, startMonth = month - 1.
 * The owner goes in as the ActionAdapterQuartzJob-ActionUser parameter (EE refuses jobs without it).
 * Report parameters come from the content's own prompt (see ReportParameters) and are sent as
 * job parameters, typed like the GWT dialog types them. Email goes in as _SCH_EMAIL_* parameters.
 */

export interface JobParameter {
  name: string;
  type: string;
  stringValue: string[];
}

export interface ScheduleEmail {
  enabled: boolean;
  to: string;
  cc: string;
  bcc: string;
  subject: string;
  message: string;
  attachmentName: string;
}

const EMAIL_KEYS = {
  to: '_SCH_EMAIL_TO',
  cc: '_SCH_EMAIL_CC',
  bcc: '_SCH_EMAIL_BCC',
  subject: '_SCH_EMAIL_SUBJECT',
  message: '_SCH_EMAIL_MESSAGE',
  attachmentName: '_SCH_EMAIL_ATTACHMENT_NAME',
} as const;

export const ACTION_USER = 'ActionAdapterQuartzJob-ActionUser';

/**
 * Job parameters the console sets itself or the server adds; never sent as report parameters and
 * never fed back into the report prompt.
 */
/** CWBA-1032, CWBA-1130: the scheduler's marks an edit sends back unchanged (EnginePause, PermissionPause). */
const KEPT_MARKS = [
  'helix.pausedFor',
  'helix.pausedAt',
  'helix.skipBefore',
  'helix.pausedForPermission',
  'helix.pausedForPermissionName',
];

export function isSystemParameter(name: string): boolean {
  return (
    name.startsWith('_SCH_EMAIL') ||
    name.startsWith('ActionAdapterQuartzJob-') ||
    name === 'lineage-id' ||
    name === 'uiPassParam' ||
    // CWBA-1032: the scheduler's own marks for a missing engine plugin
    name.startsWith('helix.') ||
    // the output's options (CWBA-374): sent from the form, as typed parameters (outputOptions)
    name === 'appendDateFormat' ||
    name === 'autoCreateUniqueFilename'
  );
}

const isDate = (v: unknown): v is Date => Object.prototype.toString.call(v) === '[object Date]';
const pad3 = (n: number) => String(n).padStart(3, '0');
/** GWT's ISO_8601 format: 2026-11-26T09:00:00.000-05:00. */
function isoWithOffset(d: Date): string {
  const off = -d.getTimezoneOffset();
  const sign = off >= 0 ? '+' : '-';
  const abs = Math.abs(off);
  return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())}T${pad(d.getHours())}:${pad(d.getMinutes())}:${pad(d.getSeconds())}.${pad3(d.getMilliseconds())}${sign}${pad(Math.floor(abs / 60))}:${pad(abs % 60)}`;
}

/**
 * The prompt's getParams() map as job parameters, typed exactly as ScheduleParamsWizardPanel does
 * (number, boolean, date, string, or the [] forms; anything else is dropped). Dates are checked by
 * tag, not instanceof, because they come from the prompt's iframe.
 */
export function toJobParameters(values: Record<string, unknown>): JobParameter[] {
  const out: JobParameter[] = [];
  const one = (v: unknown): [string, string] | null =>
    typeof v === 'number' ? ['number', String(v)]
    : typeof v === 'boolean' ? ['boolean', v ? 'true' : 'false']
    : isDate(v) ? ['date', isoWithOffset(v)]
    : typeof v === 'string' ? ['string', v]
    : null;
  for (const [name, value] of Object.entries(values)) {
    if (isSystemParameter(name)) continue;
    if (Array.isArray(value)) {
      if (value.length === 0) continue;
      let type: string | null = null;
      const list: string[] = [];
      for (const item of value) {
        const typed = one(item);
        if (typed) {
          type ??= `${typed[0]}[]`;
          list.push(typed[1]);
        }
      }
      if (type) out.push({ name, type, stringValue: list });
    } else {
      const typed = one(value);
      if (typed) out.push({ name, type: typed[0], stringValue: [typed[1]] });
    }
  }
  return out;
}

export function emailParameters(email: ScheduleEmail): JobParameter[] {
  if (!email.enabled) return [];
  return (Object.keys(EMAIL_KEYS) as Array<keyof typeof EMAIL_KEYS>).map((k) => ({
    name: EMAIL_KEYS[k],
    type: 'string',
    stringValue: [email[k].trim()],
  }));
}

const EMAIL_RE = /^[^\s@,;]+@[^\s@,;]+\.[^\s@,;]+$/;
/** Comma- or semicolon-separated addresses; empty is fine when `optional`. */
export function addressProblem(list: string, optional: boolean): boolean {
  const parts = list.split(/[,;]/).map((p) => p.trim()).filter(Boolean);
  if (!parts.length) return !optional;
  return parts.some((p) => !EMAIL_RE.test(p));
}

export type Repeat = 'once' | 'seconds' | 'minutes' | 'hours' | 'daily' | 'weekly' | 'monthly' | 'yearly' | 'cron';

/** Monthly on the Nth weekday (SWZ-02): week 1–4, or 5 for the last one of the month. */
export const LAST_WEEK = 5;

export interface ScheduleForm {
  /** The schedule's name, which is also the generated content's name (the output is <folder>/<name>.<ext>). */
  name: string;
  outputFolder: string;
  /** A date format to append to the output's name ('' for none), as Run in background offers (CWBA-374). */
  dateFormat: string;
  /** Replace a file of the same name; otherwise the server adds a number. */
  overwrite: boolean;
  repeat: Repeat;
  /** Every N minutes / hours. */
  interval: number;
  /** Quartz day numbers, 1 = Sunday … 7 = Saturday. */
  weekdays: number[];
  /** 1–31 for monthly (by day) and yearly. */
  dayOfMonth: number;
  /** Monthly: on a day number ('day'), or on the Nth weekday ('weekday'). */
  monthlyBy?: 'day' | 'weekday';
  /** Monthly by weekday: 1–4, or LAST_WEEK. */
  monthWeek?: number;
  /** Monthly by weekday: Quartz day, 1 = Sunday … 7 = Saturday. */
  monthWeekday?: number;
  /** Yearly: 1–12. */
  month?: number;
  cron: string;
  /** yyyy-mm-dd and HH:mm, in `timeZone`. */
  startDate: string;
  startTime: string;
  /** yyyy-mm-dd or '' for no end. */
  endDate: string;
  timeZone: string;
  email: ScheduleEmail;
  /** Report parameter values saved with the job being edited, to prefill the prompt. */
  savedParameters: Record<string, string[]>;
  /** Server-side parameters to carry over unchanged on edit (lineage-id). */
  keep: JobParameter[];
}

/** The "when" part of a schedule, shared with blockout times. */
export type Recurrence = Pick<
  ScheduleForm,
  'repeat' | 'interval' | 'weekdays' | 'dayOfMonth' | 'monthlyBy' | 'monthWeek' | 'monthWeekday' | 'month' | 'cron' | 'startDate' | 'startTime' | 'endDate' | 'timeZone'
>;

/** Day names in the console's language: 2026-11-01 was a Sunday, so Quartz day d is 2026-11-(d). */
const dayName = (quartzDay: number, weekday: 'short' | 'long') =>
  new Intl.DateTimeFormat(currentLocale(), { weekday, timeZone: 'UTC' }).format(Date.UTC(2026, 10, quartzDay));
const weekday = (value: number) => ({
  value,
  get short() {
    return dayName(value, 'short');
  },
  get long() {
    return dayName(value, 'long');
  },
});

/** Monday first, as the GWT dialog lists them. */
export const WEEKDAYS: { value: number; readonly short: string; readonly long: string }[] = [2, 3, 4, 5, 6, 7, 1].map(weekday);

const pad = (n: number) => String(n).padStart(2, '0');
export const localDate = (d: Date) => `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())}`;
export const browserTimeZone = () => Intl.DateTimeFormat().resolvedOptions().timeZone;

/** Defaults for a new schedule of `file`: daily at the next whole hour, from today. */
export function newScheduleForm(file: string, home: string, now = new Date(), title?: string): ScheduleForm {
  const name = title?.trim() || file.slice(file.lastIndexOf('/') + 1).replace(/\.[^.]+$/, '');
  const next = new Date(now);
  next.setMinutes(0, 0, 0);
  next.setHours(next.getHours() + 1);
  return {
    name,
    outputFolder: home,
    dateFormat: '',
    overwrite: false,
    repeat: 'daily',
    interval: 1,
    weekdays: [2, 3, 4, 5, 6],
    dayOfMonth: next.getDate(),
    monthlyBy: 'day',
    monthWeek: Math.min(LAST_WEEK - 1, Math.ceil(next.getDate() / 7)),
    monthWeekday: next.getDay() + 1,
    month: next.getMonth() + 1,
    cron: '0 0 7 ? * 2-6',
    startDate: localDate(next),
    startTime: `${pad(next.getHours())}:00`,
    endDate: '',
    timeZone: browserTimeZone(),
    email: { enabled: false, to: '', cc: '', bcc: '', subject: name, message: '', attachmentName: name },
    savedParameters: {},
    keep: [],
  };
}

/** Why the form can't be saved yet, or null. */
export function scheduleFormProblem(form: ScheduleForm): string | null {
  if (!form.name.trim()) return t('schedules.form.problems.name');
  if (/[\\/\t]/.test(form.name)) return t('schedules.form.problems.nameCharacters');
  if (form.outputFolder.startsWith('cloud:')) {
    // a cloud connection (CWBA-377): one chosen, a folder under its root
    const rest = form.outputFolder.slice('cloud:'.length);
    if (!rest || rest.startsWith('/')) return t('schedules.cloud.chooseConnection');
    const folder = rest.includes('/') ? rest.slice(rest.indexOf('/') + 1) : '';
    if (/(^|\/)\.\.(\/|$)|\\|%/.test(folder) || folder.startsWith('/')) return t('schedules.cloud.badFolder');
  } else if (form.outputFolder.startsWith('connector:')) {
    // a report's rows to a connector table (CWBA-729): the sheet checks the connection and table; no email
    return recurrenceProblem(form);
  } else if (!form.outputFolder.startsWith('/')) return t('schedules.form.problems.folder');
  return recurrenceProblem(form) ?? emailProblem(form.email);
}

/** Why a recurrence isn't complete yet, or null. */
export function recurrenceProblem(form: Recurrence): string | null {
  if (!/^\d{4}-\d{2}-\d{2}$/.test(form.startDate) || !/^\d{2}:\d{2}$/.test(form.startTime)) return t('schedules.form.problems.start');
  if ((form.repeat === 'seconds' || form.repeat === 'minutes' || form.repeat === 'hours') && !(form.interval >= 1)) return t('schedules.form.problems.interval');
  if (form.repeat === 'weekly' && form.weekdays.length === 0) return t('schedules.form.problems.day');
  if (form.repeat === 'monthly' && form.monthlyBy !== 'weekday' && !(form.dayOfMonth >= 1 && form.dayOfMonth <= 31)) return t('schedules.form.problems.dayOfMonth');
  if (form.repeat === 'monthly' && form.monthlyBy === 'weekday' && !(form.monthWeekday! >= 1 && form.monthWeekday! <= 7 && form.monthWeek! >= 1 && form.monthWeek! <= LAST_WEEK)) {
    return t('schedules.form.problems.day');
  }
  if (form.repeat === 'yearly') {
    const month = form.month ?? 0;
    // A day the month has (29 February is allowed: it runs in leap years).
    const days = month >= 1 && month <= 12 ? new Date(Date.UTC(2024, month, 0)).getUTCDate() : 0;
    if (!(form.dayOfMonth >= 1 && form.dayOfMonth <= days)) return t('schedules.form.problems.dayOfMonth');
  }
  if (form.repeat === 'cron' && form.cron.trim().split(/\s+/).length < 6) return t('schedules.form.problems.cron');
  if (form.endDate && form.endDate < form.startDate) return t('schedules.form.problems.endBeforeStart');
  return null;
}

function emailProblem(email: ScheduleEmail): string | null {
  if (!email.enabled) return null;
  if (addressProblem(email.to, false)) return t('schedules.form.problems.emailTo');
  if (addressProblem(email.cc, true) || addressProblem(email.bcc, true)) return t('schedules.form.problems.emailCc');
  if (!email.attachmentName.trim()) return t('schedules.form.problems.attachment');
  return null;
}

/** "2-6" for Mon–Fri, "2,4,6" otherwise; days sorted Sunday-first as Quartz expects. */
export function weekdaysToCron(days: number[]): string {
  const sorted = [...new Set(days)].sort((a, b) => a - b);
  const contiguous = sorted.length > 2 && sorted.every((d, i) => i === 0 || d === sorted[i - 1]! + 1);
  return contiguous ? `${sorted[0]}-${sorted.at(-1)}` : sorted.join(',');
}

/**
 * The Quartz cron expression for weekly, monthly and cron recurrences, with the year field: the
 * 11.1 scheduler reads every job's cron back with a parser that requires all seven fields.
 */
export function cronFor(form: Recurrence): string {
  const [h, m] = form.startTime.split(':').map(Number) as [number, number];
  if (form.repeat === 'weekly') return `0 ${m} ${h} ? * ${weekdaysToCron(form.weekdays)} *`;
  if (form.repeat === 'monthly' && form.monthlyBy === 'weekday') {
    const nth = form.monthWeek === LAST_WEEK ? 'L' : `#${form.monthWeek ?? 1}`;
    return `0 ${m} ${h} ? * ${form.monthWeekday ?? 2}${nth} *`;
  }
  if (form.repeat === 'monthly') return `0 ${m} ${h} ${form.dayOfMonth} * ? *`;
  if (form.repeat === 'yearly') return `0 ${m} ${h} ${form.dayOfMonth} ${form.month ?? 1} ? *`;
  const typed = form.cron.trim().split(/\s+/);
  return typed.length === 6 ? [...typed, '*'].join(' ') : typed.join(' ');
}

const SECONDS: Partial<Record<Repeat, number>> = { seconds: 1, minutes: 60, hours: 3600, daily: 86400 };
const UI_PASS: Partial<Record<Repeat, string>> = { once: 'RUN_ONCE', seconds: 'SECONDS', minutes: 'MINUTES', hours: 'HOURS', daily: 'DAILY' };

/** The JSON body for POST /job (and /job/update with `jobId`). `reportParameters` come from the prompt. */
export function buildScheduleRequest(form: ScheduleForm, inputFile: string, owner: string, jobId?: string, reportParameters: JobParameter[] = []) {
  // rows written to a connector table (CWBA-729) make no file: no email, no file name options
  const rows = form.outputFolder.startsWith('connector:');
  return {
    ...(jobId ? { jobId } : {}),
    jobName: form.name.trim(),
    inputFile,
    outputFile: form.outputFolder,
    timeZone: form.timeZone,
    ...buildTrigger(form),
    jobParameters: [
      ...reportParameters.filter((p) => !isSystemParameter(p.name)),
      ...(rows ? [] : emailParameters(form.email)),
      ...form.keep,
      ...(rows ? [] : outputOptions(form.dateFormat, form.overwrite)),
      { name: ACTION_USER, type: 'string', stringValue: [owner] },
    ],
  };
}

/**
 * The output's options as the scheduler reads them (CWBA-374): only typed job parameters count, a
 * "string" appendDateFormat and a "boolean" autoCreateUniqueFilename (false = replace a file of the same
 * name). It ignores top-level fields of the request.
 */
export function outputOptions(dateFormat: string, overwrite: boolean): JobParameter[] {
  return [
    ...(dateFormat ? [{ name: 'appendDateFormat', type: 'string', stringValue: [dateFormat] }] : []),
    { name: 'autoCreateUniqueFilename', type: 'boolean', stringValue: [String(!overwrite)] },
  ];
}

/** The trigger half of a JobScheduleRequest: { simpleJobTrigger } or { cronJobTrigger }. */
export function buildTrigger(form: Recurrence) {
  const [year, month, day] = form.startDate.split('-').map(Number) as [number, number, number];
  const [hour, minute] = form.startTime.split(':').map(Number) as [number, number];
  const start = { startHour: hour, startMin: minute, startYear: year - 1900, startMonth: month - 1, startDay: day };
  const endTime = form.endDate && form.repeat !== 'once' ? `${form.endDate}T23:59:59` : null;

  return form.repeat in UI_PASS
      ? {
          simpleJobTrigger: {
            uiPassParam: UI_PASS[form.repeat],
            repeatInterval: form.repeat === 'once' ? 0 : (SECONDS[form.repeat] ?? 0) * (form.repeat === 'daily' ? 1 : form.interval),
            repeatCount: form.repeat === 'once' ? 0 : -1,
            ...start,
            endTime,
          },
        }
    : { cronJobTrigger: { uiPassParam: 'CRON', cronString: cronFor(form), ...start, endTime } };
}

/** Plain-language summary of what the form will do. */
export function describeForm(form: Recurrence): string {
  const at = clockTime(form.startTime);
  switch (form.repeat) {
    case 'once':
      return t('schedules.describe.once', { date: form.startDate, time: at });
    case 'seconds':
      return t('schedules.describe.seconds', { count: form.interval });
    case 'minutes':
      return t('schedules.describe.minutes', { count: form.interval });
    case 'hours':
      return t('schedules.describe.hours', { count: form.interval });
    case 'daily':
      return t('schedules.describe.daily', { time: at });
    case 'weekly':
      return t('schedules.describe.weekly', { days: describeWeekdays(form.weekdays), time: at });
    case 'monthly':
      return form.monthlyBy === 'weekday'
        ? t('schedules.describe.monthlyWeekday', { week: form.monthWeek ?? 1, day: dayName(form.monthWeekday ?? 2, 'long'), time: at })
        : t('schedules.describe.monthly', { day: form.dayOfMonth, time: at });
    case 'yearly':
      return t('schedules.describe.yearly', { date: monthDay(form.month ?? 1, form.dayOfMonth), time: at });
    case 'cron':
      return t('schedules.describe.cron', { cron: form.cron.trim() });
  }
}

/** "21:00" as the console's language writes a time of day ("9:00 PM" in US English), as the time field shows it (CWBA-785, S3). */
export function clockTime(hhmm: string): string {
  const [h, m] = hhmm.split(':').map(Number);
  if (!Number.isInteger(h) || !Number.isInteger(m)) return hhmm;
  try {
    return new Intl.DateTimeFormat(currentLocale(), { hour: 'numeric', minute: '2-digit', timeZone: 'UTC' }).format(Date.UTC(2024, 0, 1, h, m));
  } catch {
    return hhmm;
  }
}

/** "14 March" in the console's language. */
export function monthDay(month: number, day: number): string {
  return new Intl.DateTimeFormat(currentLocale(), { month: 'long', day: 'numeric', timeZone: 'UTC' }).format(Date.UTC(2024, month - 1, day));
}

/** "Weekdays", or the chosen days' short names in the console's language. */
export function describeWeekdays(days: number[]): string {
  if (weekdaysToCron(days) === '2-6') return t('schedules.describe.weekdays');
  const names = WEEKDAYS.filter((d) => days.includes(d.value)).map((d) => d.short);
  return names.length ? new Intl.ListFormat(currentLocale(), { style: 'short', type: 'unit' }).format(names) : t('schedules.describe.noDays');
}

/** Date and time of `date` as seen in `timeZone` ("2026-11-26", "06:30"). */
export function partsInZone(date: Date, timeZone: string): { date: string; time: string } {
  let parts: Intl.DateTimeFormatPart[];
  try {
    parts = new Intl.DateTimeFormat('en-CA', {
      timeZone,
      year: 'numeric',
      month: '2-digit',
      day: '2-digit',
      hour: '2-digit',
      minute: '2-digit',
      hourCycle: 'h23',
    }).formatToParts(date);
  } catch {
    return { date: localDate(date), time: `${pad(date.getHours())}:${pad(date.getMinutes())}` };
  }
  const get = (t: string) => parts.find((p) => p.type === t)?.value ?? '00';
  return { date: `${get('year')}-${get('month')}-${get('day')}`, time: `${get('hour')}:${get('minute')}` };
}

/** Starts editing an existing job: maps its trigger back onto the form where it can. */
export function formFromJob(job: ScheduledJob, home: string): ScheduleForm {
  const base = newScheduleForm(job.inputFile ?? '/x', home);
  return {
    ...base,
    ...recurrenceFromJob(job, base),
    name: job.name,
    outputFolder: job.outputFolder ?? home,
    // as the scheduler keeps them: appendDateFormat, and autoCreateUniqueFilename (false = overwrite)
    dateFormat: job.params.appendDateFormat ?? '',
    overwrite: job.params.autoCreateUniqueFilename === 'false',
    email: emailFromParams(job.params, job.name),
    savedParameters: Object.fromEntries(Object.entries(job.paramLists ?? {}).filter(([name]) => !isSystemParameter(name))),
    keep: [
      ...(job.params['lineage-id'] ? [{ name: 'lineage-id', type: 'string', stringValue: [job.params['lineage-id']] }] : []),
      // CWBA-1032: a schedule paused for a missing engine stays marked when it is edited, so it still resumes by itself
      ...KEPT_MARKS.filter((name) => job.params[name]).map((name) => ({ name, type: 'string', stringValue: [job.params[name]!] })),
    ],
  };
}

/** Maps a job's trigger back onto the recurrence fields where it can; `base` fills the rest. */
export function recurrenceFromJob(job: ScheduledJob, base: Recurrence): Recurrence {
  const timeZone = job.trigger.timeZone ?? base.timeZone;
  // Start times are instants; show them as wall-clock time in the schedule's own time zone.
  const start = job.trigger.startTime ? partsInZone(job.trigger.startTime, timeZone) : null;
  const form: Recurrence = {
    ...base,
    timeZone,
    startDate: start?.date ?? base.startDate,
    startTime: start?.time ?? base.startTime,
    endDate: job.trigger.endTime ? partsInZone(job.trigger.endTime, timeZone).date : '',
  };
  const interval = job.trigger.repeatInterval ?? 0;
  if (job.trigger.type === 'simpleJobTrigger') {
    if (job.trigger.uiPassParam === 'RUN_ONCE' || interval === 0) return { ...form, repeat: 'once' };
    if (job.trigger.uiPassParam === 'SECONDS' || interval % 60 !== 0) return { ...form, repeat: 'seconds', interval };
    if (interval % 86400 === 0) return { ...form, repeat: 'daily' };
    if (interval % 3600 === 0) return { ...form, repeat: 'hours', interval: interval / 3600 };
    return { ...form, repeat: 'minutes', interval: Math.max(1, Math.round(interval / 60)) };
  }
  const cron = job.trigger.cronString?.trim() ?? '';
  const weekly = /^0 (\d+) (\d+) \? \* ([\d,-]+)(?: \*)?$/.exec(cron);
  if (weekly) {
    const days = weekly[3]!.split(',').flatMap((part) => {
      const [a, b] = part.split('-').map(Number) as [number, number | undefined];
      return b === undefined ? [a] : Array.from({ length: b - a + 1 }, (_, i) => a + i);
    });
    return { ...form, repeat: 'weekly', weekdays: days, startTime: `${pad(Number(weekly[2]))}:${pad(Number(weekly[1]))}` };
  }
  const nth = /^0 (\d+) (\d+) \? \* ([1-7])(?:#([1-4])|(L))(?: \*)?$/.exec(cron);
  if (nth) {
    return {
      ...form,
      repeat: 'monthly',
      monthlyBy: 'weekday',
      monthWeekday: Number(nth[3]),
      monthWeek: nth[5] ? LAST_WEEK : Number(nth[4]),
      startTime: `${pad(Number(nth[2]))}:${pad(Number(nth[1]))}`,
    };
  }
  const yearly = /^0 (\d+) (\d+) (\d+) (\d+) \?(?: \*)?$/.exec(cron);
  if (yearly) {
    return { ...form, repeat: 'yearly', dayOfMonth: Number(yearly[3]), month: Number(yearly[4]), startTime: `${pad(Number(yearly[2]))}:${pad(Number(yearly[1]))}` };
  }
  const monthly = /^0 (\d+) (\d+) (\d+) \* \?(?: \*)?$/.exec(cron);
  if (monthly) {
    return { ...form, repeat: 'monthly', monthlyBy: 'day', dayOfMonth: Number(monthly[3]), startTime: `${pad(Number(monthly[2]))}:${pad(Number(monthly[1]))}` };
  }
  return { ...form, repeat: 'cron', cron: cron || form.cron };
}

function emailFromParams(params: Record<string, string>, name: string): ScheduleEmail {
  const get = (k: keyof typeof EMAIL_KEYS) => params[EMAIL_KEYS[k]] ?? '';
  return {
    enabled: !!get('to').trim(),
    to: get('to'),
    cc: get('cc'),
    bcc: get('bcc'),
    subject: get('subject') || name,
    message: get('message'),
    attachmentName: get('attachmentName') || name,
  };
}
