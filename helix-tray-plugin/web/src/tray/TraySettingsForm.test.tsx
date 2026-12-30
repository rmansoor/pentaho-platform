/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { afterEach, describe, expect, it, vi } from 'vitest';
import { screen, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { createFixtureTraySource, type TrayFixtureMode } from '../api/mock/tray-fixture';
import type { TraySource } from '../api/tray';
import { applyLanguage } from '../i18n';
import { renderPage } from '../test/render-page';

afterEach(() => applyLanguage('en'));

const KEY = 'made-up-admin-key-1234';

const form = () => within(screen.getByRole('form', { name: 'Tray settings' }));
const formReady = async () => within(await screen.findByRole('form', { name: 'Tray settings' }));

async function page(mode: TrayFixtureMode, over: Partial<TraySource> = {}) {
  const source = createFixtureTraySource({ mode });
  const spied: TraySource = {
    ...source,
    saveSettings: vi.fn(source.saveSettings),
    testSettings: vi.fn(source.testSettings),
    ...over,
  };
  await renderPage(spied);
  return { source: spied, user: userEvent.setup() };
}

describe('Tray settings form (CWBA-901)', () => {
  it('sets Tray up from the page: test, then save', async () => {
    const { source, user } = await page('disabled');
    expect(await screen.findByRole('heading', { name: 'Tray isn’t set up on this server' })).toBeInTheDocument();
    expect(screen.queryByText(/tray\.properties/)).not.toBeInTheDocument();

    await user.type(await screen.findByLabelText('Tray address'), 'https://tray.internal:8443/');
    await user.type(screen.getByLabelText('Admin key'), 'wrong');
    await user.click(screen.getByRole('button', { name: 'Test connection' }));
    expect(await screen.findByText(/Tray refused the key/)).toBeInTheDocument();
    expect(screen.getByLabelText('Admin key')).toHaveAttribute('aria-invalid', 'true');

    await user.clear(screen.getByLabelText('Admin key'));
    await user.type(screen.getByLabelText('Admin key'), KEY);
    await user.click(screen.getByRole('button', { name: 'Test connection' }));
    expect(await screen.findByText('Connected to Tray. It knows 7 workers.')).toBeInTheDocument();
    expect(source.saveSettings).not.toHaveBeenCalled();

    await user.click(form().getByRole('button', { name: 'Save' }));
    expect(source.saveSettings).toHaveBeenCalledWith({ enabled: true, url: 'https://tray.internal:8443', adminToken: KEY });
    expect(await screen.findByText('Tray settings saved.')).toBeInTheDocument();
  });

  it('says when nothing answers at the address', async () => {
    const { user } = await page('disabled');
    await user.type(await screen.findByLabelText('Tray address'), 'http://nowhere.example');
    await user.type(screen.getByLabelText('Admin key'), KEY);
    await user.click(screen.getByRole('button', { name: 'Test connection' }));
    expect(await screen.findByText(/Nothing answers at http:\/\/nowhere\.example/)).toBeInTheDocument();
    expect(screen.getByLabelText('Tray address')).toHaveAttribute('aria-invalid', 'true');
  });

  it('never shows a saved key, keeps it for the same address and asks for it again for a new one', async () => {
    const { source, user } = await page('normal');
    await user.click(await screen.findByRole('button', { name: 'Change Tray settings' }));
    const key = await screen.findByLabelText('Admin key');
    expect(key).toHaveValue('');
    expect(screen.getByText('A key is saved. Type to replace it.')).toBeInTheDocument();

    await user.click(screen.getByRole('button', { name: 'Test connection' }));
    expect(source.testSettings).toHaveBeenLastCalledWith({ url: expect.any(String) });

    const address = screen.getByLabelText('Tray address');
    await user.clear(address);
    await user.type(address, 'https://other-tray.example');
    expect(screen.getByText('The address changed: enter the key again.')).toBeInTheDocument();
    await user.click(form().getByRole('button', { name: 'Save' }));
    expect(source.saveSettings).toHaveBeenLastCalledWith({ enabled: true, url: 'https://other-tray.example' });
    expect(await screen.findByText(/Enter the key again for the new address/)).toBeInTheDocument();
  });

  it('removes the saved key when asked', async () => {
    const { source, user } = await page('normal');
    await user.click(await screen.findByRole('button', { name: 'Change Tray settings' }));
    await user.click(await screen.findByRole('button', { name: 'Remove the saved key' }));
    expect(screen.getByText('The saved key will be removed when you save.')).toBeInTheDocument();
    await user.click(screen.getByRole('checkbox', { name: 'Use Tray on this server' }));
    await user.click(form().getByRole('button', { name: 'Save' }));
    expect(source.saveSettings).toHaveBeenLastCalledWith({ enabled: false, url: expect.any(String), removeToken: true });
  });

  it('opens the form under the banner when Tray refuses the key', async () => {
    await page('auth-failed');
    const banner = await screen.findByRole('alert');
    expect(within(banner).getByText('Tray refused this server')).toBeInTheDocument();
    expect(await screen.findByLabelText('Admin key')).toBeVisible();
    expect(screen.getByRole('button', { name: 'Hide Tray settings' })).toHaveAttribute('aria-expanded', 'true');
  });

  it('asks for an address before saving', async () => {
    const { source, user } = await page('disabled');
    await user.click((await formReady()).getByRole('button', { name: 'Save' }));
    expect(screen.getByText('Enter Tray’s address.')).toBeInTheDocument();
    expect(source.saveSettings).not.toHaveBeenCalled();
  });

  it('is in German too', async () => {
    await applyLanguage('de');
    await page('disabled');
    expect(await screen.findByRole('button', { name: 'Verbindung testen' })).toBeInTheDocument();
    expect(screen.getByLabelText('Admin-Schlüssel')).toBeInTheDocument();
  });
});
