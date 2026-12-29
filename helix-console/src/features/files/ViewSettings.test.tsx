/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { afterEach, describe, expect, it, vi } from 'vitest';
import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { renderApp } from '../../test/render-app';
import { createFixtureRepoSource } from '../../api/mock/repo-fixture';
import { httpRepoSource } from '../../api/repo';

const REPORTS = '/files?path=/public/Steel Wheels/Reports';

const grid = () => screen.getByRole('grid', { name: 'Files in Reports' });
const names = () =>
  within(grid())
    .getAllByRole('row')
    .slice(1)
    .map((r) => within(within(r).getAllByRole('gridcell')[0]!).getByTitle(/./).textContent);

// The View menu's settings are checkbox items (CWBA-170); choosing one keeps the menu open, Escape closes it.
async function chooseView(user: ReturnType<typeof userEvent.setup>, item: string, checked: boolean) {
  await user.click(screen.getByRole('button', { name: 'View' }));
  const box = screen.getByRole('menuitemcheckbox', { name: item });
  expect(box).toHaveAttribute('aria-checked', String(!checked));
  await user.click(box);
  await waitFor(() => expect(screen.getByRole('menuitemcheckbox', { name: item })).toHaveAttribute('aria-checked', String(checked)));
  await user.keyboard('{Escape}');
}

afterEach(() => vi.restoreAllMocks());

describe('View settings', () => {
  it('shows hidden files when asked, marks them, and saves the choice under the GWT key', async () => {
    const user = userEvent.setup();
    const source = createFixtureRepoSource();
    await renderApp(REPORTS, source);
    await screen.findByRole('grid', { name: 'Files in Reports' });
    expect(names()).not.toContain('Region lookup');

    await chooseView(user, 'Hidden files', true);
    await waitFor(() => expect(names()).toContain('Region lookup'));
    const row = within(grid()).getByTitle('Region lookup').closest('[role="row"]') as HTMLElement;
    expect(within(row).getByText('Hidden')).toBeInTheDocument();
    await waitFor(async () => expect(await source.getUserSetting('MANTLE_SHOW_HIDDEN_FILES')).toBe('true'));

    await chooseView(user, 'Hidden files', false);
    await waitFor(() => expect(names()).not.toContain('Region lookup'));
    expect(await source.getUserSetting('MANTLE_SHOW_HIDDEN_FILES')).toBe('false');
  });

  it('starts from what the user chose in the GWT console', async () => {
    const source = createFixtureRepoSource({
      settings: { MANTLE_SHOW_HIDDEN_FILES: 'true', MANTLE_SHOW_DESCRIPTIONS_FOR_TOOLTIPS: 'true', MANTLE_SHOW_NAVIGATOR: 'false' },
    });
    await renderApp(REPORTS, source);
    await screen.findByRole('grid', { name: 'Files in Reports' });

    await waitFor(() => expect(names()).toContain('Region lookup'));
    expect(within(grid()).getByText('Buyer Report')).toHaveAttribute('title', 'Orders by buyer and quarter');
    expect(screen.queryByRole('tree')).not.toBeInTheDocument();
  });

  it('uses descriptions as tooltips only when chosen', async () => {
    const user = userEvent.setup();
    await renderApp(REPORTS);
    await screen.findByRole('grid', { name: 'Files in Reports' });
    expect(within(grid()).getByText('Buyer Report')).toHaveAttribute('title', 'Buyer Report');

    await chooseView(user, 'Descriptions as tooltips', true);
    await waitFor(() => expect(within(grid()).getByText('Buyer Report')).toHaveAttribute('title', 'Orders by buyer and quarter'));
    // Items without a description keep their title.
    expect(within(grid()).getByText('Income Statement')).toHaveAttribute('title', 'Income Statement');
  });

  it('hides and shows the folder tree', async () => {
    const user = userEvent.setup();
    const source = createFixtureRepoSource();
    await renderApp(REPORTS, source);
    await screen.findByRole('grid', { name: 'Files in Reports' });
    expect(screen.getByRole('tree')).toBeInTheDocument();

    await chooseView(user, 'Folder tree', false);
    await waitFor(() => expect(screen.queryByRole('tree')).not.toBeInTheDocument());
    expect(await source.getUserSetting('MANTLE_SHOW_NAVIGATOR')).toBe('false');

    await chooseView(user, 'Folder tree', true);
    expect(await screen.findByRole('tree')).toBeInTheDocument();
  });

  it('puts the setting back if the server does not save it', async () => {
    const user = userEvent.setup();
    const source = createFixtureRepoSource();
    source.setUserSetting = async () => {
      throw new Error('500');
    };
    await renderApp(REPORTS, source);
    await screen.findByRole('grid', { name: 'Files in Reports' });

    await user.click(screen.getByRole('button', { name: 'View' }));
    await user.click(screen.getByRole('menuitemcheckbox', { name: 'Folder tree' }));
    await user.keyboard('{Escape}');
    await waitFor(() => expect(screen.getByRole('tree')).toBeInTheDocument());
    await user.click(screen.getByRole('button', { name: 'View' }));
    await waitFor(() => expect(screen.getByRole('menuitemcheckbox', { name: 'Folder tree' })).toHaveAttribute('aria-checked', 'true'));
  });

  it('asks the server for hidden items only when they are shown', async () => {
    const urls: string[] = [];
    vi.spyOn(globalThis, 'fetch').mockImplementation(async (input) => {
      urls.push(String(input));
      return new Response(JSON.stringify({ file: { id: 'r', name: '', path: '/', folder: true } }), { status: 200, headers: { 'Content-Type': 'application/json' } });
    });
    await httpRepoSource.listFolder('/public');
    await httpRepoSource.listFolder('/public', undefined, { showHidden: true });
    expect(urls[0]).toContain('showHidden=false');
    expect(urls[1]).toContain('showHidden=true');
  });
});
