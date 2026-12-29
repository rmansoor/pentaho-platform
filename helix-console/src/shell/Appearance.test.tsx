/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { afterEach, describe, expect, it } from 'vitest';
import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { renderApp } from '../test/render-app';
import { createFixtureRepoSource } from '../api/mock/repo-fixture';
import { APPEARANCE_SETTING, applyAppearance, parseAppearance, useAppearance, DEFAULT_APPEARANCE } from './appearance';

const rail = () => screen.getAllByRole('navigation', { name: 'Areas' })[0]!;
const root = document.documentElement;

afterEach(() => {
  delete root.dataset.theme;
  delete root.dataset.density;
  localStorage.removeItem('helix.console.appearance');
  useAppearance.setState(DEFAULT_APPEARANCE);
});

describe('Change password (CWBA-40, ACC-01)', () => {
  it('says plainly when the current password is wrong, and shows the server’s rule for a refused new one', async () => {
    const user = userEvent.setup();
    await renderApp('/home');
    await user.click(await within(rail()).findByRole('button', { name: 'Account: admin' }));
    await user.click(screen.getByRole('menuitem', { name: 'Change password' }));
    const dialog = screen.getByRole('dialog', { name: 'Change your password' });
    await user.type(within(dialog).getByLabelText('Current password'), 'not-it');
    await user.type(within(dialog).getByLabelText('New password'), 'n3w-pass');
    await user.type(within(dialog).getByLabelText('Confirm new password'), 'n3w-pass');
    await user.click(within(dialog).getByRole('button', { name: 'Change password' }));
    expect(await within(dialog).findByRole('alert')).toHaveTextContent('Your current password is not right. Nothing was changed.');

    await user.clear(within(dialog).getByLabelText('Current password'));
    await user.type(within(dialog).getByLabelText('Current password'), 'password');
    for (const label of ['New password', 'Confirm new password']) {
      await user.clear(within(dialog).getByLabelText(label));
      await user.type(within(dialog).getByLabelText(label), 'ab');
    }
    await user.click(within(dialog).getByRole('button', { name: 'Change password' }));
    await waitFor(() => expect(within(dialog).getByRole('alert')).toHaveTextContent('The server refused the new password: Passwords need at least 3 characters.'));
  });
});

describe('Appearance: theme and density (CWBA-40, ACC-04)', () => {
  it('applies a theme and density at once and saves them for the user', async () => {
    const user = userEvent.setup();
    const repo = createFixtureRepoSource();
    await renderApp('/home', repo);
    await user.click(await within(rail()).findByRole('button', { name: 'Account: admin' }));
    await user.click(screen.getByRole('menuitem', { name: 'Appearance' }));
    const dialog = await screen.findByRole('dialog', { name: 'Appearance' });
    expect(within(dialog).getByRole('radio', { name: 'System' })).toBeChecked();

    await user.click(within(dialog).getByRole('radio', { name: 'Dark' }));
    expect(root.dataset.theme).toBe('dark');
    await user.click(within(dialog).getByRole('radio', { name: /^Compact/ }));
    expect(root.dataset.density).toBe('compact');
    await waitFor(async () => expect(parseAppearance(await repo.getUserSetting(APPEARANCE_SETTING))).toEqual({ theme: 'dark', density: 'compact' }));

    // System hands the choice back to the browser: no data-theme at all.
    await user.click(within(dialog).getByRole('radio', { name: 'System' }));
    expect(root.dataset.theme).toBeUndefined();
  });

  it('starts in the user’s saved appearance', async () => {
    await renderApp('/home', createFixtureRepoSource({ settings: { [APPEARANCE_SETTING]: JSON.stringify({ theme: 'light', density: 'compact' }) } }));
    await waitFor(() => expect(root.dataset.theme).toBe('light'));
    expect(root.dataset.density).toBe('compact');
    expect(JSON.parse(localStorage.getItem('helix.console.appearance')!)).toEqual({ theme: 'light', density: 'compact' });
  });

  it('is in the command palette', async () => {
    const user = userEvent.setup();
    await renderApp('/home');
    await within(rail()).findByRole('button', { name: 'Account: admin' });
    await user.keyboard('{Control>}k{/Control}');
    const palette = await screen.findByRole('dialog', { name: 'Command palette' });
    await user.type(within(palette).getByRole('combobox', { name: 'Search commands' }), 'theme dark');
    await user.keyboard('{Enter}');
    expect(root.dataset.theme).toBe('dark');
  });

  it('reads stored settings defensively', () => {
    expect(parseAppearance(null)).toEqual(DEFAULT_APPEARANCE);
    expect(parseAppearance('{"theme":"neon","density":"tiny"}')).toEqual(DEFAULT_APPEARANCE);
    const el = document.createElement('html');
    applyAppearance({ theme: 'dark', density: 'compact' }, el);
    expect(el.dataset).toMatchObject({ theme: 'dark', density: 'compact' });
    applyAppearance(DEFAULT_APPEARANCE, el);
    expect(el.dataset.theme).toBeUndefined();
    expect(el.dataset.density).toBeUndefined();
  });
});
