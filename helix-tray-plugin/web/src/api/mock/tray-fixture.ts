/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { ApiError } from '../http';
import {
  isActiveRun,
  environmentSchema,
  jobSchema,
  type TrayJob,
  workerDetailSchema,
  workerSchema,
  type TrayConfig,
  type TraySettings,
  type TrayEnvironment,
  type TraySource,
  type MetricPoint,
  type MetricStep,
  metricSeriesSchema,
  runDetailsSchema,
  runLogSchema,
  runSchema,
  type TrayRun,
  STEP_MS,
  type TrayWorker,
  type TrayWorkerDetail,
  type PluginPackage,
  type WantedSet,
  type PluginStatus,
} from '../tray';
import environmentJson from './tray/environment.json';
import workersJson from './tray/workers.json';
import detailsJson from './tray/worker-details.json';
import jobsJson from './tray/jobs.json';
import metricsJson from './tray/metrics.json';
import runsJson from './tray/runs.json';
import runLogJson from './tray/run-log.json';
import jobDetailsJson from './tray/run-details-job.json';
import transDetailsJson from './tray/run-details-trans.json';

/*
 * Sample Tray data for `npm run dev:mock` and the tests. The JSON files are the canonical fixtures of the Tray
 * contract, copied unchanged from rmansoor/kettle-tray api/fixtures (workers and run-log.json: commit f82afed; jobs.json: 362eca5;
 * run-details-*.json and the workers' capabilities: CWDI-247; metrics.json, 24 h of 1-minute points for carte-worker-7f9c, and runs.json, 200 runs: CWDI-169):
 * 7 workers, one in each state plus a legacy 9.4 worker, and 11 jobs (7 queued, one dispatched, one running, two
 * ended). Refresh them from there rather than editing them here.
 */

/** The fixtures' "now"; timestamps are shifted so this moment becomes the real current time. */
const FIXTURE_NOW = Date.parse('2026-12-08T10:05:00Z');
const ISO = /^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}(\.\d+)?Z$/;

function rebase<T>(value: T, shiftMs: number): T {
  if (typeof value === 'string' && ISO.test(value)) {
    return new Date(Date.parse(value) + shiftMs).toISOString().replace('.000Z', 'Z') as T;
  }
  if (Array.isArray(value)) return value.map((v) => rebase(v, shiftMs)) as T;
  if (value && typeof value === 'object') {
    return Object.fromEntries(Object.entries(value).map(([k, v]) => [k, rebase(v, shiftMs)])) as T;
  }
  return value;
}

export type TrayFixtureMode = 'normal' | 'empty' | 'disabled' | 'incomplete' | 'unreachable' | 'auth-failed';

export interface TrayFixtureOptions {
  mode?: TrayFixtureMode;
  /** Whether Tray keeps the logs of ended runs (CWDI-250); it does unless told otherwise. */
  keptLogs?: 'on' | 'off';
  /** The moment the fixtures' "now" maps to; defaults to the current time. */
  now?: number;
  delayMs?: number;
}

const URL = 'https://tray.internal:8443';

