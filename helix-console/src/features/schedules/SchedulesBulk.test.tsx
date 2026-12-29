/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { describe, expect, it } from 'vitest';
import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { renderApp } from '../../test/render-app';
import { createFixtureRepoSource } from '../../api/mock/repo-fixture';
import { createFixtureSchedulerSource } from '../../api/mock/scheduler-fixture';
import { ApiError } from '../../api/http';

const open = (scheduler = createFixtureSchedulerSource(), repo = createFixtureRepoSource()) => renderApp('/schedules', repo, scheduler);
const rows = () => within(screen.getByRole('table')).getAllByRole('row').slice(1).map((r) => r.textContent ?? '');

describe('Schedules: next-run filter and bulk delete (CWBA-32)', () => {
  it('filters by next run date; a paused schedule has no next run', async () => {
    const user = userEvent.setup();
    await open();
    await screen.findByRole('table');
    expect(rows()).toHaveLength(3);
    await user.type(screen.getByLabelText('Next run from'), '2026-11-26');
    await waitFor(() => expect(rows()).toEqual([expect.stringContaining('Inventory daily')]));
    await user.type(screen.getByLabelText('Next run until'), '2026-11-25');
    expect(await screen.findByText(/No schedules match/i)).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: 'Any date' }));
    await waitFor(() => expect(rows()).toHaveLength(3));
  });

  it('deletes the ticked schedules after asking, naming how many', async () => {
    const user = userEvent.setup();
    const scheduler = createFixtureSchedulerSource();
    await open(scheduler, createFixtureRepoSource({ administrator: false }));
    await screen.findByRole('table');
    await user.click(screen.getByRole('checkbox', { name: 'Select Inventory daily' }));
    await user.click(screen.getByRole('checkbox', { name: 'Select Orders refresh' }));
    await user.click(screen.getByRole('button', { name: 'Delete 2 schedules' }));
    const ask = screen.getByRole('dialog', { name: 'Delete 2 schedules?' });
    // In the table's order: soonest next run first.
    expect(ask).toHaveTextContent('Orders refresh, Inventory daily');
    await user.click(within(ask).getByRole('button', { name: 'Delete 2 schedules' }));
    expect(await screen.findByText('Deleted 2 schedules')).toBeInTheDocument();
    expect((await scheduler.listJobs()).map((j) => j.name)).toEqual(['Top customers weekly']);
    await waitFor(() => expect(screen.queryByRole('dialog', { name: /Delete/ })).not.toBeInTheDocument());
    // Non-administrators get the boxes for this, but not Change owner.
    expect(screen.queryByRole('button', { name: 'Change owner…' })).not.toBeInTheDocument();
  });

  it('says which schedules couldn’t be deleted, and deletes the rest', async () => {
    const user = userEvent.setup();
    const scheduler = createFixtureSchedulerSource();
    const remove = scheduler.removeJob.bind(scheduler);
    scheduler.removeJob = (id) => (id.includes('Orders refresh') ? Promise.reject(new ApiError(403, id, 'Only its owner can delete this schedule')) : remove(id));
    await open(scheduler);
    await screen.findByRole('table');
    await user.click(screen.getByRole('checkbox', { name: 'Select all the schedules shown' }));
    await user.click(screen.getByRole('button', { name: 'Delete 3 schedules' }));
    await user.click(within(screen.getByRole('dialog', { name: 'Delete 3 schedules?' })).getByRole('button', { name: 'Delete 3 schedules' }));
    const report = await screen.findByRole('dialog', { name: '1 schedule couldn’t be deleted' });
    expect(within(report).getByRole('list', { name: 'Schedules that couldn’t be deleted' })).toHaveTextContent('Orders refresh: Only its owner can delete this schedule');
    expect(screen.getByText('Deleted 2 schedules')).toBeInTheDocument();
    await user.click(within(report).getByRole('button', { name: 'Close' }));
    await waitFor(() => expect(rows()).toEqual([expect.stringContaining('Orders refresh')]));
    // The one that failed stays ticked, to try again.
    expect(screen.getByRole('checkbox', { name: 'Select Orders refresh' })).toBeChecked();
  });
});
