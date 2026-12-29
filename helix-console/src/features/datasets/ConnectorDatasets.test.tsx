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
import { SHOP_CONNECTOR } from '../../api/mock/connector-connections-fixture';

/* Datasets that read from a connector connection (CWBA-627) and write to one (CWBA-628); the APIs are fakes. */

function sources(replace = false) {
  const dataSources = createFixtureDataSourceSource();
  if (replace) {
    const connectors = dataSources.connectors!.bind(dataSources);
    dataSources.connectors = async () =>
      (await connectors()).map((c) => (c.id === SHOP_CONNECTOR.id ? { ...c, capabilities: [...c.capabilities, 'replace', 'transactions'] } : c));
  }
  return dataSources;
}

const open = (path: string, datasets: FixtureDatasetSource, dataSources = sources()) =>
  renderApp(path, createFixtureRepoSource(), createFixtureSchedulerSource({ jobs: [] }), dataSources, createFixtureAdminSource(), datasets);

async function toFinish(user: ReturnType<typeof userEvent.setup>) {
  await user.click(await screen.findByRole('button', { name: 'Preview data' }));
  await screen.findByRole('region', { name: 'First rows' });
  await user.click(screen.getByRole('button', { name: 'Next' }));
  await user.click(screen.getByRole('button', { name: 'Next' }));
  return screen.findByRole('region', { name: 'Write the rows to a connector table' });
}

describe('Datasets from a connector connection (CWBA-627)', () => {
  it('reads a table of a connection shared with you, its columns shown before the preview', async () => {
    const user = userEvent.setup();
    const datasets = createFixtureDatasetSource();
    await open('/datasets/new', datasets);
    await user.type(await screen.findByLabelText('Name'), 'Shop orders');
    await user.click(await screen.findByRole('radio', { name: 'Connector connection' }));
    await user.selectOptions(screen.getByLabelText('Connection'), 'Shop');
    const table = await screen.findByLabelText('Table');
    await waitFor(() => expect(within(table).getAllByRole('option').map((o) => o.textContent)).toEqual(['Choose a table', 'shop.orders', 'shop.customers']));
    await user.click(screen.getByRole('button', { name: 'Preview data' }));
    expect(screen.getByText('Choose the table to read')).toBeInTheDocument();

    await user.selectOptions(table, 'shop.orders');
    expect(await screen.findByText('4 columns: id, customer, amount, day')).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: 'Preview data' }));
    await screen.findByRole('region', { name: 'First rows' });
    expect(datasets.calls).toContain('pull shop-orders');
    const file = datasets.stored.get('shop-orders')!.definition.source!.file!;
    expect(file.remote).toMatchObject({ nativeConnection: 'Shop', nativeTable: { namespace: ['shop'], name: 'orders' }, lastFile: { name: 'Shop: shop.orders' } });
    expect(file.format).toBe('CSV');
  });

  it('is not offered when no connector connection is shared with you', async () => {
    const datasets = createFixtureDatasetSource();
    const dataSources = sources();
    dataSources.connectorConnections!.shared = async () => [];
    await open('/datasets/new', datasets, dataSources);
    await screen.findByRole('radio', { name: 'REST API' });
    expect(screen.queryByRole('radio', { name: 'Connector connection' })).not.toBeInTheDocument();
  });
});

describe('Writing a dataset to a connector table (CWBA-628)', () => {
  it('saves where the rows are written, appending by default and after each load', async () => {
    const user = userEvent.setup();
    const datasets = createFixtureDatasetSource();
    await open('/datasets/regional-sales', datasets);
    const output = await toFinish(user);
    await user.click(within(output).getByRole('checkbox', { name: 'Write the rows to a connector table' }));
    // Not filled in: nothing can be saved yet.
    expect(screen.getByRole('button', { name: 'Save as draft' })).toBeDisabled();
    expect(within(output).getByText('Enter the table to write to')).toBeInTheDocument();

    await user.selectOptions(within(output).getByLabelText('Connector connection'), 'Shop');
    await user.type(within(output).getByLabelText('Schema'), 'analytics');
    await user.type(within(output).getByLabelText('Table'), 'regional_sales');
    // This connector can't replace in one transaction: only adding is offered.
    expect(within(output).getByRole('radio', { name: /Replace the table's rows/ })).toBeDisabled();
    expect(within(output).getByText(/only adding is offered/)).toBeInTheDocument();
    expect(within(output).getByRole('radio', { name: /Add the rows/ })).toBeChecked();
    expect(within(output).getByRole('checkbox', { name: 'Write after each load, scheduled loads included' })).toBeChecked();

    await user.click(screen.getByRole('button', { name: 'Save as draft' }));
    await waitFor(() =>
      expect(datasets.stored.get('regional-sales')!.definition.connectorOutput).toEqual({
        nativeConnection: 'Shop',
        nativeTable: { namespace: ['analytics'], name: 'regional_sales' },
        mode: 'APPEND',
        afterLoad: true,
      }),
    );
  });

  it('offers REPLACE when the connector replaces in one transaction', async () => {
    const user = userEvent.setup();
    const datasets = createFixtureDatasetSource();
    datasets.stored.get('regional-sales')!.definition.connectorOutput = { nativeConnection: 'Shop', nativeTable: { name: 'copy' }, mode: 'APPEND' };
    await open('/datasets/regional-sales', datasets, sources(true));
    const output = await toFinish(user);
    const replace = within(output).getByRole('radio', { name: /Replace the table's rows/ });
    await waitFor(() => expect(replace).toBeEnabled());
    await user.click(replace);
    await user.click(screen.getByRole('button', { name: 'Save as draft' }));
    await waitFor(() => expect(datasets.stored.get('regional-sales')!.definition.connectorOutput?.mode).toBe('REPLACE'));
  });

  it('stops writing when switched off', async () => {
    const user = userEvent.setup();
    const datasets = createFixtureDatasetSource();
    datasets.stored.get('regional-sales')!.definition.connectorOutput = { nativeConnection: 'Shop', nativeTable: { name: 'copy' }, mode: 'APPEND', afterLoad: true };
    await open('/datasets/regional-sales', datasets);
    const output = await toFinish(user);
    await user.click(within(output).getByRole('checkbox', { name: 'Write the rows to a connector table' }));
    await user.click(screen.getByRole('button', { name: 'Save as draft' }));
    await waitFor(() => expect(datasets.stored.get('regional-sales')!.definition).not.toHaveProperty('connectorOutput'));
  });

  it('writes now from the refresh sheet, and lists the write in the history', async () => {
    const user = userEvent.setup();
    const datasets = createFixtureDatasetSource();
    datasets.stored.get('regional-sales')!.definition.connectorOutput = { nativeConnection: 'Shop', nativeTable: { namespace: ['analytics'], name: 'sales' }, mode: 'APPEND' };
    await open('/datasets', datasets);
    await user.click(await screen.findByRole('button', { name: 'More actions for Regional sales' }));
    await user.click(await screen.findByRole('menuitem', { name: 'Refresh data…' }));
    const sheet = await screen.findByRole('dialog', { name: 'Refresh "Regional sales"' });
    await user.click(await within(sheet).findByRole('button', { name: 'Write to Shop: analytics.sales now' }));
    expect(await screen.findByText('Wrote 2 rows to analytics.sales')).toBeInTheDocument();
    expect(datasets.calls).toContain('write regional-sales');
    const entry = (await within(sheet).findAllByRole('listitem')).find((li) => li.textContent?.includes('Written to the connector table'));
    expect(entry).toHaveTextContent('2 rows');
  });
});
