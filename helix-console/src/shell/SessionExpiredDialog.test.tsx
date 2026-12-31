/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { renderApp } from '../test/render-app';
import { page, recoverSession, resetSessionRecovery } from '../api/session-recovery';

let who: string | null = null;
let methods: unknown[] = [{ id: 'form', type: 'form', url: 'j_spring_security_check' }];
const posted: string[] = [];

function answer(body: string | null, init: ResponseInit & { url?: string } = {}) {
  const response = new Response(body, init);
  if (init.url) Object.defineProperty(response, 'url', { value: init.url });
  return response;
}

beforeEach(() => {
  who = null;
  posted.length = 0;
  methods = [{ id: 'form', type: 'form', url: 'j_spring_security_check' }];
  vi.stubGlobal(
    'fetch',
    vi.fn(async (input: RequestInfo | URL, init?: RequestInit) => {
      const url = String(input);
      if (url.endsWith('/api/session/userName')) return who ? answer(who) : answer('', { status: 401 });
      if (url.endsWith('/api/auth/methods')) return answer(JSON.stringify(methods), { headers: { 'Content-Type': 'application/json' } });
      if (url.endsWith('/j_spring_security_check')) {
        const form = new URLSearchParams(String(init?.body));
        posted.push(`${form.get('j_username')}:${form.get('j_password')}`);
        if (form.get('j_password') !== 'password') return answer('<html/>', { url: 'http://localhost/pentaho/Login?login_error=1' });
        who = form.get('j_username');
        return answer('<html/>', { url: 'http://localhost/pentaho/console/home' });
      }
      return answer('', { status: 404 });
    }),
  );
});
afterEach(() => {
  resetSessionRecovery();
  vi.unstubAllGlobals();
  vi.restoreAllMocks();
});

/** The console is open, then a call finds the session gone. */
async function sessionEnds() {
  await renderApp('/home');
  await screen.findByRole('button', { name: 'Account: admin' });
  const recovered = recoverSession('/pentaho/api/repo/files/x');
  return { recovered, dialog: await screen.findByRole('dialog', { name: 'Your session has ended' }) };
}

