/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { ApiError, resetCsrfCache, send, sendOk } from './http';

// CWBA-396: only the CSRF check's own 403 is sent again with a new token.
const calls: string[] = [];
let tokens = 0;

function serve(answer: (attempt: number) => Response) {
  let attempts = 0;
  vi.stubGlobal(
    'fetch',
    vi.fn(async (input: RequestInfo | URL, init?: RequestInit) => {
      const url = String(input);
      if (url.includes('/api/csrf/token')) {
        tokens += 1;
        return new Response(null, { status: 204, headers: { 'X-CSRF-HEADER': 'X-CSRF-TOKEN', 'X-CSRF-TOKEN': `t${tokens}` } });
      }
      calls.push(`${init?.method} ${url} ${(init?.headers as Record<string, string>)['X-CSRF-TOKEN']}`);
      attempts += 1;
      return answer(attempts);
    }),
  );
}

beforeEach(() => {
  calls.length = 0;
  tokens = 0;
  resetCsrfCache();
});
afterEach(() => vi.unstubAllGlobals());

describe('a 403 is sent again only when the CSRF check refused it', () => {
  it('sends an application 403 once, and passes it on', async () => {
    serve(() => new Response('You may not save here', { status: 403 }));
    const response = await send('POST', '/plugin/scheduler-plugin/api/scheduler/job', { body: '{}' });
    expect(response.status).toBe(403);
    expect(await response.text()).toBe('You may not save here');
    expect(calls).toHaveLength(1);
  });

  it('sendOk throws the application 403 after one request', async () => {
    serve(() => new Response('', { status: 403, statusText: 'Forbidden' }));
    await expect(sendOk('DELETE', '/repo/files/x')).rejects.toMatchObject({ status: 403 });
    expect(calls).toHaveLength(1);
  });

  it('retries the CSRF check refusal once, with a new token', async () => {
    serve((n) => (n === 1 ? new Response('', { status: 403, headers: { 'X-CSRF-REJECTED': 'true' } }) : new Response(null, { status: 204 })));
    const response = await send('POST', '/repo/files/x');
    expect(response.status).toBe(204);
    expect(calls).toEqual([expect.stringMatching(/ t1$/), expect.stringMatching(/ t2$/)]);
  });

  it('retries the CSRF refusal only once', async () => {
    serve(() => new Response('', { status: 403, headers: { 'X-CSRF-REJECTED': 'true' } }));
    const response = await send('PUT', '/repo/files/x');
    expect(response.status).toBe(403);
    expect(calls).toHaveLength(2);
  });

  it('leaves a 401 to signing in again, as before', async () => {
    serve(() => new Response('', { status: 401 }));
    await expect(send('POST', '/repo/files/x')).rejects.toBeInstanceOf(ApiError);
  });
});