export function createFixtureTraySource({ mode = 'normal', keptLogs = 'on', now = Date.now(), delayMs = 0 }: TrayFixtureOptions = {}): TraySource {
  const shift = now - FIXTURE_NOW;
  const workers: TrayWorker[] = workerSchema.array().parse(rebase(workersJson.workers, shift));
  const details: Record<string, TrayWorkerDetail> = Object.fromEntries(
    Object.entries(rebase(detailsJson as Record<string, unknown>, shift)).map(([id, d]) => [id, workerDetailSchema.parse(d)]),
  );
  const environment: TrayEnvironment = environmentSchema.parse(rebase(environmentJson, shift));
  const minutes = metricSeriesSchema.parse(rebase(metricsJson, shift)).points;
  let runs: TrayRun[] = runSchema.array().parse(rebase(runsJson.runs, shift));
  let workerList = workers;
  let jobs: TrayJob[] = jobSchema.array().parse(rebase(jobsJson.jobs, shift));

  const wait = () => (delayMs ? new Promise((r) => setTimeout(r, delayMs)) : Promise.resolve());
  const fail = async (): Promise<never> => {
    await wait();
    if (mode === 'disabled') throw new ApiError(503, '/tray', "Tray isn't configured on this server.", 'tray_disabled');
    if (mode === 'incomplete') throw new ApiError(503, '/tray', 'Tray settings are incomplete: tray.adminToken is not set', 'tray_disabled');
    if (mode === 'unreachable') throw new ApiError(502, '/tray', `Tray at ${URL} can't be reached.`, 'tray_unreachable');
    throw new ApiError(502, '/tray', "Tray refused this server's admin token. Check tray.adminToken.", 'tray_auth_failed');
  };
  const failing = mode === 'disabled' || mode === 'incomplete' || mode === 'unreachable' || mode === 'auth-failed';

  const config: TrayConfig =
    mode === 'disabled'
      ? { enabled: false }
      : mode === 'incomplete'
        ? { enabled: true, url: URL, usable: false, problem: 'tray.adminToken is not set' }
        : { enabled: true, url: URL, usable: true };

  let settings: TraySettings =
    mode === 'disabled' ? { enabled: false, url: '', tokenSet: false, timeoutMs: 5000, appliesWithoutRestart: true }
      : { enabled: true, url: URL, tokenSet: mode !== 'incomplete', timeoutMs: 5000, appliesWithoutRestart: true };

  const emptyEnvironment: TrayEnvironment = {
    ...environment,
    workers: { PENDING: 0, ONLINE: 0, DRAINING: 0, STALE: 0, OFFLINE: 0, DEREGISTERED: 0 },
    slots: { inUse: 0, total: 0 },
    runs24h: { total: 0, failed: 0 },
    oldestHeartbeatAgeSeconds: null,
  };

  /** Drain / resume as Tray does it: a STALE worker stays STALE until it beats again. */
  const setState = async (id: string, to: 'ONLINE' | 'DRAINING', from: string[]): Promise<TrayWorker> => {
    if (failing) return fail();
    await wait();
    const w = workerList.find((x) => x.workerId === id);
    if (!w) throw new ApiError(404, `/tray/workers/${id}`, `No worker ${id}; register again.`, 'unknown_worker');
    if (!from.includes(w.state)) {
      throw new ApiError(409, `/tray/workers/${id}`, `Only ONLINE, DRAINING or STALE workers can be drained or resumed; ${id} is ${w.state}.`, 'invalid_state');
    }
    const changed = { ...w, state: w.state === 'STALE' ? w.state : to };
    workerList = workerList.map((x) => (x.workerId === id ? changed : x));
    if (details[id]) details[id] = { ...details[id]!, state: changed.state };
    return changed;
  };

  let readers: import('../tray').PipelineReaders = { state: 'none' };
  // CWDI-327: an upgraded server that hasn't chosen yet
  let runsInServer: import('../tray').RunsInServer = {
    allowed: false,
    decided: false,
    source: 'NOT_SET',
    changedBy: null,
    changedAt: null,
    notice: 'Since this upgrade, pipelines run only on workers, not inside this server. Check that a worker is connected, or allow runs inside the server again. The upgrade notes say what changes.',
  };
  const source: TraySource = {
    getRunsInServer: async () => (await wait(), runsInServer),
    setRunsInServer: async (allowed) => {
      await wait();
      runsInServer = { allowed, decided: true, source: 'ADMINISTRATOR', changedBy: 'admin', changedAt: new Date(now).toISOString() };
      return runsInServer;
    },
    getPipelineReaders: async () => (await wait(), readers),
    // CWDI-366: Tray has no plugin fixtures yet; a small sample in the shape of its OpenAPI
    getPluginPackages: async (): Promise<PluginPackage[]> => {
      await wait();
      return [
      { sha256: 'a1'.repeat(32), id: 'cdc-plugin', version: '1.3.0', kind: 'pdi', fileName: 'cdc-plugin-1.3.0.hpk', size: 2_480_133, uploadedAt: new Date(now - 3 * 3600_000).toISOString(), uploadedBy: 'admin' },
      { sha256: 'b2'.repeat(32), id: 'cdc-plugin', version: '1.2.0', kind: 'pdi', fileName: 'cdc-plugin-1.2.0.hpk', size: 2_301_870, uploadedAt: new Date(now - 9 * 86400_000).toISOString(), uploadedBy: 'admin' },
      { sha256: 'c3'.repeat(32), id: 'helix-connectors', version: '2.0.1', kind: 'both', fileName: 'helix-connectors-2.0.1.hpk', size: 14_022_511, uploadedAt: new Date(now - 2 * 86400_000).toISOString(), uploadedBy: 'admin' },
    ];
    },
    getWantedPlugins: async (): Promise<WantedSet[]> => {
      await wait();
      return [
      { selector: '*', plugins: { 'helix-connectors': '2.0.1' }, removeOthers: false, updatedAt: new Date(now - 2 * 86400_000).toISOString(), updatedBy: 'admin' },
      { selector: 'region=eu-west', plugins: { 'cdc-plugin': '1.3.0' }, removeOthers: false, updatedAt: new Date(now - 3 * 3600_000).toISOString(), updatedBy: 'admin' },
    ];
    },
    getPluginStatus: async (): Promise<PluginStatus[]> => {
      await wait();
      return [
      { workerId: 'carte-worker-7f9c', name: 'worker-01', labels: { region: 'eu-west', tier: 'heavy' }, selectors: ['*', 'region=eu-west'], wanted: { 'cdc-plugin': '1.3.0', 'helix-connectors': '2.0.1' }, removeOthers: false, reported: { 'cdc-plugin': '1.2.0', 'helix-connectors': '2.0.1' }, changes: [{ kind: 'change', id: 'cdc-plugin', from: '1.2.0', to: '1.3.0' }], state: 'waiting_for_runs', message: null, waitingRuns: 2, since: new Date(now - 4 * 60_000).toISOString(), wantedId: 'f00d' },
      { workerId: 'carte-worker-21ab', name: 'worker-02', labels: { region: 'eu-west', tier: 'heavy' }, selectors: ['*', 'region=eu-west'], wanted: { 'cdc-plugin': '1.3.0', 'helix-connectors': '2.0.1' }, removeOthers: false, reported: { 'cdc-plugin': '1.2.0', 'helix-connectors': '2.0.1' }, changes: [{ kind: 'change', id: 'cdc-plugin', from: '1.2.0', to: '1.3.0' }], state: 'queued', message: null, waitingRuns: null, since: null, wantedId: 'f00d' },
      { workerId: 'carte-worker-5d03', name: 'worker-03', labels: { region: 'us-east', tier: 'light' }, selectors: ['*'], wanted: { 'helix-connectors': '2.0.1' }, removeOthers: false, reported: { 'helix-connectors': '2.0.1' }, changes: [], state: 'in_step', message: null, waitingRuns: null, since: null, wantedId: 'beef' },
      { workerId: 'carte-worker-90e1', name: 'worker-04', labels: { region: 'us-east', tier: 'light' }, selectors: ['*'], wanted: { 'helix-connectors': '2.0.1' }, removeOthers: false, reported: {}, changes: [{ kind: 'install', id: 'helix-connectors', from: null, to: '2.0.1' }], state: 'failed', message: 'install helix-connectors-2.0.1.hpk was refused: no trusted key signed it', waitingRuns: null, since: new Date(now - 3600_000).toISOString(), wantedId: 'beef' },
      { workerId: 'legacy-etl-box', name: 'etl-box (9.4)', labels: {}, selectors: ['*'], wanted: { 'helix-connectors': '2.0.1' }, removeOthers: false, reported: null, changes: [{ kind: 'install', id: 'helix-connectors', from: null, to: '2.0.1' }], state: 'not_supported', message: "the worker's Tray plugin can't update its plugins (it doesn't advertise plugin-sync)", waitingRuns: null, since: null, wantedId: 'beef' },
    ];
    },
    scanPipelineReaders: async () => {
      await wait();
      readers = {
        state: 'done',
        result: {
          finished: new Date(now).toISOString(),
          looked: 85,
          notYours: 3,
          cut: false,
          unreadable: ['/public/old/broken.prpt'],
          tooLarge: ['/public/old/huge.prpt'],
          entries: [
            {
              kind: 'report',
              path: '/public/Sales/Orders by region.prpt',
              owner: 'admin',
              uses: [
                { target: '/public/etl/orders.ktr', state: 'PATH', rows: true, job: false, via: null, exists: true },
                { target: '${dir}/customers.ktr', state: 'COMPUTED', rows: true, job: false, via: null, exists: null },
              ],
            },
            { kind: 'cda', path: '/public/dash/sales.cda', owner: 'suzy', uses: [{ target: '/public/etl/gone.ktr', state: 'PATH', rows: true, job: false, via: null, exists: false }] },
            { kind: 'dashboard', path: '/public/dash/sales.wcdf', owner: 'suzy', uses: [{ target: '/public/dash/sales.cda', state: 'PATH', rows: true, job: false, via: 'cda', exists: true }] },
          ],
        },
      };
    },
    getConfig: async () => {
      await wait();
      return config;
    },
    getSettings: async () => {
      await wait();
      return { ...settings };
    },
    saveSettings: async (change) => {
      await wait();
      const url = change.url.trim().replace(/\/+$/, '');
      if (change.enabled && !/^https?:\/\/[^/]+/.test(url)) throw new ApiError(400, '/tray/settings', 'The address must start with http:// or https://.', 'invalid_settings');
      const tokenSet = change.adminToken ? true : change.removeToken || url !== settings.url ? false : settings.tokenSet;
      if (change.enabled && !tokenSet) throw new ApiError(400, '/tray/settings', url !== settings.url ? 'Enter the key again for the new address.' : "Enter Tray's admin key (tray.admin-token in Tray's settings).", 'invalid_settings');
      settings = { ...settings, enabled: change.enabled, url, tokenSet };
      return { ...settings };
    },
    testSettings: async ({ url, adminToken }) => {
      await wait();
      if (!/^https?:\/\/[^/]+/.test(url)) return { ok: false, message: 'The address must start with http:// or https://.', field: 'url' };
      if (url.includes('nowhere')) return { ok: false, message: `Nothing answers at ${url}. Check the address and that Tray is running.`, field: 'url' };
      if (!adminToken && url.replace(/\/+$/, '') !== settings.url) return { ok: false, message: 'Enter the key again for the new address.', field: 'adminToken' };
      if (adminToken === 'wrong') return { ok: false, message: "Tray refused the key. Copy tray.admin-token from Tray's settings again.", field: 'adminToken' };
      return { ok: true, message: 'Connected to Tray. It knows 7 workers.' };
    },
    getEnvironment: async () => (failing ? fail() : (await wait(), mode === 'empty' ? emptyEnvironment : environment)),
    listWorkers: async () => (failing ? fail() : (await wait(), mode === 'empty' ? [] : workerList)),
    listJobs: async (states) => (failing ? fail() : (await wait(), mode === 'empty' ? [] : jobs.filter((j) => states.includes(j.state)))),
    cancelJob: async (id) => {
      if (failing) return fail();
      await wait();
      const job = jobs.find((j) => j.jobId === id);
      if (!job) throw new ApiError(404, `/tray/jobs/${id}`, `No job ${id}.`, 'not_found');
      if (!['QUEUED', 'DISPATCHED', 'RUNNING'].includes(job.state)) {
        throw new ApiError(409, `/tray/jobs/${id}/cancel`, `Job ${id} is ${job.state}; it has already ended.`, 'invalid_state');
      }
      const cancelled: TrayJob = { ...job, state: 'CANCELLED', endedAt: new Date(now).toISOString(), error: 'cancelled by admin' };
      jobs = jobs.map((j) => (j.jobId === id ? cancelled : j));
      return cancelled;
    },
    getMetrics: async (id, from, step) => {
      if (failing) return fail();
      await wait();
      if (!details[id]) throw new ApiError(404, `/tray/workers/${id}/metrics`, `No worker ${id}; register again.`, 'unknown_worker');
      const points = id === metricsJson.workerId ? fold(minutes.filter((p) => Date.parse(p.at) >= from.getTime()), step) : [];
      return { workerId: id, step, points };
    },
    listRuns: async (query, cursor) => {
      if (failing) return fail();
      await wait();
      if (mode === 'empty') return { runs: [], nextCursor: null };
      const matching = runs.filter((r) => (!query.state || r.state === query.state) && (!query.workerId || r.workerId === query.workerId) && (!query.from || Date.parse(r.startedAt ?? '') >= Date.parse(query.from)));
      const start = cursor ? Number(cursor) : 0;
      const limit = query.limit ?? 50;
      return { runs: matching.slice(start, start + limit), nextCursor: start + limit < matching.length ? String(start + limit) : null };
    },
    // The contract's log under the run's own name. One still going ends with the second part.
    getRunLog: async (workerId, carteId, fromLine) => {
      if (failing) return fail();
      await wait();
      const run = runs.find((r) => r.workerId === workerId && r.carteId === carteId);
      if (!run) {
        throw new ApiError(404, '/tray/runs/log', 'Tray knows no such run on this worker.', 'unknown_run');
      }
      const sample = runLogSchema.parse(runLogJson);
      const first = { ...sample, text: sample.text.replaceAll('load_dw', run.name) };
      const end = run.state === 'failed'
        ? `2026/12/08 10:03:55 - ${run.name} - ERROR (version 10.1.0.2-301, build 10.1.0.2-301) : ${run.error ?? 'Errors detected'}\n`
        : `2026/12/08 10:03:55 - ${run.name} - Execution finished\n`;
      if (!isActiveRun(run)) return { ...first, text: first.text + end, nextLine: first.nextLine + 1, running: false };
      return fromLine === 0 ? first : { ...first, text: end, nextLine: fromLine + 1, running: false };
    },
    getKeptLog: async (workerId, carteId) => {
      if (failing) return fail();
      await wait();
      const run = runs.find((r) => r.workerId === workerId && r.carteId === carteId);
      if (!run) throw new ApiError(404, '/tray/runs/kept', 'Tray knows no such run on this worker.', 'unknown_run');
      const nothing = { shortened: false, truncated: false, details: false, retentionDays: 14 };
      if (keptLogs === 'off') return { ...nothing, state: 'off', reason: 'no_key' };
      if (isActiveRun(run) || !run.endedAt) return { ...nothing, state: 'none' };
      const worker = workers.find((w) => w.workerId === workerId);
      if (!worker?.capabilities?.includes('run-log')) return { ...nothing, state: 'unavailable', reason: 'run_log_unsupported' };
      return { ...nothing, state: 'kept', details: true, keptAt: run.endedAt, expiresAt: new Date(Date.parse(run.endedAt) + 14 * 86_400_000).toISOString() };
    },
    getKeptLogText: (workerId, carteId, _from, signal) => source.getRunLog(workerId, carteId, 0, signal),
    getKeptDetails: (workerId, carteId, path, signal) => source.getRunDetails(workerId, carteId, path, undefined, signal),
    // The contract's job, and its transformation for every transformation and every entry that opens.
    getRunDetails: async (workerId, carteId, path, layoutId) => {
      if (failing) return fail();
      await wait();
      const run = runs.find((r) => r.workerId === workerId && r.carteId === carteId);
      if (!run) throw new ApiError(404, '/tray/runs/details', 'Tray knows no such run on this worker.', 'unknown_run');
      const job = run.kind === 'job' && path.length === 0;
      const sample = runDetailsSchema.parse(rebase(job ? jobDetailsJson : transDetailsJson, shift));
      const step = path.at(-1)?.name;
      const ended = !isActiveRun(run) || step === 'stg_orders';
      const bad = run.state === 'failed' && !step;
      if (layoutId === sample.layoutId) delete sample.layout;
      if (path.length === 0) delete sample.execution;
      if (!ended && run.state === 'paused') {
        return { ...sample, state: 'paused', steps: sample.steps?.map((s) => (s.state === 'running' ? { ...s, state: 'paused' } : s)) };
      }
      if (!ended) return sample;
      const end = run.state === 'stopped' && !step ? 'stopped' : bad ? 'failed' : 'finished';
      const last = <T extends { state: TrayRun['state'] }>(x: T): T => (x.state === 'running' ? { ...x, state: end } : x);
      return {
        ...sample,
        state: end,
        steps: sample.steps?.map((s, i) => (i === 1 ? { ...last(s), errors: bad ? 1 : 0 } : { ...s, state: s.state === 'running' ? 'finished' : s.state })),
        entries: sample.entries?.map((e) => (e.state === 'running' ? { ...last(e), ended: e.started, ms: 79_000, result: !bad, errors: bad ? 1 : 0 } : e)),
      };
    },
    // Says "stopping", as Carte does; the next look at the run shows it stopped.
    controlRun: async (workerId, carteId, action) => {
      if (failing) return fail();
      await wait();
      const run = runs.find((r) => r.workerId === workerId && r.carteId === carteId);
      if (!run) throw new ApiError(404, `/tray/runs/${action}`, 'Tray knows no such run on this worker.', 'unknown_run');
      const from = { stop: ['running', 'paused'], pause: ['running'], resume: ['paused'] }[action];
      if (!from.includes(run.state)) return { applied: false, state: run.state, jobCancelled: false };
      const state = ({ stop: 'stopped', pause: 'paused', resume: 'running' } as const)[action];
      runs = runs.map((r) => (r === run ? { ...r, state, endedAt: action === 'stop' ? new Date(now).toISOString() : r.endedAt } : r));
      return { applied: true, state: action === 'stop' ? 'stopping' : state, jobCancelled: action === 'stop' && !!run.trayJobId };
    },
    approveWorker: async (id) => setState(id, 'ONLINE', ['PENDING', 'ONLINE', 'DRAINING', 'STALE']),
    drainWorker: async (id) => setState(id, 'DRAINING', ['ONLINE', 'DRAINING', 'STALE']),
    resumeWorker: async (id) => setState(id, 'ONLINE', ['ONLINE', 'DRAINING', 'STALE']),
    // CWDI-459: a restart takes a moment, and the worker comes back as it was
    restartWorker: async (id) => {
      if (failing) return fail();
      await wait();
      const w = workerList.find((x) => x.workerId === id);
      if (!w) throw new ApiError(404, `/tray/workers/${id}`, `No worker ${id}; register again.`, 'unknown_worker');
      return { workerId: id, stopping: w.snapshot?.runningCount ?? 0 };
    },
    workerReachable: async (id) => {
      if (failing) return fail();
      await wait();
      const w = workerList.find((x) => x.workerId === id);
      return w && w.state !== 'DEREGISTERED' ? { reachable: true, restarting: false } : { reachable: false, why: 'Tray couldn’t reach the worker' };
    },
    clearWorkerRest: async (id) => {
      if (failing) return fail();
      await wait();
      const w = workerList.find((x) => x.workerId === id);
      if (!w) throw new ApiError(404, `/tray/workers/${id}`, `No worker ${id}; register again.`, 'unknown_worker');
      const changed = { ...w, resting: undefined };
      workerList = workerList.map((x) => (x.workerId === id ? changed : x));
      if (details[id]) details[id] = { ...details[id]!, resting: undefined };
      return changed;
    },
    approveServerRuns: async (id, fingerprint) => {
      if (failing) return fail();
      await wait();
      const w = workerList.find((x) => x.workerId === id);
      if (!w) throw new ApiError(404, `/tray/workers/${id}`, `No worker ${id}; register again.`, 'unknown_worker');
      const want = (w.serverRuns?.fingerprint ?? '').replace(/\s/g, '').toLowerCase();
      if (w.serverRuns?.state !== 'needs_approval' || want !== fingerprint.replace(/\s/g, '').toLowerCase()) {
        throw new ApiError(409, `/tray/workers/${id}/server-runs`, "The fingerprint doesn't match the worker's keys.", 'fingerprint_mismatch');
      }
      const changed = { ...w, serverRuns: { state: 'approved', fingerprint: w.serverRuns.fingerprint, approvedBy: 'admin', approvedAt: new Date().toISOString() } };
      workerList = workerList.map((x) => (x.workerId === id ? changed : x));
      if (details[id]) details[id] = { ...details[id]!, serverRuns: changed.serverRuns };
      return changed;
    },
    endServerRuns: async (id) => {
      if (failing) return fail();
      await wait();
      const w = workerList.find((x) => x.workerId === id);
      if (!w) throw new ApiError(404, `/tray/workers/${id}`, `No worker ${id}; register again.`, 'unknown_worker');
      if (!w.serverRuns) return w;
      const ended = {
        state: 'needs_approval',
        reason: "An administrator approves runs of the Pentaho Server on this worker after comparing the fingerprint of its keys with the worker's log.",
        fingerprint: w.serverRuns.fingerprint,
      };
      workerList = workerList.map((x) => (x.workerId === id ? { ...w, serverRuns: ended } : x));
      if (details[id]) details[id] = { ...details[id]!, serverRuns: ended };
      const stillGoing = jobs
        .filter((j) => j.workerId === id && j.source.type === 'server' && (j.state === 'DISPATCHED' || j.state === 'RUNNING'))
        .map((j) => ({ jobId: j.jobId, name: j.name, ownerName: j.submittedBy, state: j.state.toLowerCase(), since: j.startedAt ?? j.dispatchedAt }));
      return { ...w, serverRuns: { ...ended, stillGoing } };
    },
    removeWorker: async (id) => {
      if (failing) return fail();
      await wait();
      const w = workerList.find((x) => x.workerId === id);
      if (!w) throw new ApiError(404, `/tray/workers/${id}`, `No worker ${id}; register again.`, 'unknown_worker');
      if (w.state !== 'OFFLINE' && w.state !== 'DEREGISTERED' && w.state !== 'PENDING') {
        throw new ApiError(409, `/tray/workers/${id}`, `Only PENDING, OFFLINE or DEREGISTERED workers can be removed; ${id} is ${w.state}.`, 'invalid_state');
      }
      workerList = workerList.filter((x) => x.workerId !== id);
    },
    getWorker: async (id) => {
      if (failing) return fail();
      await wait();
      const detail = details[id];
      if (!detail) throw new ApiError(404, `/tray/workers/${id}`, `No worker ${id}; register again.`, 'unknown_worker');
      return detail;
    },
  };
  return source;
}

