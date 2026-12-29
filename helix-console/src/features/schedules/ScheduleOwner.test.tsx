/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { afterEach, describe, expect, it, vi } from 'vitest';
import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { renderApp } from '../../test/render-app';
import { createFixtureRepoSource } from '../../api/mock/repo-fixture';
import { createFixtureSchedulerSource } from '../../api/mock/scheduler-fixture';
import { createFixtureDataSourceSource } from '../../api/mock/datasource-fixture';
import { createFixtureAdminSource, SAMPLE_SSO_USERS } from '../../api/mock/admin-fixture';
import { applyLanguage } from '../../i18n';

vi.mock('../../i18n/server', () => ({ saveServerLocale: async () => {}, fetchServerLocale: async () => null }));

/* CWBA-373: administrators change who schedules run as. */

async function schedules(options: { admin?: boolean; ownersWhoCantWrite?: string[] } = {}) {
  const scheduler = createFixtureSchedulerSource({ ownersWhoCantWrite: options.ownersWhoCantWrite });
  const user = userEvent.setup();
  await renderApp(
    '/schedules',
    createFixtureRepoSource({ administrator: options.admin ?? true }),
    scheduler,
    createFixtureDataSourceSource(),
    createFixtureAdminSource({ sso: SAMPLE_SSO_USERS }),
  );
  const table = await screen.findByRole('table', { name: /Schedules|Zeitpläne/ });
  return { user, scheduler, table };
}

const row = (table: HTMLElement, name: string) => within(table).getByRole('rowheader', { name: new RegExp(name) }).closest('tr')!;

