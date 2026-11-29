import { CONTEXT_ROOT } from './http';

/*
 * PDI status: the Carte servlet the platform maps at /kettle/*. GET /kettle/status?xml=Y returns
 * a <serverstatus> (SlaveServerStatus) with the JVM's figures and the transformations and jobs
 * registered with this server: run from Spoon on the server, or by plugins that use Carte.
 * The GWT console only ever linked to the HTML page (and hid the menu item); Helix reads the XML.
 */

export type PdiRunKind = 'transformation' | 'job';

/** Trans/Job status strings, grouped for display. */
export type PdiRunState = 'running' | 'waiting' | 'finished' | 'failed' | 'stopped' | 'other';

export interface PdiRun {
  kind: PdiRunKind;
  name: string;
  /** Carte object id; with the name it addresses the run's own status page. */
  id: string;
  /** Status as Kettle words it ("Running", "Finished (with errors)", ...). */
  status: string;
  state: PdiRunState;
  error?: string;
  /** Server local time, "yyyy/MM/dd HH:mm:ss.SSS", as Kettle writes it. */
  logDate?: string;
  paused?: boolean;
}

export interface PdiStatus {
  /** "Online" when the servlet answers. */
  status: string;
  memoryFree?: number;
  memoryTotal?: number;
  cpuCores?: number;
  /** Milliseconds since the server JVM started. */
  uptimeMs?: number;
  threadCount?: number;
  loadAverage?: number;
  os?: string;
  runs: PdiRun[];
}

export const PDI_STATUS_PATH = `${CONTEXT_ROOT}/kettle/status?xml=Y`;

export function stateOf(status: string): PdiRunState {
  const s = status.toLowerCase();
  if (s.includes('error')) return 'failed';
  if (s.startsWith('running') || s.startsWith('paused') || s.startsWith('halting') || s.startsWith('initializing') || s.startsWith('preparing')) return 'running';
  if (s.startsWith('waiting')) return 'waiting';
  if (s.startsWith('finished')) return 'finished';
  if (s.startsWith('stopped')) return 'stopped';
  return 'other';
}

const text = (parent: Element, tag: string): string | undefined => {
  const node = [...parent.children].find((c) => c.tagName === tag);
  const value = node?.textContent?.trim();
  return value ? value : undefined;
};
const num = (parent: Element, tag: string): number | undefined => {
  const value = text(parent, tag);
  if (value === undefined) return undefined;
  const n = Number(value);
  return Number.isFinite(n) ? n : undefined;
};

/** Parses GET /kettle/status?xml=Y. Throws when the body is not a <serverstatus>. */
export function parsePdiStatus(xml: string): PdiStatus {
  const doc = new DOMParser().parseFromString(xml, 'text/xml');
  const root = doc.documentElement;
  if (doc.getElementsByTagName('parsererror').length || root?.tagName !== 'serverstatus') {
    throw new Error('The PDI status service did not answer with a server status.');
  }
  const runs = (listTag: string, itemTag: string, nameTag: string, kind: PdiRunKind): PdiRun[] => {
    const list = [...root.children].find((c) => c.tagName === listTag);
    return [...(list?.children ?? [])]
      .filter((e) => e.tagName === itemTag)
      .map((e) => {
        const status = text(e, 'status_desc') ?? '';
        const run: PdiRun = { kind, name: text(e, nameTag) ?? '', id: text(e, 'id') ?? '', status, state: stateOf(status) };
        const error = text(e, 'error_desc');
        const logDate = text(e, 'log_date');
        if (error) run.error = error;
        if (logDate) run.logDate = logDate;
        if (kind === 'transformation') run.paused = text(e, 'paused') === 'Y';
        return run;
      });
  };
  const os = [text(root, 'os_name'), text(root, 'os_version'), text(root, 'os_arch')].filter(Boolean).join(' ');
  const status: PdiStatus = {
    status: text(root, 'statusdesc') ?? '',
    runs: [...runs('transstatuslist', 'transstatus', 'transname', 'transformation'), ...runs('jobstatuslist', 'jobstatus', 'jobname', 'job')],
  };
  const figures: Array<[keyof PdiStatus, string]> = [
    ['memoryFree', 'memory_free'],
    ['memoryTotal', 'memory_total'],
    ['cpuCores', 'cpu_cores'],
    ['uptimeMs', 'uptime'],
    ['threadCount', 'thread_count'],
    ['loadAverage', 'load_avg'],
  ];
  for (const [key, tag] of figures) {
    const value = num(root, tag);
    if (value !== undefined) (status as unknown as Record<string, number>)[key] = value;
  }
  if (os) status.os = os;
  return status;
}

/** Carte's own page for one run (steps, log), shown in the console's content frame. */
export function pdiRunUrl(run: Pick<PdiRun, 'kind' | 'name' | 'id'>): string {
  const servlet = run.kind === 'transformation' ? 'transStatus' : 'jobStatus';
  return `${CONTEXT_ROOT}/kettle/${servlet}/?name=${encodeURIComponent(run.name)}&id=${encodeURIComponent(run.id)}`;
}

/** "3 d 4 h", "4 h 12 min", "12 min". */
export function formatUptime(ms: number): string {
  const minutes = Math.floor(ms / 60_000);
  const days = Math.floor(minutes / 1440);
  const hours = Math.floor((minutes % 1440) / 60);
  if (days) return `${days} d ${hours} h`;
  if (hours) return `${hours} h ${minutes % 60} min`;
  return `${minutes} min`;
}
