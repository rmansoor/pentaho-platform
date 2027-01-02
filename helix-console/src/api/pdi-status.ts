/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { z } from 'zod';
import { ApiError, CONTEXT_ROOT } from './http';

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
  /** Carte object id; with the name it addresses the run. */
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

/** What an administrator can do to a run on this server (CWBA-169). Pause and resume are for transformations. */
export type PdiRunAction = 'stop' | 'pause' | 'resume' | 'remove';

/** POST only, under the platform's CSRF protection; never Carte's own GET servlets. */
export const pdiRunActionPath = (run: Pick<PdiRun, 'kind' | 'id'>, action: PdiRunAction) =>
  `${CONTEXT_ROOT}/api/helix/pipelines/runs/${run.kind === 'job' ? 'job' : 'trans'}/${encodeURIComponent(run.id)}/${action}`;

/** Why the server didn't change a run: the list was out of date (409), or the run is gone (404). */
export type PdiRefusal = 'run_ended' | 'run_active' | 'already_paused' | 'not_paused' | 'run_gone' | 'other';

export class PdiRunRefused extends ApiError {
  constructor(status: number, url: string, readonly reason: PdiRefusal, message: string) {
    super(status, url, message);
    this.name = 'PdiRunRefused';
  }
}

const REFUSALS: readonly string[] = ['run_ended', 'run_active', 'already_paused', 'not_paused', 'run_gone'];
export const refusalOf = (code: unknown): PdiRefusal => (typeof code === 'string' && REFUSALS.includes(code) ? (code as PdiRefusal) : 'other');

/**
 * Each run's state as the server's own resource tells it (CWBA-169). Kettle's status says "Finished" for a run that was
 * stopped and has ended; this says "stopped". An older server, or a failed read, leaves Kettle's words as they are.
 */
export const PDI_RUN_STATES_PATH = `${CONTEXT_ROOT}/api/helix/pipelines/runs`;
export const pdiRunStatesSchema = z.object({
  runs: z.array(z.object({ kind: z.string(), id: z.string(), state: z.string() })),
});

export function withServerStates(status: PdiStatus, states: z.infer<typeof pdiRunStatesSchema> | null): PdiStatus {
  if (!states) return status;
  const stopped = new Set(states.runs.filter((r) => r.state === 'stopped').map((r) => `${r.kind === 'job' ? 'job' : 'transformation'}:${r.id}`));
  return {
    ...status,
    runs: status.runs.map((run) =>
      stopped.has(`${run.kind}:${run.id}`) && run.state !== 'stopped' && run.state !== 'failed' ? { ...run, state: 'stopped', status: 'Stopped', paused: false } : run,
    ),
  };
}

/** Whether the run has ended: what can be removed, and what can't be stopped. */
export const pdiRunEnded = (run: Pick<PdiRun, 'state'>) => run.state !== 'running' && run.state !== 'waiting';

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

function runOf(e: Element, kind: PdiRunKind): PdiRun {
  const status = text(e, 'status_desc') ?? '';
  const run: PdiRun = { kind, name: text(e, kind === 'job' ? 'jobname' : 'transname') ?? '', id: text(e, 'id') ?? '', status, state: stateOf(status) };
  const error = text(e, 'error_desc');
  const logDate = text(e, 'log_date');
  if (error) run.error = error;
  if (logDate) run.logDate = logDate;
  if (kind === 'transformation') run.paused = text(e, 'paused') === 'Y';
  return run;
}

