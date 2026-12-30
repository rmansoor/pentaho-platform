/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { afterEach, beforeAll, describe, expect, it, vi } from 'vitest';
import { render, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { LicenseInstallPanel, updateText } from './LicenseInstallPanel';
import { LICENSE_KEY } from '../../api/license';
import { loadTexts } from '../../i18n';

const KEY = 'HELIX1-eyJsaWNlbnNlIjoxfQ_c2lnbmF0dXJl';
const REQUEST = 'HELIXREQ-eyJyZXF1ZXN0IjoxfQ';
const ACTIVATION = 'HELIXACT-eyJhY3RpdmF0aW9uIjoxfQ_c2ln';

const json = (body: unknown, status = 200) => new Response(JSON.stringify(body), { status, headers: { 'Content-Type': 'application/json' } });

const licensed = {
  state: 'LICENSED',
  status: 'VALID',
  reason: '',
  source: 'file',
  checkedAt: '2026-12-26T21:45:00Z',
  warnings: [],
  license: null,
};

interface Call {
  method: string;
  path: string;
  body?: unknown;
}

/** A fake server: what each route answers, and every call made, with its body. */
function server(routes: { pending?: string | null; pendingStatus?: number; request?: Response; activation?: Response; update?: Response } = {}) {
  let pending = routes.pending ?? null;
  const calls: Call[] = [];
  vi.spyOn(globalThis, 'fetch').mockImplementation(async (input, init) => {
    const url = new URL(String(input), 'http://localhost');
    const method = init?.method ?? 'GET';
    const body = typeof init?.body === 'string' ? JSON.parse(init.body) : undefined;
    calls.push({ method, path: url.pathname, body });
    if (url.pathname.endsWith('/csrf/token')) return new Response(null, { status: 204 });
    if (url.pathname.endsWith('/license/pending')) {
      if (routes.pendingStatus) return new Response(null, { status: routes.pendingStatus });
      if (method === 'DELETE') {
        pending = null;
        return new Response(null, { status: 204 });
      }
      return json({ request: pending });
    }
    if (url.pathname.endsWith('/license/request')) {
      const r = routes.request ?? json({ request: REQUEST });
      if (r.ok) pending = REQUEST;
      return r;
    }
    if (url.pathname.endsWith('/license/activation')) {
      const r = routes.activation ?? json(licensed);
      if (r.ok) pending = null;
      return r;
    }
    if (url.pathname.endsWith('/license/update-check')) return routes.update ?? json({ outcome: 'UP_TO_DATE', message: '', revision: 1, newRevision: null, license: licensed });
    if (url.pathname.endsWith('/api/license')) return json(licensed);
    return new Response('{}', { status: 404 });
  });
  return calls;
}

function renderPanel() {
  const client = new QueryClient({ defaultOptions: { queries: { retry: false } } });
  render(
    <QueryClientProvider client={client}>
      <LicenseInstallPanel />
    </QueryClientProvider>,
  );
  return client;
}

beforeAll(() => loadTexts('admin'));

afterEach(() => vi.restoreAllMocks());

describe('Install or renew the license (CWBA-575)', () => {
  it('step 1 sends the key in a POST body and shows the request code to send', async () => {
    const calls = server();
    const user = userEvent.setup();
    renderPanel();

    await user.type(await screen.findByLabelText('License key or activation code'), `${KEY.slice(0, 20)}\n  ${KEY.slice(20)}`);
    await user.click(screen.getByRole('button', { name: 'Continue' }));

    expect(await screen.findByLabelText('1. Send this request code to CrossWalk Data')).toHaveValue(REQUEST);
    const post = calls.find((c) => c.path.endsWith('/license/request'))!;
    expect(post).toMatchObject({ method: 'POST', body: { key: KEY } });
    // Never in an address.
    expect(calls.every((c) => !c.path.includes('HELIX'))).toBe(true);
    expect(screen.getByLabelText('2. Paste the activation code you received')).toBeInTheDocument();
  });

  it('downloads the request code as a file made in the browser', async () => {
    const calls = server({ pending: REQUEST });
    const blobs: Blob[] = [];
    const create = vi.fn((b: Blob) => {
      blobs.push(b);
      return 'blob:request';
    });
    const revoke = vi.fn();
    Object.assign(URL, { createObjectURL: create, revokeObjectURL: revoke });
    const click = vi.spyOn(HTMLAnchorElement.prototype, 'click').mockImplementation(function (this: HTMLAnchorElement) {
      expect(this.download).toBe('activation-request.txt');
      expect(this.href).toBe('blob:request');
    });
    const user = userEvent.setup();
    renderPanel();

    await user.click(await screen.findByRole('button', { name: 'Download' }));
    expect(click).toHaveBeenCalledTimes(1);
    expect(await blobs[0]!.text()).toBe(`${REQUEST}\n`);
    expect(revoke).toHaveBeenCalledWith('blob:request');
    // made in the browser: no call to the server for it
    expect(calls.filter((c) => c.method !== 'GET')).toEqual([]);
  });

  it('step 2 installs the activation code and refreshes the license status', async () => {
    const calls = server({ pending: REQUEST });
    const user = userEvent.setup();
    const client = renderPanel();
    client.setQueryData(LICENSE_KEY, { ...licensed, state: 'NOT_LICENSED' });

    await user.type(await screen.findByLabelText('2. Paste the activation code you received'), ACTIVATION);
    await user.click(screen.getByRole('button', { name: 'Install' }));

    await waitFor(() => expect(calls.some((c) => c.path.endsWith('/license/activation'))).toBe(true));
    expect(calls.find((c) => c.path.endsWith('/license/activation'))).toMatchObject({ method: 'POST', body: { code: ACTIVATION } });
    await waitFor(() => expect(client.getQueryData(LICENSE_KEY)).toMatchObject({ state: 'LICENSED' }));
    // The pending request is gone once installed: back to step 1, with nothing left in the fields.
    expect(await screen.findByLabelText('License key or activation code')).toHaveValue('');
  });

  it('a renewal is an activation code pasted where the key goes: straight to install', async () => {
    const calls = server();
    const user = userEvent.setup();
    renderPanel();

    await user.type(await screen.findByLabelText('License key or activation code'), ACTIVATION);
    await user.click(screen.getByRole('button', { name: 'Continue' }));

    await waitFor(() => expect(calls.some((c) => c.path.endsWith('/license/activation'))).toBe(true));
    expect(calls.some((c) => c.path.endsWith('/license/request'))).toBe(false);
  });

  it('shows the server’s reason when the library refuses, without what was pasted', async () => {
    server({
      pending: REQUEST,
      activation: json({ error: 'refused', message: 'This activation is for another machine.' }, 400),
    });
    const user = userEvent.setup();
    renderPanel();

    await user.type(await screen.findByLabelText('2. Paste the activation code you received'), ACTIVATION);
    await user.click(screen.getByRole('button', { name: 'Install' }));

    const alert = await screen.findByRole('alert');
    expect(alert).toHaveTextContent('Not installed: This activation is for another machine.');
    expect(alert.textContent).not.toContain('HELIXACT');
  });

  it('names a code of the wrong kind in the console’s own words', async () => {
    server({ pending: REQUEST, activation: json({ error: 'is_license_key', message: 'English text' }, 400) });
    const user = userEvent.setup();
    renderPanel();

    await user.type(await screen.findByLabelText('2. Paste the activation code you received'), KEY);
    await user.click(screen.getByRole('button', { name: 'Install' }));

    expect(await screen.findByRole('alert')).toHaveTextContent('That is the license key. Paste the activation code you received');
  });

  it('asks for something to paste before calling the server', async () => {
    const calls = server();
    const user = userEvent.setup();
    renderPanel();

    await user.click(await screen.findByRole('button', { name: 'Continue' }));

    expect(await screen.findByRole('alert')).toHaveTextContent('Paste a license key or an activation code.');
    expect(calls.some((c) => c.method === 'POST')).toBe(false);
  });

  it('Start over forgets the request on the server', async () => {
    const calls = server({ pending: REQUEST });
    const user = userEvent.setup();
    renderPanel();

    await user.click(await screen.findByRole('button', { name: 'Start over' }));

    expect(await screen.findByLabelText('License key or activation code')).toBeInTheDocument();
    expect(calls.some((c) => c.method === 'DELETE' && c.path.endsWith('/license/pending'))).toBe(true);
  });

  it('says so when the server build has no license library', async () => {
    server({ pendingStatus: 503 });
    renderPanel();

    expect(await screen.findByRole('alert')).toHaveTextContent('This server build cannot install licenses.');
    expect(screen.queryByLabelText('License key or activation code')).toBeNull();
  });

  it('points to the command line', async () => {
    server();
    renderPanel();
    expect(await screen.findByText(/helix-license\.sh \(helix-license\.bat on Windows\)/)).toBeInTheDocument();
  });
});

describe('Updates from the license portal (CWDI-536)', () => {
  it('the button asks the server to check the portal now, with a POST', async () => {
    const calls = server({ update: json({ outcome: 'INSTALLED', message: '', revision: 1, newRevision: 2, license: licensed }) });
    const user = userEvent.setup();
    renderPanel();
    await user.click(await screen.findByRole('button', { name: 'Check for a license update' }));
    await waitFor(() => expect(calls.some((c) => c.method === 'POST' && c.path.endsWith('/license/update-check'))).toBe(true));
    expect(screen.getByText(/also checks every 6 hours/)).toBeInTheDocument();
  });

  it('says what each outcome means, and marks failures', () => {
    expect(updateText({ outcome: 'INSTALLED', newRevision: 3 }).text).toBe('Installed the update from the license portal (revision 3).');
    expect(updateText({ outcome: 'UP_TO_DATE' })).toEqual({ text: 'This server has the newest license from the portal.' });
    expect(updateText({ outcome: 'NOT_LINKED' }).text).toMatch(/isn't linked to the license portal/);
    expect(updateText({ outcome: 'NO_ACTIVATION' }).text).toMatch(/nothing to update/);
    expect(updateText({ outcome: 'REFUSED' }).tone).toBe('danger');
    expect(updateText({ outcome: 'INSTALL_REFUSED' }).tone).toBe('danger');
    expect(updateText({ outcome: 'UNREACHABLE' })).toEqual({ text: "The license portal can't be reached right now. The license stays as it is.", tone: 'danger' });
  });
});
