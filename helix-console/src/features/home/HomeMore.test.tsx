/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { describe, expect, it, vi } from 'vitest';
import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { renderApp } from '../../test/render-app';
import { createFixtureRepoSource } from '../../api/mock/repo-fixture';
import { createFixtureSchedulerSource } from '../../api/mock/scheduler-fixture';
import { parsePickList } from '../../api/pick-lists';
import { ApiError } from '../../api/http';

const INV = '/public/Steel Wheels/Reports/Inventory List.prpt';
const settings = {
  favorites: JSON.stringify([
    { fullPath: '/public/Steel Wheels/Reports/Buyer Report.prpt', title: 'Buyer Report', lastUse: 0 },
    { fullPath: '/public/Steel Wheels/Dashboards', title: 'Dashboards', lastUse: 0 },
  ]),
  recent: JSON.stringify([
    { fullPath: INV, title: 'Inventory List', lastUse: 2 },
    { fullPath: '/public/Gone/Deleted report.prpt', title: 'Deleted report', lastUse: 1 },
  ]),
};
const generated: Record<string, Array<[string, string]>> = {
  [INV]: [1, 2, 3, 4, 5, 6].map((d) => [`/home/admin/Inventory ${d}.pdf`, `2026-12-0${d}T08:00:00Z`] as [string, string]),
};
const names = (list: HTMLElement) => within(list).getAllByRole('listitem').map((li) => li.querySelector('.font-semibold')?.textContent);

describe('Home (CWBA-22)', () => {
  it('offers the New menu’s actions as Create cards', async () => {
    const user = userEvent.setup();
    await renderApp('/home');
    const create = await screen.findByRole('region', { name: 'Create' });
    await user.click(within(create).getByRole('button', { name: 'New folder' }));
    expect(await screen.findByRole('dialog', { name: 'New folder' })).toBeInTheDocument();
  });

  it('hides recent files that are gone, and removes one from the row menu', async () => {
    const user = userEvent.setup();
    const repo = createFixtureRepoSource({ settings });
    await renderApp('/home', repo);
    const recent = await screen.findByRole('list', { name: 'Recent' });
    await waitFor(() => expect(names(recent)).toEqual(['Inventory List']));

    await user.click(within(recent).getByRole('button', { name: 'More for Inventory List' }));
    expect(screen.getByRole('menuitem', { name: 'Show in folder' })).toBeInTheDocument();
    expect(screen.getByRole('menuitem', { name: 'Add to favorites' })).toBeInTheDocument();
    await user.click(screen.getByRole('menuitem', { name: 'Remove from Recent' }));
    expect(await screen.findByText('Files you open appear here.')).toBeInTheDocument();
    await waitFor(async () => expect(parsePickList(await repo.getUserSetting('recent')).map((r) => r.title)).toEqual(['Deleted report']));
  });

  it('keeps a recent file listed when looking it up fails for another reason (a 500, a timeout)', async () => {
    const repo = createFixtureRepoSource({
      settings: { recent: JSON.stringify([...JSON.parse(settings.recent), { fullPath: '/public/Flaky/Report.prpt', title: 'Flaky report', lastUse: 0 }]) },
    });
    const getItem = repo.getItem.bind(repo);
    repo.getItem = (path, signal) => (path.startsWith('/public/Flaky/') ? Promise.reject(new ApiError(500, path, 'Server error')) : getItem(path, signal));
    await renderApp('/home', repo);
    const recent = await screen.findByRole('list', { name: 'Recent' });
    // Named by file, not by the stored title (CWBA-1024).
    await waitFor(() => expect(names(recent)).toEqual(['Inventory List', 'Report']));
  });

  it('saves nothing when a favorite can’t move further', async () => {
    const user = userEvent.setup();
    const repo = createFixtureRepoSource({ settings });
    const saves: string[] = [];
    const set = repo.setUserSetting.bind(repo);
    repo.setUserSetting = (key, value) => {
      saves.push(key);
      return set(key, value);
    };
    await renderApp('/home', repo);
    const favorites = await screen.findByRole('list', { name: 'Favorites' });
    within(favorites).getByTitle('Open Buyer Report').focus();
    await user.keyboard('{Alt>}{Shift>}{ArrowUp}{/Shift}{/Alt}');
    expect(saves.filter((k) => k === 'favorites')).toEqual([]);
    expect(names(favorites)).toEqual(['Buyer Report', 'Dashboards']);
  });

  it('reorders favorites from the keyboard and the row menu, and saves the order', async () => {
    const user = userEvent.setup();
    const repo = createFixtureRepoSource({ settings });
    await renderApp('/home', repo);
    const favorites = await screen.findByRole('list', { name: 'Favorites' });
    within(favorites).getByTitle('Open Buyer Report').focus();
    await user.keyboard('{Alt>}{Shift>}{ArrowDown}{/Shift}{/Alt}');
    await waitFor(() => expect(names(favorites)).toEqual(['Dashboards', 'Buyer Report']));
    await waitFor(async () => expect(parsePickList(await repo.getUserSetting('favorites')).map((r) => r.title)).toEqual(['Dashboards', 'Buyer Report']));

    await user.click(within(favorites).getByRole('button', { name: 'More for Buyer Report' }));
    await user.click(screen.getByRole('menuitem', { name: 'Move up' }));
    await waitFor(() => expect(names(favorites)).toEqual(['Buyer Report', 'Dashboards']));
  });

  it('lists the latest 5 scheduled outputs, newest first, for users who can schedule', async () => {
    await renderApp('/home', createFixtureRepoSource({ settings, generated }));
    const output = await screen.findByRole('list', { name: 'Latest scheduled output' });
    await waitFor(() => expect(names(output)).toEqual(['Inventory 6', 'Inventory 5', 'Inventory 4', 'Inventory 3', 'Inventory 2']));
  });

  it('shows no scheduled output to users who can’t schedule', async () => {
    const scheduler = createFixtureSchedulerSource();
    const listJobs = vi.spyOn(scheduler, 'listJobs');
    await renderApp('/home', createFixtureRepoSource({ settings, generated, permissions: { canSchedule: false } }), scheduler);
    await screen.findByRole('list', { name: 'Favorites' });
    expect(screen.queryByRole('heading', { name: 'Latest scheduled output' })).not.toBeInTheDocument();
    expect(listJobs).not.toHaveBeenCalled(); // the server would refuse it
  });
});
