import { currentLocale, t } from '../i18n';
import type { WorkerState } from '../api/tray';

/** Badge colours per state, in the same tone family as the PDI status tab. */
export const STATE_TONE: Record<WorkerState, string> = {
  ONLINE: 'bg-success-bg text-success-fg',
  DRAINING: 'bg-accent-soft text-accent',
  PENDING: 'bg-warning-bg text-warning-fg',
  STALE: 'bg-warning-bg text-warning-fg',
  OFFLINE: 'bg-danger-bg text-danger-fg',
  DEREGISTERED: 'bg-divider text-fg-soft',
};

/** Sort order for the state column: what needs attention first. */
export const STATE_ORDER: Record<WorkerState, number> = { STALE: 0, OFFLINE: 1, PENDING: 2, DRAINING: 3, ONLINE: 4, DEREGISTERED: 5 };

export const stateLabel = (state: WorkerState) => t(`tray.state.${state}`);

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

/**
 * Carte's own status page for a worker (what is running, what ran, and each run's log), from its advertised URL:
 * `<advertisedUrl>/kettle/status/`. Only http(s) addresses get a link, and any user:password in the address is
 * dropped so it never lands in a link. Null when the address can't be used.
 */
export function carteStatusUrl(advertisedUrl: string | null | undefined): string | null {
  let url: URL;
  try {
    url = new URL(advertisedUrl ?? '');
  } catch {
    return null;
  }
  if (url.protocol !== 'http:' && url.protocol !== 'https:') return null;
  url.username = '';
  url.password = '';
  url.search = '';
  url.hash = '';
  url.pathname = `${url.pathname.replace(/\/+$/, '')}/kettle/status/`;
  return url.toString();
}

/**
 * Carte's status page for one run, which shows its log: `<advertisedUrl>/kettle/transStatus/?name=..&id=..` (or
 * jobStatus). Same address rules as {@link carteStatusUrl}.
 */
export function carteRunUrl(advertisedUrl: string | null | undefined, kind: 'job' | 'trans', name: string, carteId: string): string | null {
  const base = carteStatusUrl(advertisedUrl);
  if (!base) return null;
  const url = new URL(base.replace(/\/kettle\/status\/$/, `/kettle/${kind === 'trans' ? 'transStatus' : 'jobStatus'}/`));
  url.searchParams.set('name', name);
  url.searchParams.set('id', carteId);
  return url.toString();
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
