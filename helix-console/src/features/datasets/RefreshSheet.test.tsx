/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { describe, expect, it } from 'vitest';
import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { renderApp } from '../../test/render-app';
import { createFixtureRepoSource } from '../../api/mock/repo-fixture';
import { createFixtureSchedulerSource } from '../../api/mock/scheduler-fixture';
import { createFixtureDataSourceSource } from '../../api/mock/datasource-fixture';
import { createFixtureAdminSource } from '../../api/mock/admin-fixture';
import { createFixtureDatasetSource, type FixtureDatasetSource } from '../../api/mock/dataset-fixture';

const open = async (datasets: FixtureDatasetSource = createFixtureDatasetSource()) => {
  const user = userEvent.setup();
  await renderApp('/datasets', createFixtureRepoSource(), createFixtureSchedulerSource(), createFixtureDataSourceSource(), createFixtureAdminSource(), datasets);
  await user.click(await screen.findByRole('button', { name: 'More actions for Regional sales' }));
  await user.click(await screen.findByRole('menuitem', { name: 'Refresh data…' }));
  const sheet = await screen.findByRole('dialog', { name: 'Refresh "Regional sales"' });
  await within(sheet).findByText('Loaded from Regional sales.csv');
  return { user, datasets, sheet };
};
const csv = (name: string) => new File(['region,month,units,revenue\nEMEA,2026-02-01,7,10\n'], name, { type: 'text/csv' });
const history = (sheet: HTMLElement) => within(sheet).getByRole('list', { name: 'History' });

