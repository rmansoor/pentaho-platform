/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { afterEach, describe, expect, it, vi } from 'vitest';
import { screen, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { renderApp } from '../../test/render-app';
import { createFixtureRepoSource } from '../../api/mock/repo-fixture';
import { resetCsrfCache } from '../../api/http';
import { httpRepoSource } from '../../api/repo';

const REPORTS = '/files?path=/public/Steel Wheels/Reports';

afterEach(() => {
  vi.unstubAllGlobals();
  vi.restoreAllMocks();
  resetCsrfCache();
});

describe('Upload progress', () => {
  it('shows how much is sent, then that the server is importing, then the result', async () => {
    const user = userEvent.setup();
    await renderApp(REPORTS, createFixtureRepoSource({ delayMs: 40 }));
    await screen.findByRole('grid', { name: 'Files in Reports' }, { timeout: 3000 });
    await user.click(screen.getByRole('button', { name: /^New/ }));
    await user.click(screen.getByRole('menuitem', { name: 'Upload files' }));
    const dialog = await screen.findByRole('dialog', { name: 'Upload files' });
    await user.upload(within(dialog).getByLabelText(/Drop files here/), [new File(['PK'], 'Big archive.zip', { type: 'application/zip' })]);
    await user.click(within(dialog).getByRole('button', { name: 'Upload' }));

    const bar = await within(dialog).findByRole('progressbar', { name: 'Upload progress' });
    expect(bar).toHaveAttribute('aria-valuenow', '50');
    expect(within(dialog).getByText('Sending… 50%')).toBeInTheDocument();
    expect(await within(dialog).findByText('Sent. The server is importing the files…')).toBeInTheDocument();
    expect(within(dialog).getByRole('progressbar')).not.toHaveAttribute('aria-valuenow');
    expect(await screen.findByText('Uploaded "Big archive.zip"', {}, { timeout: 3000 })).toBeInTheDocument();
  });
});

interface SentRequest {
  method: string;
  url: string;
  headers: Record<string, string>;
  withCredentials: boolean;
}

/** Enough of XMLHttpRequest to drive the upload: records requests and answers from `answer`. */
function fakeXhr(answer: (req: SentRequest) => { status: number; body?: string; responseURL?: string; headers?: Record<string, string> }) {
  const requests: SentRequest[] = [];
  class FakeXhr {
    method = '';
    url = '';
    headers: Record<string, string> = {};
    withCredentials = false;
    status = 0;
    statusText = '';
    responseText = '';
    responseURL = '';
    responseHeaders: Record<string, string> = { 'Content-Type': 'text/html' };
    upload: { onprogress?: (e: { lengthComputable: boolean; loaded: number; total: number }) => void; onload?: () => void } = {};
    onload?: () => void;
    onerror?: () => void;
    open(method: string, url: string) {
      this.method = method;
      this.url = url;
    }
    setRequestHeader(name: string, value: string) {
      this.headers[name] = value;
    }
    getResponseHeader(name: string) {
      return this.responseHeaders[name] ?? null;
    }
    send() {
      requests.push(this);
      queueMicrotask(() => {
        this.upload.onprogress?.({ lengthComputable: true, loaded: 25, total: 100 });
        this.upload.onload?.();
        const a = answer(this);
        if (a.status === 0) {
          this.onerror?.();
          return;
        }
        Object.assign(this, { status: a.status, responseText: a.body ?? '', responseURL: a.responseURL ?? this.url });
        if (a.headers) Object.assign(this.responseHeaders, a.headers);
        this.onload?.();
      });
    }
  }
  vi.stubGlobal('XMLHttpRequest', FakeXhr);
  return requests;
}

/** CSRF token answers: a fresh token each time it is asked for. */
function csrfTokens() {
  let n = 0;
  vi.spyOn(globalThis, 'fetch').mockImplementation(async () => {
    n++;
    return new Response(null, { status: 204, headers: { 'X-CSRF-HEADER': 'X-CSRF-TOKEN', 'X-CSRF-TOKEN': `t${n}` } });
  });
}

const zip = () => [new File(['PK'], 'a.zip')];

describe('Upload request with progress', () => {
  it('sends with the CSRF header and reports progress', async () => {
    csrfTokens();
    const requests = fakeXhr(() => ({ status: 200, body: '<html><title>Repository Import Log</title></html>' }));
    const seen: number[] = [];
    const result = await httpRepoSource.upload('/public', zip(), { overwrite: false, archivePermissions: false, archiveOwner: false, onProgress: (f) => seen.push(f) });

    expect(result).toEqual({ ok: true });
    expect(requests).toHaveLength(1);
    expect(requests[0]).toMatchObject({ method: 'POST', withCredentials: true });
    expect(requests[0]!.url).toContain('/repo/files/import/multiple');
    expect(requests[0]!.headers['X-CSRF-TOKEN']).toBe('t1');
    expect(requests[0]!.headers['Content-Type']).toBeUndefined();
    expect(seen).toEqual([0.25, 1]);
  });

  it('gets a new token once when the server rejects the old one', async () => {
    csrfTokens();
    const requests = fakeXhr((req) => (req.headers['X-CSRF-TOKEN'] === 't1' ? { status: 403, headers: { 'X-CSRF-REJECTED': 'true' } } : { status: 200, body: '<html></html>' }));
    const result = await httpRepoSource.upload('/public', zip(), { overwrite: false, archivePermissions: false, archiveOwner: false, onProgress: () => {} });
    expect(result.ok).toBe(true);
    expect(requests.map((r) => r.headers['X-CSRF-TOKEN'])).toEqual(['t1', 't2']);
  });

  it('sends an upload the application refuses with 403 only once (CWBA-396)', async () => {
    csrfTokens();
    const requests = fakeXhr(() => ({ status: 403, body: 'no permission' }));
    const result = await httpRepoSource.upload('/public', zip(), { overwrite: false, archivePermissions: false, archiveOwner: false, onProgress: () => {} }).catch((e: unknown) => e);
    expect(result).toBeDefined();
    expect(requests).toHaveLength(1);
  });

  it('treats a redirect to the login page as signed out, and no answer as unreachable', async () => {
    csrfTokens();
    fakeXhr(() => ({ status: 200, body: '<html>login</html>', responseURL: 'http://localhost/pentaho/Login' }));
    await expect(httpRepoSource.upload('/public', zip(), { overwrite: false, archivePermissions: false, archiveOwner: false, onProgress: () => {} })).rejects.toMatchObject({ status: 401 });

    fakeXhr(() => ({ status: 0 }));
    await expect(httpRepoSource.upload('/public', zip(), { overwrite: false, archivePermissions: false, archiveOwner: false, onProgress: () => {} })).rejects.toMatchObject({ status: 0 });
  });

  it('still uses fetch when nobody asks for progress', async () => {
    const calls: string[] = [];
    vi.spyOn(globalThis, 'fetch').mockImplementation(async (input) => {
      calls.push(String(input));
      return String(input).includes('/csrf/token') ? new Response(null, { status: 204 }) : new Response('<html></html>', { status: 200 });
    });
    const requests = fakeXhr(() => ({ status: 200 }));
    await httpRepoSource.upload('/public', zip(), { overwrite: false, archivePermissions: false, archiveOwner: false });
    expect(requests).toHaveLength(0);
    expect(calls.some((u) => u.includes('/repo/files/import/multiple'))).toBe(true);
  });
});
