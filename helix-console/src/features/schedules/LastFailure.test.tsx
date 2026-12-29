/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { describe, expect, it } from 'vitest';
import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { renderApp } from '../../test/render-app';
import { createFixtureRepoSource } from '../../api/mock/repo-fixture';
import { createFixtureSchedulerSource, SAMPLE_JOBS, type FixtureJob } from '../../api/mock/scheduler-fixture';
import { parseJobsResponse } from '../../api/scheduler-http';
import { parseFailedOnce } from '../../api/scheduler-cluster';
import { applyLanguage } from '../../i18n';

/* CWBA-504: a schedule whose last run failed, and why, for its owner and administrators. */

const at = (iso: string) => new Date(iso).getTime();
const REASON = 'This data can’t be opened. Its data model “SALES” doesn’t exist, or you don’t have access to it.';
const rowFor = (name: string) =>
  within(screen.getByRole('table', { name: 'Schedules' }))
    .getByRole('rowheader', { name: new RegExp(name) })
    .closest('tr')!;

const failing: FixtureJob[] = SAMPLE_JOBS.map((j) =>
  j.name === 'Inventory daily'
    ? { ...j, lastFailure: { at: at('2026-11-25T06:00:00.000-05:00'), reason: REASON } }
    : j.name === 'Orders refresh'
      ? // pat's: the server leaves the reason out for anyone else who isn't an administrator
        { ...j, lastFailure: { at: at('2026-11-25T18:00:00.000-05:00'), reason: null } }
      : j,
);

const open = (user: string, administrator: boolean, scheduler = createFixtureSchedulerSource({ jobs: failing })) =>
  renderApp('/schedules', createFixtureRepoSource({ user, administrator }), scheduler);