describe('Changing who a schedule runs as (CWBA-373)', () => {
  afterEach(async () => {
    await applyLanguage('en');
  });

  it('hands one schedule to another user from the Schedules page', async () => {
    const { user, scheduler, table } = await schedules();
    const change = screen.getByRole('button', { name: 'Change owner…' });
    expect(change).toHaveAttribute('aria-disabled', 'true');
    await user.click(within(table).getByRole('checkbox', { name: 'Select Top customers weekly' }));
    await user.click(change);

    const dialog = await screen.findByRole('dialog', { name: 'Change the owner of "Top customers weekly"' });
    expect(dialog).toHaveTextContent('It runs as suzy now.');
    // the same owner changes nothing
    expect(within(dialog).getByRole('button', { name: 'Change owner' })).toHaveAttribute('aria-disabled', 'true');
    // SSO users are offered with the local ones
    const options = within(dialog).getAllByRole('option').map((o) => o.textContent);
    expect(options).toEqual(expect.arrayContaining(['admin', 'pat', 'suzy', 'tiffany', 'alice', 'carol']));
    await user.selectOptions(within(dialog).getByLabelText('New owner'), 'tiffany');
    await user.click(within(dialog).getByRole('button', { name: 'Change owner' }));

    expect(await screen.findByText('1 schedule now runs as tiffany')).toBeInTheDocument();
    expect(scheduler.ownerChanges).toEqual([{ jobIds: [expect.stringContaining('Top customers weekly')], owner: 'tiffany' }]);
    await waitFor(() => expect(row(table, 'Top customers weekly')).toHaveTextContent('tiffany'));
  });

  it('hands several at once, and says which stayed as they were and why', async () => {
    const { user, scheduler, table } = await schedules({ ownersWhoCantWrite: ['carol'] });
    await user.click(within(table).getByRole('checkbox', { name: 'Select all the schedules shown' }));
    await user.click(screen.getByRole('button', { name: 'Change owner…' }));
    const dialog = await screen.findByRole('dialog', { name: 'Change the owner of 3 schedules' });
    expect(dialog).toHaveTextContent('They run as admin, pat, suzy now.');
    await user.selectOptions(within(dialog).getByLabelText('New owner'), 'carol');
    await user.click(within(dialog).getByRole('button', { name: 'Change owner' }));
    expect(await screen.findByText(/3 schedules weren't changed: carol can't save output in/)).toBeInTheDocument();
    expect(scheduler.ownerChanges[0]!.jobIds).toHaveLength(3);
  });

  it('offers none of this to someone who isn\'t an administrator', async () => {
    const { user, table } = await schedules({ admin: false });
    expect(screen.queryByRole('button', { name: 'Change owner…' })).not.toBeInTheDocument();
    // The row boxes are there for everyone since CWBA-32 (bulk delete); ticking one offers delete, not Change owner.
    await user.click(within(table).getByRole('checkbox', { name: 'Select Orders refresh' }));
    expect(screen.queryByRole('button', { name: 'Change owner…' })).not.toBeInTheDocument();
    await user.click(within(table).getByRole('button', { name: 'Edit Orders refresh' }));
    const sheet = await screen.findByRole('dialog', { name: 'Edit "Orders refresh"' });
    expect(within(sheet).queryByLabelText('Schedule owner')).not.toBeInTheDocument();
  });

  it("an administrator's edit can hand the schedule over: the update, then the owner change", async () => {
    const { user, scheduler, table } = await schedules();
    await user.click(within(table).getByRole('button', { name: 'Edit Orders refresh' }));
    const sheet = await screen.findByRole('dialog', { name: 'Edit "Orders refresh"' });
    expect(within(sheet).getByLabelText('Schedule owner')).toHaveValue('pat');
    await user.selectOptions(within(sheet).getByLabelText('Schedule owner'), 'alice');
    await user.click(within(sheet).getByRole('button', { name: 'Save changes' }));
    await waitFor(() => expect(scheduler.ownerChanges).toHaveLength(1));
    // the update keeps pat (as the scheduler does); the change takes the updated schedule's id
    expect(scheduler.ownerChanges[0]).toEqual({ jobIds: [expect.stringMatching(/^pat\t/)], owner: 'alice' });
    await waitFor(() => expect(row(table, 'Orders refresh')).toHaveTextContent('alice'));
  });

  it('a new schedule runs as the owner an administrator chooses', async () => {
    const scheduler = createFixtureSchedulerSource({ jobs: [] });
    const user = userEvent.setup();
    await renderApp('/files?path=/public/Steel Wheels/Data Integration', createFixtureRepoSource(), scheduler);
    const grid = await screen.findByRole('grid', { name: 'Files in Data Integration' });
    await user.click(within(grid).getByText('Load orders').closest('[role="row"]')!);
    const schedule = screen.getByRole('button', { name: 'Schedule' });
    await waitFor(() => expect(schedule).toHaveAttribute('aria-disabled', 'false'));
    await user.click(schedule);
    const sheet = await screen.findByRole('dialog', { name: 'New schedule' });
    expect(within(sheet).getByLabelText('Schedule owner')).toHaveValue('admin');
    // The user list loads after the sheet opens.
    await within(sheet).findByRole('option', { name: 'tiffany' });
    await user.selectOptions(within(sheet).getByLabelText('Schedule owner'), 'tiffany');
    await user.click(within(sheet).getByRole('button', { name: 'Create schedule' }));
    await screen.findByText(/Scheduled "Load orders"/);
    const owner = (scheduler.requests.at(-1)!.jobParameters as Array<{ name: string; stringValue: string[] }>).find(
      (p) => p.name === 'ActionAdapterQuartzJob-ActionUser',
    );
    expect(owner?.stringValue).toEqual(['tiffany']);
  });

  it('speaks German', async () => {
    await applyLanguage('de_DE');
    const { user, table } = await schedules();
    await user.click(within(table).getByRole('checkbox', { name: 'Top customers weekly auswählen' }));
    await user.click(screen.getByRole('button', { name: 'Besitzer ändern…' }));
    const dialog = await screen.findByRole('dialog', { name: 'Besitzer von „Top customers weekly“ ändern' });
    expect(dialog).toHaveTextContent('Er läuft derzeit als suzy.');
    expect(within(dialog).getByLabelText('Neuer Besitzer')).toBeInTheDocument();
  });
});
