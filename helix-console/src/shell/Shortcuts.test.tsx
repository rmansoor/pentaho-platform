/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { describe, expect, it } from 'vitest';
import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { renderApp } from '../test/render-app';
import { createFixtureRepoSource } from '../api/mock/repo-fixture';
import { SHORTCUTS } from './ShortcutsSheet';
import { t } from '../i18n';

const RECENT = JSON.stringify([{ fullPath: '/public/Steel Wheels/Reports/Inventory List.prpt', title: 'Inventory List', lastUse: 1 }]);

async function palette(user: ReturnType<typeof userEvent.setup>) {
  await user.keyboard('{Control>}k{/Control}');
  const dialog = await screen.findByRole('dialog', { name: 'Command palette' });
  return { dialog, search: within(dialog).getByRole('combobox', { name: 'Search commands' }) };
}
const options = (dialog: HTMLElement) => within(dialog).queryAllByRole('option').map((o) => o.textContent);

describe('Command palette and keyboard shortcuts (CWBA-21)', () => {
  it('lists recent files first and offers every View and Help command', async () => {
    const user = userEvent.setup();
    const repo = createFixtureRepoSource({ settings: { recent: RECENT } });
    await renderApp('/home', repo);
    await screen.findByRole('button', { name: 'Account: admin' });
    const { dialog, search } = await palette(user);
    await waitFor(() => expect(options(dialog)[0]).toBe('Inventory List'));
    expect(within(dialog).getByText('Recent files')).toBeInTheDocument();
    for (const name of ['Show hidden files', 'Show descriptions as tooltips', 'Hide the folder tree', 'Keyboard shortcuts', 'About Helix', 'Language: English']) {
      await user.clear(search);
      await user.type(search, name);
      expect(options(dialog)).toContain(name);
    }
    await user.clear(search);
    await user.type(search, 'show hidden');
    await user.keyboard('{Enter}');
    await waitFor(async () => expect(await repo.getUserSetting('MANTLE_SHOW_HIDDEN_FILES')).toBe('true'));
  });

  it('finds the Mondrian schema cache by name, for administrators only', async () => {
    const user = userEvent.setup();
    await renderApp('/home');
    await screen.findByRole('button', { name: 'Account: admin' });
    const { dialog, search } = await palette(user);
    await user.type(search, 'mondrian');
    await waitFor(() => expect(options(dialog)).toEqual(['Refresh Analysis schema cache']));
  });

  it('does not offer it to other users', async () => {
    const user = userEvent.setup();
    await renderApp('/home', createFixtureRepoSource({ user: 'suzy', administrator: false }));
    await screen.findByRole('button', { name: 'Account: suzy' });
    const { dialog, search } = await palette(user);
    await user.type(search, 'mondrian');
    expect(options(dialog)).toEqual([]);
  });

  it('? opens the sheet listing every shortcut; / focuses the page filter; neither fires while typing', async () => {
    const user = userEvent.setup();
    await renderApp('/files?path=/public/Steel Wheels/Reports');
    await screen.findByRole('grid', { name: 'Files in Reports' });
    const filter = screen.getByPlaceholderText(t('files.filter.placeholder'));

    await user.keyboard('/');
    expect(filter).toHaveFocus();
    await user.keyboard('a/b?');
    expect(filter).toHaveValue('a/b?');
    expect(screen.queryByRole('dialog', { name: 'Keyboard shortcuts' })).not.toBeInTheDocument();

    filter.blur();
    await user.keyboard('?');
    const sheet = await screen.findByRole('dialog', { name: 'Keyboard shortcuts' });
    for (const group of SHORTCUTS) for (const s of group.items) expect(within(sheet).getAllByText(t(s.what)).length).toBeGreaterThan(0);
    await user.click(within(sheet).getByRole('button', { name: 'Close' }));
    await waitFor(() => expect(screen.queryByRole('dialog', { name: 'Keyboard shortcuts' })).not.toBeInTheDocument());
  });
});
