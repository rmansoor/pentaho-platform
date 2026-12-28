/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { afterEach, describe, expect, it, vi } from 'vitest';
import { ApiError } from './http';
import { environmentSchema, findRun, heartbeatLate, httpTraySource, trayErrorCode, usesSharedLogin, workerDetailSchema, workerSchema, type TrayRun, type TraySource } from './tray';
import environmentJson from './mock/tray/environment.json';
import workersJson from './mock/tray/workers.json';
import detailsJobJson from './mock/tray/run-details-job.json';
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

  it('sends each entry of a path as its own parameter (CWDI-247)', async () => {
    const spy = vi.spyOn(globalThis, 'fetch').mockImplementation(async () => json(detailsJobJson));
    await httpTraySource.getRunDetails('w1', 'c1', [], undefined);
    await httpTraySource.getRunDetails('w1', 'c1', [{ name: 'Load, then & check', copy: 0 }, { name: 'x', copy: 2 }], 'abc');
    const asked = spy.mock.calls.map((c) => new URL(String(c[0]), 'http://x'));
    expect(asked[0]!.pathname).toBe('/pentaho/plugin/helix-tray/api/runs/w1/c1/details');
    expect([...asked[0]!.searchParams]).toEqual([]);
    expect([...asked[1]!.searchParams]).toEqual([['path', '0:Load, then & check'], ['path', '2:x'], ['layoutId', 'abc']]);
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


describe('finding one run (CWDI-246)', () => {
  const run = (carteId: string, state: TrayRun['state'] = 'finished'): TrayRun => ({ workerId: 'w1', carteId, kind: 'trans', name: carteId, state, status: state });
  const sourceOf = (listRuns: TraySource['listRuns']) => ({ ...httpTraySource, listRuns });

  it('looks through the pages until it is there', async () => {
    const listRuns = vi.fn<TraySource['listRuns']>(async (_q, cursor) => (cursor ? { runs: [run('b')] } : { runs: [run('a')], nextCursor: 'p2' }));
    expect((await findRun(sourceOf(listRuns), 'w1', 'b'))?.carteId).toBe('b');
    expect(listRuns.mock.calls.map((c) => [c[0], c[1]])).toEqual([
      [{ workerId: 'w1', limit: 500 }, null],
      [{ workerId: 'w1', limit: 500 }, 'p2'],
    ]);
    expect(await findRun(sourceOf(listRuns), 'w1', 'none')).toBeNull();
  });

  it('gives up after a fixed number of pages', async () => {
    const listRuns = vi.fn<TraySource['listRuns']>(async () => ({ runs: [], nextCursor: 'more' }));
    expect(await findRun(sourceOf(listRuns), 'w1', 'x')).toBeNull();
    expect(listRuns).toHaveBeenCalledTimes(10);
  });

  it('asks only for runs in its last state while that still fits, then for all', async () => {
    const listRuns = vi.fn<TraySource['listRuns']>(async (q) => ({ runs: q.state ? [] : [run('a', 'failed')] }));
    expect((await findRun(sourceOf(listRuns), 'w1', 'a', run('a', 'running')))?.state).toBe('failed');
    expect(listRuns.mock.calls[0]![0]).toMatchObject({ state: 'running' });
    listRuns.mockClear();
    listRuns.mockResolvedValue({ runs: [run('a', 'running')] });
    await findRun(sourceOf(listRuns), 'w1', 'a', run('a', 'running'));
    expect(listRuns).toHaveBeenCalledTimes(1);
  });

  it('sends the filters under the names Tray uses', async () => {
    const fetch = vi.spyOn(globalThis, 'fetch').mockResolvedValue(json({ runs: [] }));
    await httpTraySource.listRuns({ state: 'failed', workerId: 'w1', from: '2026-12-07T10:05:00.000Z' }, null);
    const url = new URL(String(fetch.mock.calls[0]![0]), 'http://x');
    expect(Object.fromEntries(url.searchParams)).toEqual({ limit: '50', status: 'failed', worker: 'w1', from: '2026-12-07T10:05:00.000Z' });
  });
});
