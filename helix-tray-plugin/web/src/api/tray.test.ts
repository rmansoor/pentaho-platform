import { afterEach, describe, expect, it, vi } from 'vitest';
import { ApiError } from './http';
import { environmentSchema, heartbeatLate, httpTraySource, trayErrorCode, usesSharedLogin, workerDetailSchema, workerSchema } from './tray';
import environmentJson from './mock/tray/environment.json';
import workersJson from './mock/tray/workers.json';
import detailsJson from './mock/tray/worker-details.json';

afterEach(() => vi.restoreAllMocks());

const json = (body: unknown, status = 200) =>
  new Response(JSON.stringify(body), { status, headers: { 'Content-Type': 'application/json' } });

describe('Tray API', () => {
  it('reads every canonical fixture of the Tray contract', () => {
    expect(workerSchema.array().parse(workersJson.workers)).toHaveLength(7);
    for (const detail of Object.values(detailsJson)) expect(() => workerDetailSchema.parse(detail)).not.toThrow();
    expect(environmentSchema.parse(environmentJson).workers.STALE).toBe(1);
  });

  it("calls the plugin's proxy, not Tray", async () => {
    const spy = vi.spyOn(globalThis, 'fetch').mockResolvedValue(json(workersJson));
    expect(await httpTraySource.listWorkers()).toHaveLength(7);
    expect(spy.mock.calls[0]![0]).toBe('/pentaho/plugin/helix-tray/api/workers');
    spy.mockResolvedValue(json(Object.values(detailsJson)[0]));
    await httpTraySource.getWorker('carte-worker-7f9c');
    expect(spy.mock.calls[1]![0]).toBe('/pentaho/plugin/helix-tray/api/workers/carte-worker-7f9c');
  });

  it("keeps the proxy's error code and message", async () => {
    vi.spyOn(globalThis, 'fetch').mockResolvedValue(json({ error: 'tray_unreachable', message: "Tray at https://t can't be reached." }, 502));
    const error = await httpTraySource.getEnvironment().catch((e: unknown) => e);
    expect(error).toBeInstanceOf(ApiError);
    expect(trayErrorCode(error)).toBe('tray_unreachable');
    expect((error as ApiError).message).toBe("Tray at https://t can't be reached.");
    expect((error as ApiError).status).toBe(502);
  });

  it('falls back to the status line when the error body is not JSON', async () => {
    vi.spyOn(globalThis, 'fetch').mockResolvedValue(new Response('<html/>', { status: 500, statusText: 'Server Error' }));
    const error = (await httpTraySource.getConfig().catch((e: unknown) => e)) as ApiError;
    expect(error.code).toBeUndefined();
    expect(error.message).toBe('500 Server Error');
  });

  it('calls a heartbeat late after three missed intervals, never for offline workers', () => {
    const now = Date.parse('2026-12-08T10:05:00Z');
    const at = (s: number) => new Date(now - s * 1000).toISOString();
    expect(heartbeatLate({ lastHeartbeatAt: at(44), heartbeatSeconds: 15, state: 'ONLINE' }, now)).toBe(false);
    expect(heartbeatLate({ lastHeartbeatAt: at(46), heartbeatSeconds: 15, state: 'STALE' }, now)).toBe(true);
    expect(heartbeatLate({ lastHeartbeatAt: at(3600), heartbeatSeconds: 15, state: 'OFFLINE' }, now)).toBe(false);
    expect(heartbeatLate({ lastHeartbeatAt: null, state: 'PENDING' }, now)).toBe(false);
  });
});

describe('usesSharedLogin', () => {
  it('is true only for a plugin worker without signed-dispatch, on a Tray that reports capabilities', () => {
    expect(usesSharedLogin({ legacy: false, capabilities: [] })).toBe(true);
    expect(usesSharedLogin({ legacy: false, capabilities: ['signed-dispatch'] })).toBe(false);
    expect(usesSharedLogin({ legacy: true, capabilities: [] })).toBe(false);
    expect(usesSharedLogin({ legacy: false })).toBe(false);
  });
});

