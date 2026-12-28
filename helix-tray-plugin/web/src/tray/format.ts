/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { currentLocale, t, type MessageKey } from '../i18n';
import { JOB_STATES, RUN_STATES, WORKER_STATES, type JobState, type RunState, type WorkerState } from '../api/tray';

/** Badge colours per state, in the same tone family as the PDI status tab. */
export const STATE_TONE: Record<string, string | undefined> = {
  ONLINE: 'bg-success-bg text-success-fg',
  DRAINING: 'bg-accent-soft text-accent',
  PENDING: 'bg-warning-bg text-warning-fg',
  STALE: 'bg-warning-bg text-warning-fg',
  OFFLINE: 'bg-danger-bg text-danger-fg',
  DEREGISTERED: 'bg-divider text-fg-soft',
};

/** Sort order for the state column: what needs attention first. */
export const STATE_ORDER: Record<string, number | undefined> = { STALE: 0, OFFLINE: 1, PENDING: 2, DRAINING: 3, ONLINE: 4, DEREGISTERED: 5 };

const known = <T extends string>(states: readonly T[], state: string): T | undefined => states.find((s) => s === state);

/** A state in the page's language, or as Tray says it when this page doesn't know it. */
export function stateLabel(state: WorkerState): string {
  const s = known(WORKER_STATES, state);
  return s ? t(`tray.state.${s}`) : state;
}
export function runStateLabel(state: RunState): string {
  const s = known(RUN_STATES, state);
  return s ? t(`tray.runs.state.${s}`) : state;
}
export function jobStateLabel(state: JobState): string {
  const s = known(JOB_STATES, state);
  return s ? t(`tray.queue.state.${s}`) : state;
}

const GIVEN_UP: Record<string, MessageKey | undefined> = {
  worker_restarted: 'tray.givenUp.restarted',
  worker_gone: 'tray.givenUp.gone',
  not_reported: 'tray.givenUp.notReported',
};

/** Why a run or job ended, in the page's words where it knows the code, else in Tray's. */
export function errorText({ error, errorCode }: { error?: string | null; errorCode?: string | null }): string | null {
  const key = errorCode && Object.hasOwn(GIVEN_UP, errorCode) ? GIVEN_UP[errorCode] : undefined;
  return key ? t(key) : error || null;
}

/** "12 seconds ago", "3 minutes ago", in the console's language. */
export function ago(seconds: number): string {
  const rtf = new Intl.RelativeTimeFormat(currentLocale(), { numeric: 'auto' });
  if (seconds < 60) return rtf.format(-seconds, 'second');
  if (seconds < 3600) return rtf.format(-Math.floor(seconds / 60), 'minute');
  if (seconds < 86_400) return rtf.format(-Math.floor(seconds / 3600), 'hour');
  return rtf.format(-Math.floor(seconds / 86_400), 'day');
}

/** A share 0..1 as a whole percentage, clamped. */
export const percent = (part: number, whole: number) => (whole > 0 ? Math.min(100, Math.max(0, Math.round((part / whole) * 100))) : 0);

export const labelPairs = (labels: Record<string, string>) => Object.entries(labels).map(([k, v]) => `${k}=${v}`);

/** How long a step or entry took, to the second: "< 1 s", "28 s", "2 min 40 s", "3 h 5 min". */
export function span(ms: number): string {
  if (ms < 1000) return t('tray.units.underASecond');
  const s = Math.round(ms / 1000);
  return s >= 60 && s < 3600 && s % 60 ? t('tray.units.minutesSeconds', { m: Math.floor(s / 60), s: s % 60 }) : duration(s);
}

/** A length of time, short: "45 s", "12 min", "3 h 5 min", "2 d 4 h". */
export function duration(seconds: number): string {
  const s = Math.max(0, Math.round(seconds));
  if (s < 60) return t('tray.units.seconds', { n: s });
  if (s < 3600) return t('tray.units.minutes', { n: Math.floor(s / 60) });
  if (s < 86_400) {
    const m = Math.floor((s % 3600) / 60);
    return m ? t('tray.units.hoursMinutes', { h: Math.floor(s / 3600), m }) : t('tray.units.hours', { n: Math.floor(s / 3600) });
  }
  const h = Math.floor((s % 86_400) / 3600);
  return h ? t('tray.units.daysHours', { d: Math.floor(s / 86_400), h }) : t('tray.units.days', { n: Math.floor(s / 86_400) });
}