describe('Refreshing a file dataset', () => {
  it('is offered for file datasets only', async () => {
    await renderApp('/datasets', createFixtureRepoSource(), createFixtureSchedulerSource(), createFixtureDataSourceSource(), createFixtureAdminSource(), createFixtureDatasetSource());
    await screen.findByRole('list', { name: 'Datasets' });
    const user = userEvent.setup();
    await user.click(screen.getByRole('button', { name: 'More actions for Regional sales' }));
    expect(await screen.findByRole('menuitem', { name: 'Refresh data…' })).toBeInTheDocument();
    await user.keyboard('{Escape}');
    await user.click(screen.getByRole('button', { name: 'More actions for Orders' }));
    await screen.findByRole('menuitem', { name: 'Versions' });
    expect(screen.queryByRole('menuitem', { name: 'Refresh data…' })).not.toBeInTheDocument();
  });

  it('adds a file after the dataset\'s files, and records it', async () => {
    const { user, datasets, sheet } = await open();
    expect(within(sheet).getByText('No loads yet.')).toBeInTheDocument();
    expect(within(sheet).getByRole('radio', { name: /Add to the data/ })).toBeChecked();
    await user.upload(within(sheet).getByLabelText('File'), csv('february.csv'));
    await user.click(within(sheet).getByRole('button', { name: 'Load file' }));

    expect(await screen.findByText('Loaded 4 rows into "Regional sales"')).toBeInTheDocument();
    expect(datasets.calls).toContain('refresh regional-sales append february.csv');
    expect(await within(sheet).findByText('Regional sales.csv and 1 file added after it')).toBeInTheDocument();
    const entries = within(history(sheet)).getAllByRole('listitem');
    expect(entries[0]).toHaveTextContent('Added');
    expect(entries[0]).toHaveTextContent('february.csv');
    expect(entries[0]).toHaveTextContent('by admin · 4 rows');
    expect(within(sheet).getByLabelText('File', { exact: true })).toHaveValue('');
    expect(within(sheet).getByRole('button', { name: 'Load file' })).toBeDisabled();
  });

  it('replaces the dataset\'s files with a new one', async () => {
    const { user, datasets, sheet } = await open();
    await user.click(within(sheet).getByRole('radio', { name: /Replace the data/ }));
    await user.upload(within(sheet).getByLabelText('File'), csv('march.csv'));
    await user.click(within(sheet).getByRole('button', { name: 'Load file' }));
    expect(await within(sheet).findByText('Loaded from march.csv')).toBeInTheDocument();
    expect(datasets.calls).toContain('refresh regional-sales replace march.csv');
    expect(within(history(sheet)).getAllByRole('listitem')[0]).toHaveTextContent('Replaced');
  });

  it('lists every difference when the file\'s columns don\'t match, and loads nothing', async () => {
    const { user, datasets, sheet } = await open();
    await user.upload(within(sheet).getByLabelText('File'), csv('february-bad.csv'));
    await user.click(within(sheet).getByRole('button', { name: 'Load file' }));
    const alert = await within(sheet).findByRole('alert');
    expect(alert).toHaveTextContent('The file doesn\'t match the dataset:');
    expect(within(alert).getAllByRole('listitem').map((i) => i.textContent)).toEqual(['column "region" is missing', 'column "area" isn\'t one of the dataset\'s']);
    expect(datasets.calls.some((c) => c.startsWith('refresh'))).toBe(false);
  });

  it('says nothing changed when a value doesn\'t fit, and shows the failed load', async () => {
    const { user, sheet } = await open();
    await user.upload(within(sheet).getByLabelText('File'), csv('february-misfit.csv'));
    await user.click(within(sheet).getByRole('button', { name: 'Load file' }));
    expect(await within(sheet).findByRole('alert')).toHaveTextContent('Nothing was changed: 1 value(s) don\'t fit their column\'s type');
    const entry = (await within(sheet).findAllByRole('listitem')).find((li) => li.textContent?.includes('Failed'));
    expect(entry).toHaveTextContent('Added: Failed');
    expect(entry).toHaveTextContent('"twelve"');
    expect(within(sheet).getByText('Loaded from Regional sales.csv')).toBeInTheDocument();
  });

  it('loads the dataset\'s files again', async () => {
    const { user, datasets, sheet } = await open();
    await user.click(within(sheet).getByRole('button', { name: 'Load the files again' }));
    await waitFor(() => expect(within(history(sheet)).getAllByRole('listitem')[0]).toHaveTextContent('Loaded'));
    expect(datasets.calls).toContain('start load regional-sales');
  });

  it('schedules the reload with a seven-field cron, shows it, and stops it', async () => {
    const { user, datasets, sheet } = await open();
    expect(within(sheet).getByText('Not scheduled.')).toBeInTheDocument();
    await user.click(within(sheet).getByRole('button', { name: 'Schedule…' }));
    // Only what a cron expression can say: no start or end dates.
    expect(within(sheet).queryByRole('radio', { name: 'Once' })).not.toBeInTheDocument();
    expect(within(sheet).queryByLabelText('Ending')).not.toBeInTheDocument();
    await user.click(within(sheet).getByRole('radio', { name: 'Weekly' }));
    const at = within(sheet).getByLabelText('At');
    await user.clear(at);
    await user.type(at, '07:30');
    await user.click(within(sheet).getByRole('button', { name: 'Save schedule' }));

    expect(await within(sheet).findByText(/^Scheduled: Weekdays at 7:30 AM\. Next/)).toBeInTheDocument();
    expect(datasets.calls).toContain('schedule regional-sales 0 30 7 ? * 2-6 *');

    await user.click(within(sheet).getByRole('button', { name: 'Change schedule' }));
    expect(within(sheet).getByRole('radio', { name: 'Weekly' })).toBeChecked();
    expect(within(sheet).getByLabelText('At')).toHaveValue('07:30');
    await user.click(within(sheet).getByRole('button', { name: 'Cancel' }));

    await user.click(within(sheet).getByRole('button', { name: 'Stop scheduling' }));
    expect(await within(sheet).findByText('Not scheduled.')).toBeInTheDocument();
    expect(datasets.calls).toContain('unschedule regional-sales');
  });

  it('says when the schedule is paused on the Schedules page', async () => {
    const datasets = createFixtureDatasetSource();
    datasets.schedules.set('regional-sales', { cron: '0 0 6 * * ? *', state: 'PAUSED', nextRun: '2026-11-30T06:00:00Z' });
    const { sheet } = await open(datasets);
    expect(await within(sheet).findByText('Scheduled: Every day at 6:00 AM')).toBeInTheDocument();
    expect(within(sheet).getByText('Paused on the Schedules page.')).toBeInTheDocument();
  });

  it('asks for a first load before refreshing or scheduling', async () => {
    const datasets = createFixtureDatasetSource();
    const s = datasets.stored.get('regional-sales')!;
    delete s.definition.source!.file!.stagingTable;
    const { sheet } = await open(datasets);
    expect(within(sheet).getByText('Load the dataset once from its editor before refreshing it.')).toBeInTheDocument();
    expect(within(sheet).queryByRole('button', { name: 'Load file' })).not.toBeInTheDocument();
    expect(within(sheet).getByRole('button', { name: 'Schedule…' })).toBeDisabled();
  });
});