describe('failed last runs (CWBA-504)', () => {
  it('marks a schedule whose last run failed, with the time, and shows why when opened', async () => {
    const user = userEvent.setup();
    await open('admin', true);
    await screen.findByRole('table', { name: 'Schedules' });
    const inventory = rowFor('Inventory daily');
    const mark = within(inventory).getByText(/^Last run failed, /);
    expect(within(rowFor('Top customers weekly')).queryByText(/Last run failed/)).toBeNull();
    await user.click(mark);
    expect(within(inventory).getByText(REASON)).toBeVisible();
  });

  it('says where to look when there is no reason in plain words', async () => {
    const user = userEvent.setup();
    await open('admin', true);
    await screen.findByRole('table', { name: 'Schedules' });
    const orders = rowFor('Orders refresh');
    await user.click(within(orders).getByText(/^Last run failed, /));
    expect(within(orders).getByText(/No reason was given in plain words\. An administrator can look in the server log at /)).toBeVisible();
  });

  it('puts the server’s code in words when the action gave no sentence (CWBA-1023)', async () => {
    const user = userEvent.setup();
    const jobs: FixtureJob[] = SAMPLE_JOBS.map((j) =>
      j.name === 'Orders refresh'
        ? { ...j, lastFailure: { at: at('2026-11-25T18:00:00.000-05:00'), reason: null, reasonCode: 'NOT_FOUND' } }
        : j.name === 'Inventory daily'
          ? { ...j, lastFailure: { at: at('2026-11-25T06:00:00.000-05:00'), reason: null, reasonCode: 'SOMETHING_NEWER' } }
          : j,
    );
    await open('admin', true, createFixtureSchedulerSource({ jobs }));
    await screen.findByRole('table', { name: 'Schedules' });
    const orders = rowFor('Orders refresh');
    await user.click(within(orders).getByText(/^Last run failed, /));
    expect(within(orders).getByText('The schedule’s file isn’t there any more, or has moved.')).toBeVisible();
    const inventory = rowFor('Inventory daily');
    await user.click(within(inventory).getByText(/^Last run failed, /));
    expect(within(inventory).getByText(/The run failed without a reason in plain words\. An administrator can look in the server log at /)).toBeVisible();
    const parsed = parseFailedOnce({ failures: [{ jobId: 'bob\tB\t1', at: 5, reasonCode: 'NOT_ALLOWED' }] });
    expect(parsed[0]!.reasonCode).toBe('NOT_ALLOWED');
  });

  it('says a run on a worker waits for an administrator’s approval (CWDI-532)', async () => {
    const user = userEvent.setup();
    const jobs: FixtureJob[] = SAMPLE_JOBS.map((j) =>
      j.name === 'Orders refresh' ? { ...j, lastFailure: { at: at('2026-11-25T18:00:00.000-05:00'), reason: null, reasonCode: 'APPROVAL_NEEDED' } } : j,
    );
    await open('admin', true, createFixtureSchedulerSource({ jobs }));
    await screen.findByRole('table', { name: 'Schedules' });
    const orders = rowFor('Orders refresh');
    await user.click(within(orders).getByText(/^Last run failed, /));
    expect(within(orders).getByText(/its file needs an administrator’s approval first/)).toBeVisible();
  });

  it("tells someone who isn't the owner or an administrator that only they see why", async () => {
    const user = userEvent.setup();
    await open('suzy', false);
    await screen.findByRole('table', { name: 'Schedules' });
    const orders = rowFor('Orders refresh');
    await user.click(within(orders).getByText(/^Last run failed, /));
    expect(within(orders).getByText('Only the schedule’s owner and administrators see why.')).toBeVisible();
  });

  it('lists one-time schedules that failed, and dismisses one', async () => {
    const user = userEvent.setup();
    const failedOnce = {
      failures: [
        { jobId: 'admin\tMonth end\t9', jobName: 'Month end', owner: 'admin', inputFile: '/public/Sales.sreport', at: at('2026-11-30T23:00:00Z'), reason: REASON },
        { jobId: 'admin\tOnce\t10', jobName: 'Once', owner: 'admin', at: at('2026-11-29T23:00:00Z'), reason: null },
      ],
    };
    await open('admin', true, createFixtureSchedulerSource({ failedOnce }));
    const list = await screen.findByRole('list', { name: 'One-time schedules that failed' });
    const items = within(list).getAllByRole('listitem');
    expect(items).toHaveLength(2);
    expect(items[0]).toHaveTextContent('Month end');
    expect(items[0]).toHaveTextContent(REASON);
    expect(items[1]).toHaveTextContent(/No reason was given in plain words/);
    await user.click(screen.getByRole('button', { name: 'Dismiss Month end' }));
    await waitFor(() => expect(within(screen.getByRole('list', { name: 'One-time schedules that failed' })).getAllByRole('listitem')).toHaveLength(1));
  });

  it('shows no card when nothing failed, or the server has no such list', async () => {
    await open('admin', true, createFixtureSchedulerSource());
    await screen.findByRole('table', { name: 'Schedules' });
    expect(screen.queryByRole('heading', { name: 'One-time schedules that failed' })).toBeNull();
  });

  it('a getJobs without lastFailure, or with a broken one, still lists', () => {
    const base = { jobId: 'admin\tX\t1', jobName: 'X', userName: 'admin', state: 'NORMAL' };
    const [plain, broken, failed] = parseJobsResponse({
      job: [base, { ...base, lastFailure: 'nonsense' }, { ...base, lastFailure: { at: 2000, reason: '' } }],
    });
    expect(plain!.lastFailure).toBeNull();
    expect(broken!.lastFailure).toBeNull();
    expect(failed!.lastFailure).toEqual({ at: new Date(2000), reason: null, reasonCode: null });
    expect(parseFailedOnce({})).toEqual([]);
    expect(parseFailedOnce({ failures: [{ jobId: 'bob\tB\t1', at: 5 }] })).toEqual([
      { jobId: 'bob\tB\t1', name: 'B', owner: '', at: new Date(5), reason: null, reasonCode: null },
    ]);
  });

  it('is in German too', async () => {
    const user = userEvent.setup();
    await applyLanguage('de');
    try {
      await open('admin', true);
      await screen.findByRole('table', { name: 'Zeitpläne' });
      const orders = within(screen.getByRole('table', { name: 'Zeitpläne' }))
        .getByRole('rowheader', { name: /Orders refresh/ })
        .closest('tr')!;
      await user.click(within(orders).getByText(/^Letzter Lauf fehlgeschlagen, /));
      expect(within(orders).getByText(/Serverprotokoll/)).toBeVisible();
    } finally {
      await applyLanguage('en');
    }
  });
});