/** Parses GET /kettle/status?xml=Y. Throws when the body is not a <serverstatus>. */
export function parsePdiStatus(xml: string): PdiStatus {
  const doc = new DOMParser().parseFromString(xml, 'text/xml');
  const root = doc.documentElement;
  if (doc.getElementsByTagName('parsererror').length || root?.tagName !== 'serverstatus') {
    throw new Error('The PDI status service did not answer with a server status.');
  }
  const runs = (listTag: string, itemTag: string, kind: PdiRunKind): PdiRun[] => {
    const list = [...root.children].find((c) => c.tagName === listTag);
    return [...(list?.children ?? [])]
      .filter((e) => e.tagName === itemTag)
      .map((e) => runOf(e, kind));
  };
  const os = [text(root, 'os_name'), text(root, 'os_version'), text(root, 'os_arch')].filter(Boolean).join(' ');
  const status: PdiStatus = {
    status: text(root, 'statusdesc') ?? '',
    runs: [...runs('transstatuslist', 'transstatus', 'transformation'), ...runs('jobstatuslist', 'jobstatus', 'job')],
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

/** One copy of a step, as Kettle counts it. */
export interface PdiStep {
  name: string;
  copy: number;
  /** As Kettle words it ("Running", "Finished", ...). */
  status: string;
  read: number;
  written: number;
  input: number;
  output: number;
  updated: number;
  rejected: number;
  errors: number;
  seconds: number;
  /** Rows per second as Kettle writes it; "-" when it has none. */
  speed: string;
}

/** What an entry of a job did when it last ran. The same form as the entries of a Tray worker's run. */
export const pdiEntrySchema = z.object({
  name: z.string(),
  copy: z.number(),
  execution: z.number(),
  state: z.enum(['running', 'finished', 'failed', 'stopped']),
  started: z.string(),
  ms: z.number().optional(),
  result: z.boolean().optional(),
  errors: z.number().optional(),
});
export type PdiEntry = z.infer<typeof pdiEntrySchema>;
export const pdiJobDetailsSchema = z.object({ entries: z.array(pdiEntrySchema) });

/** Carte's XML has no entries, so the platform has a call of its own for them. */
export const pdiJobDetailsPath = (id: string) => `${CONTEXT_ROOT}/api/helix/pipelines/jobs/${encodeURIComponent(id)}/details`;

/** One run with its steps or entries, and the log since the line asked for. */
export interface PdiRunDetails extends PdiRun {
  steps: PdiStep[];
  /** A job's, in the order they ran. Left out when the server can't tell. */
  entries?: PdiEntry[];
  log: string;
  /** Ask from here next time, for the lines after these. */
  nextLine: number;
}

/** One run as XML. The log starts at line `from` of the server's log buffer, that line included. */
export function pdiRunPath(run: Pick<PdiRun, 'kind' | 'name' | 'id'>, from = 0): string {
  const servlet = run.kind === 'transformation' ? 'transStatus' : 'jobStatus';
  return `${CONTEXT_ROOT}/kettle/${servlet}/?name=${encodeURIComponent(run.name)}&id=${encodeURIComponent(run.id)}&xml=Y&from=${from}`;
}

/** Carte sends the log gzipped and in Base64, with the CDATA marks as part of the text. */
async function unpack(packed: string): Promise<string> {
  const base64 = packed.replace(/^<!\[CDATA\[/, '').replace(/\]\]>$/, '').replace(/\s+/g, '');
  if (!base64) return '';
  const bytes = Uint8Array.from(atob(base64), (c) => c.charCodeAt(0));
  return new Response(new Response(bytes).body!.pipeThrough(new DecompressionStream('gzip'))).text();
}

/** Parses GET /kettle/transStatus or jobStatus with xml=Y. Carte answers a run it has dropped with a <webresult>. */
export async function parsePdiRun(xml: string, kind: PdiRunKind): Promise<PdiRunDetails> {
  const root = new DOMParser().parseFromString(xml, 'text/xml').documentElement;
  if (root?.tagName === 'webresult') throw new ApiError(404, 'kettle', text(root, 'message') ?? 'No such run.');
  if (root?.tagName !== (kind === 'job' ? 'jobstatus' : 'transstatus')) throw new Error('The PDI status service did not answer with a run.');
  const list = [...root.children].find((c) => c.tagName === 'stepstatuslist');
  return {
    ...runOf(root, kind),
    steps: [...(list?.children ?? [])].map((e) => ({
      name: text(e, 'stepname') ?? '',
      copy: num(e, 'copy') ?? 0,
      status: text(e, 'statusDescription') ?? '',
      read: num(e, 'linesRead') ?? 0,
      written: num(e, 'linesWritten') ?? 0,
      input: num(e, 'linesInput') ?? 0,
      output: num(e, 'linesOutput') ?? 0,
      updated: num(e, 'linesUpdated') ?? 0,
      rejected: num(e, 'linesRejected') ?? 0,
      errors: num(e, 'errors') ?? 0,
      seconds: num(e, 'seconds') ?? 0,
      speed: text(e, 'speed') ?? '-',
    })),
    log: await unpack(text(root, 'logging_string') ?? ''),
    nextLine: (num(root, 'last_log_line_nr') ?? 0) + 1,
  };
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