describe('Session ended: sign in again in place', () => {
  it('signs in with the password over the page, and the waiting call carries on', async () => {
    const user = userEvent.setup();
    const { recovered, dialog } = await sessionEnds();
    expect(within(dialog).getByLabelText('User name')).toHaveValue('admin');

    await user.type(within(dialog).getByLabelText('Password'), 'wrong');
    await user.click(within(dialog).getByRole('button', { name: 'Sign in' }));
    expect(await within(dialog).findByRole('alert')).toHaveTextContent("That user name and password didn't work");

    await user.type(within(dialog).getByLabelText('Password'), 'password');
    await user.click(within(dialog).getByRole('button', { name: 'Sign in' }));
    await expect(recovered).resolves.toBe(true);
    await waitFor(() => expect(screen.queryByRole('dialog', { name: 'Your session has ended' })).not.toBeInTheDocument());
    expect(posted).toEqual(['admin:wrong', 'admin:password']);
    // The page behind it is still there.
    expect(screen.getByRole('button', { name: 'Account: admin' })).toBeInTheDocument();
  });

  it('leaves no modal open after signing in again, so the page takes clicks at once (CWBA-398)', async () => {
    const user = userEvent.setup();
    const { recovered, dialog } = await sessionEnds();
    await user.type(within(dialog).getByLabelText('Password'), 'password');
    await user.click(within(dialog).getByRole('button', { name: 'Sign in' }));
    await expect(recovered).resolves.toBe(true);
    await waitFor(() => expect(document.querySelectorAll('dialog[open]')).toHaveLength(0));
    // A click on the page works without reloading it: the account menu opens.
    const rail = screen.getAllByRole('navigation', { name: 'Areas' })[0]!;
    await user.click(within(rail).getByRole('button', { name: 'Account: admin' }));
    expect(await screen.findByRole('menuitem', { name: 'About Helix' })).toBeInTheDocument();
  });

  it('the full sign-in page brings the person back to where they are now, not where the dialog opened (CWBA-398)', async () => {
    const user = userEvent.setup();
    const before = window.location.href;
    const { dialog } = await sessionEnds();
    window.history.pushState(null, '', '/pentaho/console/files?path=%2Fpublic');
    const stop = (e: Event) => e.preventDefault();
    document.addEventListener('click', stop);
    try {
      const link = within(dialog).getByRole('link', { name: 'Use the full sign-in page instead' });
      await user.click(link);
      expect(link).toHaveAttribute('href', `${window.location.origin}/pentaho/console/files?path=%2Fpublic`);
    } finally {
      document.removeEventListener('click', stop);
      window.history.replaceState(null, '', before);
    }
  });

  it('starts the console over when someone else signs in', async () => {
    const user = userEvent.setup();
    const reload = vi.spyOn(page, 'reload').mockImplementation(() => {});
    const { dialog } = await sessionEnds();
    await user.clear(within(dialog).getByLabelText('User name'));
    await user.type(within(dialog).getByLabelText('User name'), 'suzy');
    await user.type(within(dialog).getByLabelText('Password'), 'password');
    await user.click(within(dialog).getByRole('button', { name: 'Sign in' }));
    await waitFor(() => expect(reload).toHaveBeenCalled());
  });

  it('offers each single sign-on provider, in a small window', async () => {
    const user = userEvent.setup();
    methods = [...methods, { id: 'keycloak', type: 'oidc', displayName: 'Keycloak', url: 'sso/oidc/keycloak' }];
    const open = vi.spyOn(window, 'open').mockReturnValue({ closed: true } as Window);
    const { dialog } = await sessionEnds();
    await user.click(await within(dialog).findByRole('button', { name: 'Sign in with Keycloak' }));
    expect(open).toHaveBeenCalledWith('/pentaho/sso/oidc/keycloak', 'helix-sign-in', expect.stringContaining('popup'));
  });

  it('says when the Google account is not a company account', async () => {
    const user = userEvent.setup();
    methods = [...methods, { id: 'google', type: 'oidc', displayName: 'Google', url: 'sso/oidc/google' }];
    const location = { origin: window.location.origin, pathname: '/pentaho/Login', search: '?sso_error=company_account' };
    vi.spyOn(window, 'open').mockReturnValue({ closed: false, location, close: () => {}, focus: () => {} } as unknown as Window);
    const { dialog } = await sessionEnds();
    await user.click(await within(dialog).findByRole('button', { name: 'Sign in with Google' }));
    expect(await within(dialog).findByText(/Sign in with your company account/)).toBeInTheDocument();
  });

  it('says when the account is in no group that gives access, without naming any group (CWBA-1389)', async () => {
    const user = userEvent.setup();
    methods = [...methods, { id: 'keycloak', type: 'oidc', displayName: 'Keycloak', url: 'sso/oidc/keycloak' }];
    const location = { origin: window.location.origin, pathname: '/pentaho/Login', search: '?sso_error=no_role' };
    vi.spyOn(window, 'open').mockReturnValue({ closed: false, location, close: () => {}, focus: () => {} } as unknown as Window);
    const { dialog } = await sessionEnds();
    await user.click(await within(dialog).findByRole('button', { name: 'Sign in with Keycloak' }));
    expect(await within(dialog).findByText('Single sign-on couldn’t sign you in: your account isn’t in a group that gives access to Helix. Ask your administrator to add you to one.')).toBeInTheDocument();
  });

  it('"Not now" lets the call fail, and stops asking until the next reload', async () => {
    const user = userEvent.setup();
    const { recovered, dialog } = await sessionEnds();
    await user.click(within(dialog).getByRole('button', { name: 'Not now' }));
    await expect(recovered).resolves.toBe(false);
    await expect(recoverSession('/pentaho/api/other')).resolves.toBe(false);
    expect(screen.queryByRole('dialog', { name: 'Your session has ended' })).not.toBeInTheDocument();
  });
});