/** Folds 1-minute points into coarser steps the way Tray does: averages of averages are close enough for a mock. */
function fold(points: MetricPoint[], step: MetricStep): MetricPoint[] {
  if (step === '1m') return points;
  const groups = new Map<number, MetricPoint[]>();
  for (const p of points) {
    const at = Math.floor(Date.parse(p.at) / STEP_MS[step]) * STEP_MS[step];
    groups.set(at, [...(groups.get(at) ?? []), p]);
  }
  const avg = (ps: MetricPoint[], k: keyof MetricPoint) => {
    const v = ps.map((p) => p[k]).filter((x): x is number => typeof x === 'number');
    return v.length ? v.reduce((a, b) => a + b, 0) / v.length : undefined;
  };
  const max = (ps: MetricPoint[], k: keyof MetricPoint) => {
    const v = ps.map((p) => p[k]).filter((x): x is number => typeof x === 'number');
    return v.length ? Math.max(...v) : undefined;
  };
  return [...groups.entries()].map(([at, ps]) => ({
    at: new Date(at).toISOString(),
    cpuLoadAvg: avg(ps, 'cpuLoadAvg'),
    cpuLoadMax: max(ps, 'cpuLoadMax'),
    heapUsedAvg: avg(ps, 'heapUsedAvg'),
    heapUsedMax: max(ps, 'heapUsedMax'),
    slotsInUseAvg: avg(ps, 'slotsInUseAvg'),
    slotsInUseMax: max(ps, 'slotsInUseMax'),
    threadsAvg: avg(ps, 'threadsAvg'),
    threadsMax: max(ps, 'threadsMax'),
  }));
}

