/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { afterEach, describe, expect, it, vi } from 'vitest';
import { act, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { z } from 'zod';
import { renderApp, adminPageLink } from '../test/render-app';
import { createFixtureRepoSource } from '../api/mock/repo-fixture';
import { getJson } from '../api/http';
import { reportReachable, reportUnreachable, useServerStatus } from '../api/server-status';
import { areaOf } from './AreaGuard';

const failHome = vi.hoisted(() => ({ on: false }));
vi.mock('../features/home/HomePage', async (original) => {
  const real = await original<typeof import('../features/home/HomePage')>();
  return {
    ...real,
    HomePage: (props: Record<string, unknown>) => {
      if (failHome.on) throw new Error('boom');
      return real.HomePage(props as never);
    },
  };
});

afterEach(() => {
  failHome.on = false;
  reportReachable();
  vi.unstubAllGlobals();
  vi.restoreAllMocks();
});

describe('No permission (SYS-S3)', () => {
  it("shows the no-permission page, not the area, to someone who can't open it", async () => {
    await renderApp('/admin', createFixtureRepoSource({ administrator: false, permissions: { canAdminister: false } }));
    expect(await screen.findByRole('heading', { level: 1, name: "You don't have access to this area" })).toBeInTheDocument();
    expect(screen.getByText(/Administration needs a permission/)).toBeInTheDocument();
    expect(screen.queryByRole('navigation', { name: 'Administration pages' })).not.toBeInTheDocument();
    expect(screen.getAllByRole('link', { name: 'Home' }).length).toBeGreaterThan(0);
  });

  it('lets an administrator in', async () => {
    await renderApp('/admin');
    expect(await adminPageLink('Users')).toBeInTheDocument();
  });

  it('knows the area of a path, with or without the console base path', () => {
    expect(areaOf('/admin')).toBe('/admin');
    expect(areaOf('/pentaho/console/admin/x')).toBe('/admin');
    expect(areaOf('/files/trash')).toBe('/files');
  });
});

describe('Not found (SYS-S2)', () => {
  it('offers the way back to Home and Files', async () => {
    await renderApp('/no/such/page');
    const main = await screen.findByRole('main');
    expect(await within(main).findByRole('heading', { level: 1 })).toBeInTheDocument();
    expect(within(main).getByRole('link', { name: 'Home' })).toBeInTheDocument();
    expect(within(main).getByRole('link', { name: 'Files' })).toBeInTheDocument();
  });
});

describe('An area that fails (SYS-S5)', () => {
  it('shows its own error with an ID and Reload area; the rest of the console keeps working', async () => {
    const user = userEvent.setup();
    vi.spyOn(console, 'error').mockImplementation(() => {});
    failHome.on = true;
    await renderApp('/home');
    expect(await screen.findByRole('heading', { level: 1, name: 'This area ran into a problem' })).toBeInTheDocument();
    const id = screen.getByText(/^[A-Z0-9]{6}$/).textContent;
    expect(console.error).toHaveBeenCalledWith(expect.stringContaining(`error ${id}`), expect.any(Error), expect.anything());
    // The shell is still there.
    expect(screen.getAllByRole('navigation', { name: 'Areas' }).length).toBeGreaterThan(0);

    failHome.on = false;
    await user.click(screen.getByRole('button', { name: 'Reload area' }));
    await waitFor(() => expect(screen.queryByRole('heading', { name: 'This area ran into a problem' })).not.toBeInTheDocument());
  });
});

describe('Server unavailable (SYS-S4)', () => {
  it('follows every call: no answer marks the server unreachable, an answer marks it back', async () => {
    vi.stubGlobal('fetch', vi.fn(async () => { throw new TypeError('Failed to fetch'); }));
    await expect(getJson('/thing', z.unknown())).rejects.toMatchObject({ status: 0 });
    expect(useServerStatus.getState().unreachable).toBe(true);

    vi.stubGlobal('fetch', vi.fn(async () => new Response('{}', { headers: { 'Content-Type': 'application/json' } })));
    await getJson('/thing', z.unknown());
    expect(useServerStatus.getState().unreachable).toBe(false);
  });

  it('shows a banner until the server answers again, checking a public file', async () => {
    const user = userEvent.setup();
    await renderApp('/home');
    await screen.findByRole('heading', { level: 1 });
    act(() => reportUnreachable());
    const banner = await screen.findByRole('alert');
    expect(banner).toHaveTextContent("Can't reach the server.");

    const fetch = vi.fn(async () => new Response(null, { status: 200 }));
    vi.stubGlobal('fetch', fetch);
    await user.click(within(banner).getByRole('button', { name: 'Try again' }));
    await waitFor(() => expect(screen.queryByText("Can't reach the server.")).not.toBeInTheDocument());
    const [url, init] = fetch.mock.calls[0] as unknown as [string, RequestInit];
    expect(url).toMatch(/\/pentaho\/ping\/alive\.gif\?_=\d+$/);
    expect(init.credentials).toBe('omit');
  });
});
