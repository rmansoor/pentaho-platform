/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { afterEach, describe, expect, it, vi } from 'vitest';
import { z } from 'zod';
import { postApiJson, resetCsrfCache } from './http';

afterEach(() => {
  vi.unstubAllGlobals();
  resetCsrfCache();
});

function stubFetch(answers: Array<(url: string, init: RequestInit) => Response>) {
  const calls: Array<{ url: string; init: RequestInit }> = [];
  vi.stubGlobal('fetch', async (url: string, init: RequestInit) => {
    calls.push({ url, init });
    return answers.shift()!(url, init);
  });
  return calls;
}

const csrf = (token: string) => () => new Response(null, { status: 204, headers: { 'X-CSRF-HEADER': 'X-CSRF-TOKEN', 'X-CSRF-TOKEN': token } });
const ok = () => new Response(JSON.stringify({ state: 'CANCELLED' }), { status: 200 });

describe('postApiJson', () => {
  it('sends the CSRF token, and reuses it', async () => {
    const calls = stubFetch([csrf('t1'), ok, ok]);
    await postApiJson('/pentaho/plugin/helix-tray/api/jobs/x/cancel', z.object({ state: z.string() }));
    await postApiJson('/pentaho/plugin/helix-tray/api/jobs/y/cancel', z.object({ state: z.string() }));
    expect(calls.map((c) => c.init.method)).toEqual(['GET', 'POST', 'POST']);
    expect(calls[0]!.url).toMatch(/^\/pentaho\/api\/csrf\/token\?url=http/);
    expect((calls[1]!.init.headers as Record<string, string>)['X-CSRF-TOKEN']).toBe('t1');
  });

  it('fetches a fresh token once when the server refuses the old one', async () => {
    const calls = stubFetch([csrf('old'), () => new Response('', { status: 403 }), csrf('new'), ok]);
    await expect(postApiJson('/p/cancel', z.object({ state: z.string() }))).resolves.toEqual({ state: 'CANCELLED' });
    expect((calls[3]!.init.headers as Record<string, string>)['X-CSRF-TOKEN']).toBe('new');
  });

  it('passes Tray errors through with their code', async () => {
    stubFetch([csrf('t'), () => new Response(JSON.stringify({ error: 'invalid_state', message: 'already ended' }), { status: 409 })]);
    await expect(postApiJson('/p/cancel', z.object({}))).rejects.toMatchObject({ status: 409, code: 'invalid_state', message: 'already ended' });
  });
});
