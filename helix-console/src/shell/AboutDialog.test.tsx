/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { afterEach, describe, expect, it, vi } from 'vitest';
import { screen, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { renderApp } from '../test/render-app';
import { createFixtureRepoSource } from '../api/mock/repo-fixture';
import { documentationLink } from './AboutDialog';

const rail = () => screen.getAllByRole('navigation', { name: 'Areas' })[0]!;
async function openMenu(about?: { productVersion?: string; documentationUrl?: string }) {
  const user = userEvent.setup();
  await renderApp('/home', createFixtureRepoSource({ about }));
  await user.click(await within(rail()).findByRole('button', { name: 'Account: admin' }));
  return user;
}

afterEach(() => {
  vi.unstubAllGlobals();
  vi.restoreAllMocks();
});

describe('About Helix and Documentation', () => {
  it('shows the version the server runs', async () => {
    const user = await openMenu({ productVersion: '11.1.0.0-SNAPSHOT' });
    await user.click(await screen.findByRole('menuitem', { name: 'About Helix' }));
    const dialog = await screen.findByRole('dialog', { name: 'About Helix' });
    expect(within(dialog).getByText('11.1.0.0-SNAPSHOT')).toBeInTheDocument();
    expect(within(dialog).getByText(/based on the open-source Pentaho 10\.1 code/)).toBeInTheDocument();
  });

  it('asks /api/version/show on a server without the bootstrap', async () => {
    const fetch = vi.fn(async () => new Response('11.0.0.0-237', { headers: { 'Content-Type': 'text/plain' } }));
    vi.stubGlobal('fetch', fetch);
    const user = await openMenu();
    await user.click(await screen.findByRole('menuitem', { name: 'About Helix' }));
    expect(await within(await screen.findByRole('dialog', { name: 'About Helix' })).findByText('11.0.0.0-237')).toBeInTheDocument();
    expect(String((fetch.mock.calls[0] as unknown[])[0])).toMatch(/\/api\/version\/show$/);
  });

  it('opens the configured documentation in a new tab, and has no item without one', async () => {
    const open = vi.spyOn(window, 'open').mockReturnValue(null);
    const user = await openMenu({ documentationUrl: 'https://docs.example.com/console' });
    await user.click(await screen.findByRole('menuitem', { name: 'Documentation' }));
    expect(open).toHaveBeenCalledWith('https://docs.example.com/console', '_blank', 'noopener');

    expect(documentationLink('')).toBeNull();
    expect(documentationLink('javascript:alert(1)')).toBeNull();
  });

  it('leaves Documentation out when none is configured', async () => {
    await openMenu();
    await screen.findByRole('menuitem', { name: 'About Helix' });
    expect(screen.queryByRole('menuitem', { name: 'Documentation' })).not.toBeInTheDocument();
  });
});
