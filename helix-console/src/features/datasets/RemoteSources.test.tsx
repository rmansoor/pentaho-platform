/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { describe, expect, it } from 'vitest';
import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { renderApp, adminPageLink } from '../../test/render-app';
import { createFixtureRepoSource } from '../../api/mock/repo-fixture';
import { createFixtureSchedulerSource } from '../../api/mock/scheduler-fixture';
import { createFixtureDataSourceSource } from '../../api/mock/datasource-fixture';
import { createFixtureAdminSource } from '../../api/mock/admin-fixture';
import { createFixtureDatasetSource, type FixtureDatasetSource } from '../../api/mock/dataset-fixture';

const open = (path: string, datasets: FixtureDatasetSource) =>
  renderApp(path, createFixtureRepoSource(), createFixtureSchedulerSource({ jobs: [] }), createFixtureDataSourceSource(), createFixtureAdminSource(), datasets);

async function newFileDataset(datasets: FixtureDatasetSource) {
  const user = userEvent.setup();
  await open('/datasets/new', datasets);
  await user.type(await screen.findByLabelText('Name'), 'Daily orders');
  return user;
}

describe('Files from cloud storage and REST APIs (CWBA-77)', () => {
  it('reads the newest file matching a pattern in a cloud folder', async () => {
    const datasets = createFixtureDatasetSource();
    datasets.lake.set('Sales lake/sales/daily', [
      { name: 'orders-2026-12-01.csv', modified: '2026-12-01T06:00:00Z', size: 10, text: '' },
      { name: 'orders-2026-12-02.csv', modified: '2026-12-02T06:00:00Z', size: 12, text: '' },
      { name: 'notes.csv', modified: '2026-12-03T06:00:00Z', size: 5, text: '' },
    ]);
    const user = await newFileDataset(datasets);
    await user.click(screen.getByRole('radio', { name: 'Cloud storage' }));
    await user.selectOptions(await screen.findByLabelText('Storage connection'), 'Sales lake');
    await user.type(screen.getByLabelText('Folder'), 'sales/daily');
    await user.type(screen.getByLabelText('File names'), 'orders-*.csv');
    await user.click(screen.getByRole('checkbox', { name: 'Scheduled reloads load only when a newer file has arrived' }));
    expect(await screen.findByText('2 files match; the newest is read: orders-2026-12-02.csv')).toBeInTheDocument();

    await user.click(screen.getByRole('button', { name: 'Preview data' }));
    await screen.findByRole('region', { name: 'First rows' });
    expect(datasets.calls).toContain('pull daily-orders');
    const file = datasets.stored.get('daily-orders')!.definition.source!.file!;
    expect(file.remote).toMatchObject({ connection: 'Sales lake', folder: 'sales/daily', pattern: 'orders-*.csv', onlyNew: true, lastFile: { name: 'orders-2026-12-02.csv' } });
    expect(file.originalName).toBe('orders-2026-12-02.csv');
  });

  it('reads what a REST API answers through a named connection, its rows where the JSON path says', async () => {
    const datasets = createFixtureDatasetSource();
    datasets.apiConnectionsSaved = [{ name: 'shop', baseUrl: 'https://shop.example/api', headers: { Authorization: 'Bearer s3cr3t' } }];
    datasets.apiAnswers.set('shop /v1/orders', '{"data":{"orders":[]}}');
    const user = await newFileDataset(datasets);
    await user.click(screen.getByRole('radio', { name: 'REST API' }));
    await user.selectOptions(await screen.findByLabelText('API connection'), 'shop');
    expect(screen.getByText('https://shop.example/api')).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: 'Preview data' }));
    expect(await screen.findByText('Enter a path under the connection’s address, such as /v1/orders')).toBeInTheDocument();
    await user.type(screen.getByLabelText('Path'), '/v1/orders');
    await user.type(screen.getByLabelText('Rows'), 'data.orders[[*]');
    await user.click(screen.getByRole('button', { name: 'Preview data' }));
    await waitFor(() => expect(datasets.calls).toContain('pull daily-orders'));
    const file = datasets.stored.get('daily-orders')!.definition.source!.file!;
    expect(file.remote).toMatchObject({ apiConnection: 'shop', url: '/v1/orders' });
    expect(file.jsonPath).toBe('data.orders[*]');
    expect(JSON.stringify(datasets.stored.get('daily-orders')!.definition)).not.toContain('s3cr3t');
  });

  it('lets administrators choose the file connections datasets may use, and where transformations come from (reviews of #30, #31)', async () => {
    const user = userEvent.setup();
    const datasets = createFixtureDatasetSource();
    datasets.fileAccess = [];
    await open('/admin', datasets);
    await user.click(await adminPageLink('Connections'));
    const files = (await screen.findByRole('heading', { name: 'File connections for datasets' })).closest('div.flex.flex-col.gap-4') as HTMLElement;
    const lake = await within(files).findByRole('checkbox', { name: /Sales lake/ });
    expect(lake).not.toBeChecked();
    await user.click(lake);
    await user.type(within(files).getByLabelText('Folder datasets may read in Sales lake'), 'sales/');
    await user.click(within(files).getByRole('button', { name: 'Save' }));
    await waitFor(() => expect(datasets.calls).toContain('file-connections Sales lake:sales/'));
    expect(await datasets.fileConnections()).toEqual([{ name: 'Sales lake', type: 's3' }]);

    await user.click(await adminPageLink('Data storage'));
    const ktr = (await screen.findByRole('heading', { name: 'Transformations for datasets' })).closest('div.flex.flex-col.gap-4') as HTMLElement;
    const folder = await within(ktr).findByLabelText(/^Folder/);
    expect(folder).toHaveValue('/public/datasets/transformations');
    expect(within(ktr).getByRole('checkbox', { name: /Allow steps that run code/ })).not.toBeChecked();
    await user.clear(folder);
    await user.type(folder, '/public/etl');
    await user.click(within(ktr).getByRole('button', { name: 'Save' }));
    await waitFor(() => expect(datasets.calls).toContain('transformations /public/etl false'));
  });

  it('lets administrators keep API connections, never showing a saved secret', async () => {
    const user = userEvent.setup();
    const datasets = createFixtureDatasetSource();
    await open('/admin', datasets);
    await user.click(await adminPageLink('Connections'));
    const card = (await screen.findByRole('heading', { name: 'API connections' })).closest('div.flex.flex-col.gap-4') as HTMLElement;
    await user.click(within(card).getByRole('button', { name: 'Add an API connection' }));
    await user.type(within(card).getByLabelText('Name of API connection 1'), 'shop');
    await user.type(within(card).getByLabelText('Address of API connection 1'), 'https://shop.example/api');
    await user.click(within(card).getByRole('button', { name: 'Add a header' }));
    await user.type(within(card).getByLabelText('Header 1 of API connection 1'), 'Authorization');
    await user.type(within(card).getByLabelText('Value of header 1 of API connection 1'), 'Bearer s3cr3t');
    await user.click(within(card).getByRole('button', { name: 'Save' }));
    await waitFor(() => expect(datasets.calls).toContain('api-connections shop'));
    expect(datasets.apiConnectionsSaved[0]!.headers).toEqual({ Authorization: 'Bearer s3cr3t' });
    await waitFor(() => expect(within(card).getByLabelText('Value of header 1 of API connection 1')).toHaveValue(''));
    expect(within(card).getByLabelText('Value of header 1 of API connection 1')).toHaveAttribute('placeholder', 'Saved; type to replace');

    // Saved again without retyping it: the secret stays.
    await user.clear(within(card).getByLabelText('Address of API connection 1'));
    await user.type(within(card).getByLabelText('Address of API connection 1'), 'https://shop.example/api/v2');
    await user.click(within(card).getByRole('button', { name: 'Save' }));
    await waitFor(() => expect(datasets.apiConnectionsSaved[0]!.baseUrl).toBe('https://shop.example/api/v2'));
    expect(datasets.apiConnectionsSaved[0]!.headers).toEqual({ Authorization: 'Bearer s3cr3t' });
  });

  it('feeds a dataset from a PDI transformation: its step, its parameters, its run logs (CWBA-78)', async () => {
    const datasets = createFixtureDatasetSource();
    datasets.transformations.set('/public/etl/orders.ktr', { steps: ['Out', 'Param', 'Rows'], parameters: { TAG: 'none' } });
    const user = await newFileDataset(datasets);
    await user.click(screen.getByRole('radio', { name: 'Pipeline (transformation)' }));
    await user.type(screen.getByLabelText('Transformation'), '/public/etl/orders.ktr');
    await user.selectOptions(await screen.findByLabelText('Step'), 'Out');
    const param = screen.getByRole('textbox', { name: 'Value of parameter TAG' });
    expect(param).toHaveAttribute('placeholder', 'none');
    await user.type(param, 'q4');
    await user.click(screen.getByRole('button', { name: 'Preview data' }));
    await screen.findByRole('region', { name: 'First rows' });
    expect(datasets.calls).toContain('pull daily-orders');
    const file = datasets.stored.get('daily-orders')!.definition.source!.file!;
    expect(file.remote).toMatchObject({ transformation: '/public/etl/orders.ktr', step: 'Out', parameters: { TAG: 'q4' } });
  });

  it('queries a transformation live through a data service: nothing fetched or loaded (CWBA-197)', async () => {
    const datasets = createFixtureDatasetSource();
    datasets.transformations.set('/public/etl/orders.ktr', { steps: ['Out', 'Rows'], parameters: { TAG: 'none' } });
    const user = await newFileDataset(datasets);
    await user.click(screen.getByRole('radio', { name: 'Pipeline (transformation)' }));
    await user.type(screen.getByLabelText('Transformation'), '/public/etl/orders.ktr');
    await user.selectOptions(await screen.findByLabelText('Step'), 'Out');
    await user.click(screen.getByRole('radio', { name: /Live, through a data service/ }));
    expect(screen.queryByRole('textbox', { name: 'Value of parameter TAG' })).not.toBeInTheDocument();
    expect(screen.getByText(/runs the transformation with its parameters’ defaults/)).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: 'Preview data' }));
    expect(await screen.findByText('Choose the Data Services connection')).toBeInTheDocument();
    const connection = screen.getByLabelText('Data Services connection');
    const name = within(connection).getAllByRole('option')[1]!.textContent!;
    await user.selectOptions(connection, name);
    await user.click(screen.getByRole('button', { name: 'Preview data' }));
    await screen.findByRole('region', { name: 'First rows' });
    expect(datasets.calls).not.toContain('pull daily-orders');
    expect(datasets.calls).toContain('sample daily-orders');
    const remote = datasets.stored.get('daily-orders')!.definition.source!.file!.remote!;
    expect(remote).toMatchObject({ transformation: '/public/etl/orders.ktr', step: 'Out', dataServiceConnection: name });
    expect(remote.parameters).toBeUndefined();
  });

  it('links each transformation run log from the refresh history', async () => {
    const user = userEvent.setup();
    const datasets = createFixtureDatasetSource();
    datasets.history.set('regional-sales', [
      { id: 'r1', mode: 'LOAD', trigger: 'SCHEDULE', started: '2026-12-04T02:00:00Z', finished: '2026-12-04T02:00:05Z', state: 'FAILED', error: 'The transformation failed', warnings: [], runLog: 'log-9' },
    ]);
    await open('/datasets', datasets);
    await user.click(await screen.findByRole('button', { name: 'More actions for Regional sales' }));
    await user.click(await screen.findByRole('menuitem', { name: 'Refresh data…' }));
    const sheet = await screen.findByRole('dialog', { name: 'Refresh "Regional sales"' });
    expect(await within(sheet).findByRole('link', { name: 'Transformation run log' })).toHaveAttribute('href', '/mock/datasets/regional-sales/runlogs/log-9');
  });
});
