/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { ApiError, getJson, sendOk } from './http';
import { recoverSession, resetSessionRecovery, setSessionRecovery } from './session-recovery';
import { z } from 'zod';

type Route = (url: string, init?: RequestInit) => Response | undefined;
let signedIn = true;
const calls: string[] = [];

function serve(route: Route) {
  vi.stubGlobal(
    'fetch',
    vi.fn(async (input: RequestInfo | URL, init?: RequestInit) => {
      const url = String(input);
      calls.push(`${init?.method ?? 'GET'} ${url}`);
      if (url.endsWith('/api/session/userName')) return signedIn ? new Response('admin') : new Response('', { status: 401 });
      if (url.includes('/api/csrf/token')) return new Response(null, { status: 204 });
      return route(url, init) ?? new Response('{}', { headers: { 'Content-Type': 'application/json' } });
    }),
  );
}

beforeEach(() => {
  signedIn = true;
  calls.length = 0;
});
afterEach(() => {
  resetSessionRecovery();
  vi.unstubAllGlobals();
});

const json = (body: unknown) => new Response(JSON.stringify(body), { headers: { 'Content-Type': 'application/json' } });

describe('signing in again when the session ends', () => {
  it('holds a call while the person signs in, then makes it again', async () => {
    let session = true;
    serve((url) => (url.endsWith('/api/thing') ? (session ? json({ ok: 1 }) : new Response('', { status: 401 })) : undefined));
    session = false;
    signedIn = false;
    const dialog = vi.fn(async (user: string | null) => {
      expect(user).toBe('admin');
      session = true;
      signedIn = true;
    });
    setSessionRecovery(dialog, 'admin');

    await expect(getJson('/thing', z.object({ ok: z.number() }))).resolves.toEqual({ ok: 1 });
    expect(dialog).toHaveBeenCalledTimes(1);
    expect(calls.filter((c) => c.endsWith('/api/thing'))).toHaveLength(2);
  });

  it('asks once for every call that fails meanwhile', async () => {
    let session = false;
    signedIn = false;
    serve((url) => (url.includes('/api/') ? (session ? json({}) : new Response('', { status: 401 })) : undefined));
    let finish!: () => void;
    const dialog = vi.fn(() => new Promise<void>((r) => (finish = () => { session = true; signedIn = true; r(); })));
    setSessionRecovery(dialog, 'admin');
    const all = Promise.all([getJson('/a', z.unknown()), getJson('/b', z.unknown()), sendOk('PUT', '/c', { body: 'x' })]);
    await vi.waitFor(() => expect(dialog).toHaveBeenCalled());
    finish();
    await expect(all).resolves.toHaveLength(3);
    expect(dialog).toHaveBeenCalledTimes(1);
  });

  it("doesn't ask when the 401 means 'not allowed' and the session is fine", async () => {
    serve((url) => (url.endsWith('/api/system/refresh/metadata') ? new Response('', { status: 401 }) : undefined));
    const dialog = vi.fn(async () => {});
    setSessionRecovery(dialog, 'suzy');
    await expect(getJson('/system/refresh/metadata', z.unknown())).rejects.toMatchObject({ status: 401 });
    expect(dialog).not.toHaveBeenCalled();
  });

  it('lets the call fail as before when the person gives up, or before the console had a session', async () => {
    signedIn = false;
    serve((url) => (url.endsWith('/api/thing') ? new Response('', { status: 401 }) : undefined));
    await expect(getJson('/thing', z.unknown())).rejects.toBeInstanceOf(ApiError);

    setSessionRecovery(async () => Promise.reject(new Error('declined')), 'admin');
    await expect(getJson('/thing', z.unknown())).rejects.toMatchObject({ status: 401 });
  });

  it('never asks for the sign-in calls themselves', async () => {
    const dialog = vi.fn(async () => {});
    setSessionRecovery(dialog, 'admin');
    expect(await recoverSession('/pentaho/j_spring_security_check')).toBe(false);
    expect(await recoverSession('/pentaho/api/auth/methods')).toBe(false);
    expect(dialog).not.toHaveBeenCalled();
  });
});
