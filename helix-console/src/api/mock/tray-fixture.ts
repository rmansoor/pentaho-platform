import { ApiError } from '../http';
import {
  environmentSchema,
  workerDetailSchema,
  workerSchema,
  type TrayConfig,
  type TrayEnvironment,
  type TraySource,
  type TrayWorker,
  type TrayWorkerDetail,
} from '../tray';
import environmentJson from './tray/environment.json';
import workersJson from './tray/workers.json';
import detailsJson from './tray/worker-details.json';

/*
 * Sample Tray data for `npm run dev:mock` and the tests. The JSON files are the canonical fixtures of the Tray
 * contract, copied unchanged from rmansoor/kettle-tray api/fixtures (commit 86ba75b): 7 workers, one in each state
 * plus a legacy 9.4 worker. Refresh them from there rather than editing them here.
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
  /** The moment the fixtures' "now" maps to; defaults to the current time. */
  now?: number;
  delayMs?: number;
}

const URL = 'https://tray.internal:8443';

export function createFixtureTraySource({ mode = 'normal', now = Date.now(), delayMs = 0 }: TrayFixtureOptions = {}): TraySource {
  const shift = now - FIXTURE_NOW;
  const workers: TrayWorker[] = workerSchema.array().parse(rebase(workersJson.workers, shift));
  const details: Record<string, TrayWorkerDetail> = Object.fromEntries(
    Object.entries(rebase(detailsJson as Record<string, unknown>, shift)).map(([id, d]) => [id, workerDetailSchema.parse(d)]),
  );
  const environment: TrayEnvironment = environmentSchema.parse(rebase(environmentJson, shift));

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

  const emptyEnvironment: TrayEnvironment = {
    ...environment,
    workers: { PENDING: 0, ONLINE: 0, DRAINING: 0, STALE: 0, OFFLINE: 0, DEREGISTERED: 0 },
    slots: { inUse: 0, total: 0 },
    runs24h: { total: 0, failed: 0 },
    oldestHeartbeatAgeSeconds: null,
  };

  return {
    getConfig: async () => {
      await wait();
      return config;
    },
    getEnvironment: async () => (failing ? fail() : (await wait(), mode === 'empty' ? emptyEnvironment : environment)),
    listWorkers: async () => (failing ? fail() : (await wait(), mode === 'empty' ? [] : workers)),
    getWorker: async (id) => {
      if (failing) return fail();
      await wait();
      const detail = details[id];
      if (!detail) throw new ApiError(404, `/tray/workers/${id}`, `No worker ${id}; register again.`, 'unknown_worker');
      return detail;
    },
  };
}
