/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { describe, expect, it } from 'vitest';
import { screen, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { renderApp } from '../../test/render-app';
import { createFixtureRepoSource } from '../../api/mock/repo-fixture';
import { createFixtureSchedulerSource } from '../../api/mock/scheduler-fixture';

const REPORTS = '/files?path=/public/Steel Wheels/Reports';

async function info(title: string) {
  const user = userEvent.setup();
  const grid = await screen.findByRole('grid', { name: 'Files in Reports' });
  await user.click(within(grid).getByText(title).closest('[role="row"]')!);
  await user.click(screen.getByRole('button', { name: 'More actions' }));
  await user.click(await screen.findByRole('menuitem', { name: 'Info' }));
  return { user, sheet: await screen.findByRole('dialog', { name: title }) };
}

describe('Properties: schedules that run the file (CWBA-26, PRP-06)', () => {
  it('lists them with their recurrence, next run and owner', async () => {
    await renderApp(REPORTS);
    const { sheet } = await info('Inventory List');
    const list = await within(sheet).findByRole('list', { name: 'Schedules that run this file' });
    expect(within(list).getByText('Inventory daily')).toBeInTheDocument();
    expect(list).toHaveTextContent(/Every day at 6:00 AM · next .* · admin/);
    expect(within(sheet).getByRole('link', { name: 'Open Schedules' })).toHaveAttribute('href', expect.stringContaining('/schedules'));
  });

  it('says so when none do', async () => {
    await renderApp(REPORTS);
    const { sheet } = await info('Buyer Report');
    expect(await within(sheet).findByText('No schedules run this file.')).toBeInTheDocument();
  });

  it('notes that turning scheduling off leaves existing schedules alone', async () => {
    await renderApp(REPORTS);
    const { user, sheet } = await info('Inventory List');
    await within(sheet).findByRole('list', { name: 'Schedules that run this file' });
    await user.click(within(sheet).getByRole('checkbox', { name: 'Allow scheduling' }));
    expect(within(sheet).getByText(/Turning scheduling off stops new schedules\. The schedule below isn’t changed\./)).toBeInTheDocument();
  });

  it('isn’t shown to users who can’t schedule, and doesn’t ask for their schedules', async () => {
    const scheduler = createFixtureSchedulerSource();
    let asked = 0;
    const list = scheduler.listJobs.bind(scheduler);
    scheduler.listJobs = (signal) => (asked++, list(signal));
    await renderApp(REPORTS, createFixtureRepoSource({ user: 'pat', administrator: false, permissions: { canSchedule: false } }), scheduler);
    const { sheet } = await info('Inventory List');
    await within(sheet).findByRole('checkbox', { name: 'Hidden' });
    expect(within(sheet).queryByRole('heading', { name: 'Schedules that run this file' })).not.toBeInTheDocument();
    expect(asked).toBe(0);
  });
});
