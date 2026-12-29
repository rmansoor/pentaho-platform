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
import { DatasetError, type LineageReport } from '../../api/datasets';

/** Opens a dataset row's More menu and picks an action (CWBA-785 D2). */
async function rowAction(user: ReturnType<typeof userEvent.setup>, name: string, action: string) {
  await user.click(await screen.findByRole('button', { name: `More actions for ${name}` }));
  await user.click(await screen.findByRole('menuitem', { name: action }));
}

const open = (path: string, datasets: FixtureDatasetSource) =>
  renderApp(path, createFixtureRepoSource(), createFixtureSchedulerSource({ jobs: [] }), createFixtureDataSourceSource(), createFixtureAdminSource(), datasets);

const REPORTS: LineageReport[] = [
  { path: '/public/Sales/Board.xdash', title: 'Board', type: 'xdash', via: '/public/Sales/By country.xanalyzer' },
  { path: '/public/Sales/By country.xanalyzer', title: 'By country', type: 'xanalyzer' },
  { path: '/public/Sales/Status report.prpti', title: 'Status report', type: 'prpti' },
];

describe('Dataset lineage (CWBA-80)', () => {
  it('shows what feeds a dataset and the reports that use it, and scans again on demand', async () => {
    const user = userEvent.setup();
    const datasets = createFixtureDatasetSource();
    datasets.versionsOf.set('orders', []);
    datasets.reportsUsing.set('orders', REPORTS);
    await open('/datasets', datasets);
    await screen.findByRole('list', { name: 'Datasets' });

    await rowAction(user, 'Orders', 'Lineage');
    const sheet = await screen.findByRole('dialog', { name: 'Lineage of Orders' });
    expect(await within(sheet).findByText('SampleData')).toBeInTheDocument();
    const list = within(sheet).getByRole('list', { name: 'Reports that use it' });
    expect(within(list).getAllByRole('listitem').map((i) => i.textContent)).toEqual([
      expect.stringMatching(/^Board.*Dashboard.*Shows By country\.xanalyzer, which uses this dataset/),
      expect.stringMatching(/^By country.*Analysis \(classic\).*\/public\/Sales/),
      expect.stringMatching(/^Status report.*Report/),
    ]);
    expect(sheet).toHaveTextContent('they are scanned every night');

    await user.click(within(sheet).getByRole('button', { name: 'Scan now' }));
    await waitFor(() => expect(datasets.calls).toContain('lineage scan orders'));
  });

  it('lists the reports that use a dataset before deleting it, and deletes once confirmed', async () => {
    const user = userEvent.setup();
    const datasets = createFixtureDatasetSource();
    datasets.reportsUsing.set('orders', REPORTS);
    await open('/datasets', datasets);
    await screen.findByRole('list', { name: 'Datasets' });

    await rowAction(user, 'Orders', 'Delete…');
    const dialog = await screen.findByRole('dialog', { name: /Orders/ });
    await user.click(within(dialog).getByRole('button', { name: 'Delete' }));
    expect(await within(dialog).findByText('3 reports use this dataset and stop working when it is deleted.')).toBeInTheDocument();
    expect(within(within(dialog).getByRole('list', { name: 'Reports that use it' })).getAllByRole('listitem')).toHaveLength(3);
    expect(datasets.stored.has('orders')).toBe(true);

    await user.click(within(dialog).getByRole('button', { name: 'Delete anyway' }));
    await waitFor(() => expect(datasets.calls).toContain('delete orders (confirmed)'));
    expect(datasets.stored.has('orders')).toBe(false);
  });

  it('names the reports a change breaks before publishing it', async () => {
    const user = userEvent.setup();
    const datasets = createFixtureDatasetSource();
    datasets.nextImpact = {
      removed: ['[Country].[Country]'],
      affected: [
        { path: '/public/Sales/By country.xanalyzer', title: 'By country', type: 'xanalyzer', missing: ['[Country].[Country]'] },
        { path: '/public/Sales/Board.xdash', title: 'Board', type: 'xdash', via: '/public/Sales/By country.xanalyzer', missing: ['[Country].[Country]'] },
      ],
      hidden: 0,
    };
    const orders = datasets.stored.get('orders')!;
    orders.definition = { ...orders.definition, legacy: { domainId: 'orders.xmi', modelId: 'MODEL_1', catalogName: 'Orders' } };
    await open('/datasets/orders', datasets);
    await user.click(await screen.findByRole('button', { name: 'Preview data' }));
    await screen.findByRole('region', { name: 'First rows' });
    await user.click(screen.getByRole('button', { name: 'Next' }));
    await user.click(screen.getByRole('button', { name: 'Next' }));
    await user.click(screen.getByRole('button', { name: 'Publish' }));

    const dialog = await screen.findByRole('dialog', { name: 'Publishing this breaks 2 reports' });
    expect(within(dialog).getAllByRole('listitem')[0]).toHaveTextContent('Loses: [Country].[Country]');
    expect(datasets.calls).toContain('impact orders');
    expect(datasets.calls.some((c) => c.startsWith('publish'))).toBe(false);

    await user.click(within(dialog).getByRole('button', { name: 'Publish anyway' }));
    await waitFor(() => expect(datasets.calls.some((c) => c.startsWith('publish orders'))).toBe(true));
  });

  it('asks before publishing when it cannot tell which reports a change breaks (CWBA-1003)', async () => {
    // the check failing used to publish at once, as if nothing broke
    const user = userEvent.setup();
    const datasets = createFixtureDatasetSource();
    datasets.impact = async (id) => {
      datasets.calls.push(`impact ${id}`);
      throw new DatasetError(422, 'validation-failed', 'source.file.stagedColumns are not recorded');
    };
    const orders = datasets.stored.get('orders')!;
    orders.definition = { ...orders.definition, legacy: { domainId: 'orders.xmi', modelId: 'MODEL_1', catalogName: 'Orders' } };
    await open('/datasets/orders', datasets);
    await user.click(await screen.findByRole('button', { name: 'Preview data' }));
    await screen.findByRole('region', { name: 'First rows' });
    await user.click(screen.getByRole('button', { name: 'Next' }));
    await user.click(screen.getByRole('button', { name: 'Next' }));
    await user.click(screen.getByRole('button', { name: 'Publish' }));

    const dialog = await screen.findByRole('dialog', { name: "Couldn't check which reports this breaks" });
    expect(dialog).toHaveTextContent('source.file.stagedColumns are not recorded');
    expect(datasets.calls).toContain('impact orders');
    expect(datasets.calls.some((c) => c.startsWith('publish'))).toBe(false);

    await user.click(within(dialog).getByRole('button', { name: 'Cancel' }));
    await waitFor(() => expect(screen.queryByRole('dialog', { name: "Couldn't check which reports this breaks" })).toBeNull());
    expect(datasets.calls.some((c) => c.startsWith('publish'))).toBe(false);

    await user.click(screen.getByRole('button', { name: 'Publish' }));
    const again = await screen.findByRole('dialog', { name: "Couldn't check which reports this breaks" });
    await user.click(within(again).getByRole('button', { name: 'Publish anyway' }));
    await waitFor(() => expect(datasets.calls.some((c) => c.startsWith('publish orders'))).toBe(true));
  });

  it('shows models made independent in Studio Models, and gives them back to the dataset once confirmed (CWBA-348)', async () => {
    const user = userEvent.setup();
    const datasets = createFixtureDatasetSource();
    datasets.versionsOf.set('orders', []);
    const orders = datasets.stored.get('orders')!;
    orders.definition = {
      ...orders.definition,
      legacy: { domainId: 'orders.xmi', modelId: 'MODEL_1', catalogName: 'Orders', catalogDetached: { at: '2026-12-11T10:00:00Z', by: 'suzy' } },
    };
    await open('/datasets', datasets);
    const list = await screen.findByRole('list', { name: 'Datasets' });
    const tag = within(list).getByText('Independent model');
    expect(tag).toHaveAttribute('title', 'Made independent in Models: publishing no longer replaces the model for analyses');

    await rowAction(user, 'Orders', 'Lineage');
    const sheet = await screen.findByRole('dialog', { name: 'Lineage of Orders' });
    expect(await within(sheet).findByText(/^Model for analyses Orders, since .*\(suzy\)$/)).toBeInTheDocument();
    expect(within(sheet).queryByText(/^Model for reports/)).toBeNull();

    await user.click(within(sheet).getByRole('button', { name: 'Give back to the dataset' }));
    expect(datasets.calls).not.toContain('reattach orders catalog');
    expect(sheet).toHaveTextContent('The next publish replaces this model');
    await user.click(within(sheet).getByRole('button', { name: 'Give back' }));
    await waitFor(() => expect(datasets.calls).toContain('reattach orders catalog'));
    expect(datasets.stored.get('orders')!.definition.legacy?.catalogDetached).toBeUndefined();
    await waitFor(() => expect(within(list).queryByText('Independent model')).toBeNull());
  });
});
