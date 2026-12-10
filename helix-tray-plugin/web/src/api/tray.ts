import { createContext, createElement, useContext, type ReactNode } from 'react';
import { useQuery } from '@tanstack/react-query';
import { z } from 'zod';
import { ApiError, getApiJson, TRAY_API } from './http';

/*
 * Tray: the Carte worker registry. This plugin's TrayResource proxies /pentaho/plugin/helix-tray/api/* to Tray's
 * /api/v1 with an admin token (CWDI-173, CWDI-185); only users with Administer Security reach it. Shapes follow the Tray contract,
 * https://github.com/rmansoor/kettle-tray/blob/main/api/openapi.yaml.
 *
 * Proxy errors carry a code: tray_disabled (503, not configured), tray_unreachable / tray_error (502),
 * tray_auth_failed (502, Tray refused the server's admin token).
 */

export const WORKER_STATES = ['PENDING', 'ONLINE', 'DRAINING', 'STALE', 'OFFLINE', 'DEREGISTERED'] as const;
export type WorkerState = (typeof WORKER_STATES)[number];

const workerState = z.enum(WORKER_STATES);
const instant = z.string();

export const trayConfigSchema = z.object({
  enabled: z.boolean(),
  url: z.string().optional(),
  usable: z.boolean().optional(),
  problem: z.string().optional(),
});
export type TrayConfig = z.infer<typeof trayConfigSchema>;

export const metricsSchema = z.object({
  heapUsedBytes: z.number(),
  heapMaxBytes: z.number(),
  cpuProcessMillis: z.number().optional(),
  loadAverage: z.number().optional(),
  threadCount: z.number(),
  uptimeMs: z.number(),
  slotsInUse: z.number(),
});
export type WorkerMetrics = z.infer<typeof metricsSchema>;

export const snapshotSchema = z.object({ at: instant, metrics: metricsSchema, runningCount: z.number() });

export const workerSchema = z.object({
  workerId: z.string(),
  name: z.string(),
  advertisedUrl: z.string(),
  state: workerState,
  legacy: z.boolean(),
  pdiVersion: z.string().optional(),
  javaVersion: z.string().optional(),
  os: z.string().optional(),
  cpuCores: z.number().optional(),
  maxHeapBytes: z.number().optional(),
  slots: z.number(),
  labels: z.record(z.string(), z.string()),
  startedAt: instant.optional(),
  registeredAt: instant,
  lastHeartbeatAt: instant.nullish(),
  leaseExpiresAt: instant.nullish(),
  heartbeatSeconds: z.number().optional(),
  snapshot: snapshotSchema.nullish(),
});
export type TrayWorker = z.infer<typeof workerSchema>;

export const workerEventSchema = z.object({
  at: instant,
  fromState: workerState.nullish(),
  toState: workerState,
  reason: z.string().optional(),
  actor: z.string().optional(),
});
export type WorkerEvent = z.infer<typeof workerEventSchema>;

export const workerDetailSchema = workerSchema.extend({ events: z.array(workerEventSchema) });
export type TrayWorkerDetail = z.infer<typeof workerDetailSchema>;

export const environmentSchema = z.object({
  at: instant,
  workers: z.record(workerState, z.number()),
  slots: z.object({ inUse: z.number(), total: z.number() }),
  queueDepth: z.number(),
  runs24h: z.object({ total: z.number(), failed: z.number() }),
  oldestHeartbeatAgeSeconds: z.number().nullable(),
  approvalRequired: z.boolean(),
});
export type TrayEnvironment = z.infer<typeof environmentSchema>;

const workerList = z.object({ workers: z.array(workerSchema) });

export interface TraySource {
  getConfig(signal?: AbortSignal): Promise<TrayConfig>;
  getEnvironment(signal?: AbortSignal): Promise<TrayEnvironment>;
  listWorkers(signal?: AbortSignal): Promise<TrayWorker[]>;
  getWorker(id: string, signal?: AbortSignal): Promise<TrayWorkerDetail>;
}

export const httpTraySource: TraySource = {
  getConfig: (signal) => getApiJson(`${TRAY_API}/config`, trayConfigSchema, signal),
  getEnvironment: (signal) => getApiJson(`${TRAY_API}/environment`, environmentSchema, signal),
  listWorkers: async (signal) => (await getApiJson(`${TRAY_API}/workers`, workerList, signal)).workers,
  getWorker: (id, signal) => getApiJson(`${TRAY_API}/workers/${encodeURIComponent(id)}`, workerDetailSchema, signal),
};

const Context = createContext<TraySource>(httpTraySource);

export function TraySourceProvider({ source, children }: { source: TraySource; children: ReactNode }) {
  return createElement(Context.Provider, { value: source }, children);
}

export const useTraySource = () => useContext(Context);

export const trayKeys = {
  all: ['tray'] as const,
  config: ['tray', 'config'] as const,
  environment: ['tray', 'environment'] as const,
  workers: ['tray', 'workers'] as const,
  worker: (id: string) => ['tray', 'worker', id] as const,
};

/** Every 10 s while the page is shown; React Query pauses polling while the browser tab is hidden. */
const POLL_MS = 10_000;

export function useTrayConfig() {
  const s = useTraySource();
  return useQuery({ queryKey: trayKeys.config, queryFn: ({ signal }) => s.getConfig(signal) });
}

export function useTrayEnvironment(enabled: boolean) {
  const s = useTraySource();
  return useQuery({ queryKey: trayKeys.environment, queryFn: ({ signal }) => s.getEnvironment(signal), enabled, refetchInterval: POLL_MS });
}

export function useTrayWorkers(enabled: boolean) {
  const s = useTraySource();
  return useQuery({ queryKey: trayKeys.workers, queryFn: ({ signal }) => s.listWorkers(signal), enabled, refetchInterval: POLL_MS });
}

export function useTrayWorker(id: string | null) {
  const s = useTraySource();
  return useQuery({ queryKey: trayKeys.worker(id ?? ''), queryFn: ({ signal }) => s.getWorker(id!, signal), enabled: !!id, refetchInterval: POLL_MS });
}

/** The proxy's error code for a failed Tray call, or undefined. */
export function trayErrorCode(error: unknown): string | undefined {
  return error instanceof ApiError ? error.code : undefined;
}

/** True once a worker has missed this many heartbeats; the same rule Tray uses for STALE. */
export const MISSED_BEATS_ALERT = 3;

/** Seconds since the worker's last heartbeat, or null when it never sent one. */
export function heartbeatAgeSeconds(worker: Pick<TrayWorker, 'lastHeartbeatAt'>, now: number): number | null {
  if (!worker.lastHeartbeatAt) return null;
  return Math.max(0, Math.round((now - Date.parse(worker.lastHeartbeatAt)) / 1000));
}

/** True when the last heartbeat is older than MISSED_BEATS_ALERT intervals. */
export function heartbeatLate(worker: Pick<TrayWorker, 'lastHeartbeatAt' | 'heartbeatSeconds' | 'state'>, now: number): boolean {
  const age = heartbeatAgeSeconds(worker, now);
  if (age === null || worker.state === 'OFFLINE' || worker.state === 'DEREGISTERED') return false;
  return age > MISSED_BEATS_ALERT * (worker.heartbeatSeconds ?? 15);
}
