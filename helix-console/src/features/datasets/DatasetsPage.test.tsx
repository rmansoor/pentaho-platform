/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { describe, expect, it } from 'vitest';
import { cleanup, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { renderApp } from '../../test/render-app';
import { createFixtureRepoSource } from '../../api/mock/repo-fixture';
import { createFixtureSchedulerSource } from '../../api/mock/scheduler-fixture';
import { createFixtureDataSourceSource } from '../../api/mock/datasource-fixture';
import { createFixtureAdminSource } from '../../api/mock/admin-fixture';
import { createFixtureDatasetSource, type FixtureDatasetSource } from '../../api/mock/dataset-fixture';
import { DatasetError } from '../../api/datasets';

/** Opens a dataset row's More menu and picks an action (CWBA-785 D2). */
async function rowAction(user: ReturnType<typeof userEvent.setup>, name: string, action: string) {
  await user.click(await screen.findByRole('button', { name: `More actions for ${name}` }));
  await user.click(await screen.findByRole('menuitem', { name: action }));
}

const open = (path: string, datasets: FixtureDatasetSource = createFixtureDatasetSource()) =>
  renderApp(path, createFixtureRepoSource(), createFixtureSchedulerSource(), createFixtureDataSourceSource(), createFixtureAdminSource(), datasets).then(
    (r) => ({ ...r, datasets }),
  );
const items = () => within(screen.getByRole('list', { name: 'Datasets' })).getAllByRole('listitem');

describe('Datasets', () => {
  it('lists datasets with their source and owner, and searches them', async () => {
    const user = userEvent.setup();
    await open('/datasets');
    await screen.findByRole('list', { name: 'Datasets' });

    expect(items()).toHaveLength(2);
    expect(items()[0]).toHaveTextContent('Orders');
    expect(items()[0]).toHaveTextContent('Database tables · Owner: admin');
    expect(items()[1]).toHaveTextContent('File · Owner: suzy');
    await user.type(screen.getByRole('searchbox', { name: 'Search datasets' }), 'suzy');
    expect(items()).toHaveLength(1);
  });

  it('lists certified datasets first, and warns about one whose last refresh failed', async () => {
    const user = userEvent.setup();
    const datasets = createFixtureDatasetSource();
    const sales = datasets.stored.get('regional-sales')!;
    sales.definition = { ...sales.definition, certification: { by: 'pat', at: '2026-11-27T10:00:00Z', note: 'Matches the ledger' } };
    datasets.history.set('orders', [
      { id: 'r1', mode: 'LOAD', trigger: 'SCHEDULE', started: '2026-11-28T09:00:00Z', finished: '2026-11-28T09:00:05Z', state: 'FAILED', error: 'The file is missing', warnings: [] },
    ]);
    await open('/datasets', datasets);
    await screen.findByRole('list', { name: 'Datasets' });

    // Certified first, though "Orders" comes first by name.
    expect(items()[0]).toHaveTextContent('Regional sales');
    expect(items()[0]).toHaveTextContent('Certified');
    expect(items()[1]).toHaveTextContent('Orders');
    expect(items()[1]).toHaveTextContent('Refresh failed');
    expect(within(items()[1]!).getByRole('status')).toHaveTextContent('The scheduled refresh failed');
    expect(within(items()[1]!).getByRole('status')).toHaveTextContent('The file is missing');

    await user.selectOptions(screen.getByLabelText('Status'), 'Certified');
    expect(items()).toHaveLength(1);
    expect(items()[0]).toHaveTextContent('Regional sales');
    await user.selectOptions(screen.getByLabelText('Status'), 'Refresh failed');
    expect(items()).toHaveLength(1);
    expect(items()[0]).toHaveTextContent('Orders');
  });

  it('certifies a dataset only with the permission, with a note, and withdraws it', async () => {
    const user = userEvent.setup();
    const datasets = createFixtureDatasetSource();
    await open('/datasets', datasets);
    await rowAction(user, 'Orders', 'Certify…');
    let dialog = await screen.findByRole('dialog', { name: 'Certification of "Orders"' });
    expect(dialog).toHaveTextContent('Not certified.');
    // CWBA-785 D6: certifying and handing over are separate dialogs
    expect(within(dialog).queryByLabelText('New owner')).not.toBeInTheDocument();
    expect(dialog).toHaveTextContent('Only people with the Certify Datasets permission can certify datasets.');
    expect(within(dialog).queryByRole('button', { name: 'Certify' })).not.toBeInTheDocument();
    await user.click(within(dialog).getByRole('button', { name: 'Close' }));

    datasets.canCertify = true;
    await user.click(screen.getByRole('button', { name: 'Refresh' }));
    await rowAction(user, 'Orders', 'Certify…');
    dialog = await screen.findByRole('dialog');
    await waitFor(() => expect(within(dialog).getByRole('button', { name: 'Certify' })).toBeInTheDocument());
    await user.type(within(dialog).getByLabelText('Note'), 'Checked against finance');
    await user.click(within(dialog).getByRole('button', { name: 'Certify' }));

    await waitFor(() => expect(datasets.calls).toContain('certify orders'));
    expect(datasets.stored.get('orders')!.definition.certification).toMatchObject({ note: 'Checked against finance' });
    await waitFor(() => expect(items()[0]).toHaveTextContent('Certified'));

    await rowAction(user, 'Orders', 'Certify…');
    dialog = await screen.findByRole('dialog');
    expect(dialog).toHaveTextContent('Certified by admin');
    await user.click(within(dialog).getByRole('button', { name: 'Withdraw certification' }));
    await waitFor(() => expect(datasets.calls).toContain('uncertify orders'));
    expect(datasets.stored.get('orders')!.definition.certification).toBeUndefined();
  });

  it('hands a dataset to another owner', async () => {
    const user = userEvent.setup();
    const datasets = createFixtureDatasetSource();
    await open('/datasets', datasets);
    await rowAction(user, 'Orders', 'Change owner…');
    const dialog = await screen.findByRole('dialog', { name: 'Owner of "Orders"' });
    expect(dialog).not.toHaveTextContent('Certification');
    await user.type(within(dialog).getByLabelText('New owner'), 'suzy');
    await user.click(within(dialog).getByRole('button', { name: 'Hand over' }));
    await waitFor(() => expect(datasets.stored.get('orders')!.definition.owner).toBe('suzy'));
  });

  it('shows which datasets are published, and filters by source, owner and status', async () => {
    const user = userEvent.setup();
    await open('/datasets');
    await screen.findByRole('list', { name: 'Datasets' });
    expect(items()[0]).toHaveTextContent('Published');
    expect(within(items()[0]!).getByText('Published')).toHaveAttribute('title', 'Published as "Orders"');
    expect(items()[1]).toHaveTextContent('Not published');

    await user.selectOptions(screen.getByRole('combobox', { name: 'Status' }), 'Not published');
    expect(items().map((i) => i.textContent)).toEqual([expect.stringContaining('Regional sales')]);
    await user.selectOptions(screen.getByRole('combobox', { name: 'Status' }), 'Any status');
    await user.selectOptions(screen.getByRole('combobox', { name: 'Owner' }), 'admin');
    expect(items()).toHaveLength(1);
    await user.selectOptions(screen.getByRole('combobox', { name: 'Source' }), 'File');
    expect(screen.getByText('No datasets match.')).toBeInTheDocument();
  });

  it('lists the wizard\'s sources with whether each can be upgraded', async () => {
    const user = userEvent.setup();
    await open('/datasets');
    const wizard = await screen.findByRole('list', { name: 'From the Data Source Wizard' });
    const rows = within(wizard).getAllByRole('listitem');
    expect(rows.map((i) => i.textContent)).toEqual([
      expect.stringContaining('InventoryReady to upgradeUploaded CSV file · Inventory.xmi'),
      expect.stringContaining('ShipmentsReady to upgradeJoined database tables'),
      expect.stringContaining("Legacy salesCan't be readSQL query · Legacy_Sales.xmithe wizard's saved state can't be read"),
    ]);
    // A source that can't be read opens to say why; it can't be upgraded.
    await user.click(within(rows[2]!).getByRole('button', { name: 'Review Legacy sales' }));
    const sheet = await screen.findByRole('dialog', { name: 'Upgrade "Legacy sales"' });
    expect(await within(sheet).findByRole('alert')).toHaveTextContent("This source can't be upgraded");
    expect(within(sheet).queryByRole('button', { name: 'Upgrade to a dataset' })).not.toBeInTheDocument();
  });

  it('reviews a wizard source read-only, upgrades it, and shows the dataset as upgraded but not yet published', async () => {
    const user = userEvent.setup();
    const { datasets, router } = await open('/datasets');
    const wizard = await screen.findByRole('list', { name: 'From the Data Source Wizard' });
    await user.click(within(wizard).getByRole('button', { name: 'Review Inventory' }));
    const sheet = await screen.findByRole('dialog', { name: 'Upgrade "Inventory"' });
    expect(await within(sheet).findByText('The dataset it becomes')).toBeInTheDocument();
    expect(sheet).toHaveTextContent('The uploaded file inventory.csv, as loaded');
    expect(sheet).toHaveTextContent('4 (1 hidden from reports)');
    expect(sheet).toHaveTextContent('1 dimension, 1 measure');
    expect(within(sheet).getByRole('list', { name: "What isn't carried over" })).toHaveTextContent('Calculated field "Value"');
    expect(within(sheet).getByRole('status')).toHaveTextContent('Saved reports keep working');
    expect(datasets.calls).toEqual([]);

    await user.click(within(sheet).getByRole('button', { name: 'Upgrade to a dataset' }));
    await waitFor(() => expect(datasets.calls).toEqual(['upgrade Inventory.xmi']));
    expect(await screen.findByText('Upgraded "Inventory" to a dataset. Publish it when it is ready.')).toBeInTheDocument();
    // It opens in the editor.
    await waitFor(() => expect(router.state.location.pathname).toMatch(/\/datasets\/inventory$/));
    expect(datasets.stored.get('inventory')!.definition.legacy).toMatchObject({ domainId: 'Inventory.xmi', upgradedFrom: 'CSV' });
  });

  it('marks an upgraded dataset, offers its original files, and lists its source as upgraded', async () => {
    const user = userEvent.setup();
    const datasets = createFixtureDatasetSource();
    await datasets.upgradeWizardSource('Inventory.xmi');
    const { router } = await open('/datasets', datasets);
    await screen.findByRole('list', { name: 'Datasets' });
    const row = items().find((i) => i.textContent!.startsWith('Inventory'))!;
    // Not published: until then reports keep running on the wizard source.
    expect(row).toHaveTextContent('InventoryNot publishedUpgraded');
    const click = HTMLAnchorElement.prototype.click;
    let fetched = '';
    HTMLAnchorElement.prototype.click = function () {
      fetched = this.getAttribute('href') ?? '';
    };
    try {
      await rowAction(user, 'Inventory', 'Download the wizard source');
      expect(fetched).toBe('/fixture/datasets/inventory/wizard-original');
    } finally {
      HTMLAnchorElement.prototype.click = click;
    }
    const wizard = screen.getByRole('list', { name: 'From the Data Source Wizard' });
    expect(within(wizard).getAllByRole('listitem')[0]).toHaveTextContent('InventoryUpgraded');
    await user.click(within(wizard).getByRole('button', { name: 'Open the dataset Inventory was upgraded to' }));
    await waitFor(() => expect(router.state.location.pathname).toMatch(/\/datasets\/inventory$/));
  });

  it('says before the first publish that an upgraded dataset replaces its wizard source', async () => {
    const user = userEvent.setup();
    const datasets = createFixtureDatasetSource();
    await datasets.upgradeWizardSource('Inventory.xmi');
    await open('/datasets/inventory', datasets);
    await user.click(await screen.findByRole('button', { name: 'Preview data' }));
    await screen.findByRole('region', { name: 'First rows' });
    await user.click(screen.getByRole('button', { name: 'Next' }));
    await user.click(screen.getByRole('button', { name: 'Next' }));
    expect(await screen.findByRole('note')).toHaveTextContent('upgraded from the Data Source Wizard source Inventory.xmi. Publishing it replaces that source');
  });

  it('says when an upgraded source can\'t be published yet', async () => {
    const user = userEvent.setup();
    await open('/datasets');
    const wizard = await screen.findByRole('list', { name: 'From the Data Source Wizard' });
    await user.click(within(wizard).getByRole('button', { name: 'Review Shipments' }));
    const sheet = await screen.findByRole('dialog', { name: 'Upgrade "Shipments"' });
    expect(await within(sheet).findByRole('alert')).toHaveTextContent("It can't be published yet");
    expect(within(sheet).getByRole('alert')).toHaveTextContent('every other table joins the fact table directly');
    expect(within(sheet).getByRole('button', { name: 'Upgrade to a dataset' })).toBeEnabled();
  });

  it('shares a dataset with users and roles', async () => {
    const user = userEvent.setup();
    const { datasets } = await open('/datasets');
    await screen.findByRole('list', { name: 'Datasets' });
    await user.click(screen.getByRole('button', { name: 'Share Regional sales' }));
    const dialog = await screen.findByRole('dialog', { name: 'Share "Regional sales"' });
    await user.click(await within(dialog).findByRole('radio', { name: 'Only the users and roles listed' }));
    expect(within(dialog).getByText('Nobody listed.')).toBeInTheDocument();
    await user.type(within(dialog).getByRole('combobox', { name: 'Name' }), 'suzy{Enter}');
    await user.selectOptions(within(dialog).getByRole('combobox', { name: 'User or role' }), 'Role');
    await user.type(within(dialog).getByRole('combobox', { name: 'Name' }), 'Report Author');
    await user.selectOptions(within(dialog).getByRole('combobox', { name: 'Access' }), 'Can change');
    await user.click(within(dialog).getByRole('button', { name: 'Add' }));
    expect(within(dialog).getAllByRole('listitem').map((i) => i.textContent)).toEqual([
      expect.stringContaining('suzy User'),
      expect.stringContaining('Report Author Role'),
    ]);
    await user.click(within(dialog).getByRole('button', { name: 'Save' }));

    await waitFor(() => expect(screen.queryByRole('dialog')).not.toBeInTheDocument());
    expect(datasets.calls).toContain('share regional-sales');
    expect(datasets.shares.get('regional-sales')).toEqual({
      restricted: true,
      entries: [
        { recipient: 'suzy', type: 'USER', access: 'READ' },
        { recipient: 'Report Author', type: 'ROLE', access: 'WRITE' },
      ],
    });
  });

  it('shares with everyone again, listing nobody', async () => {
    const user = userEvent.setup();
    const datasets = createFixtureDatasetSource();
    datasets.shares.set('orders', { restricted: true, entries: [{ recipient: 'suzy', type: 'USER', access: 'WRITE' }] });
    await open('/datasets', datasets);
    await screen.findByRole('list', { name: 'Datasets' });
    await user.click(screen.getByRole('button', { name: 'Share Orders' }));
    const dialog = await screen.findByRole('dialog', { name: 'Share "Orders"' });
    expect(await within(dialog).findByRole('list', { name: 'Shared with' })).toHaveTextContent('suzy');

    await user.click(within(dialog).getByRole('radio', { name: 'Everyone who can use datasets' }));
    expect(within(dialog).queryByRole('list', { name: 'Shared with' })).not.toBeInTheDocument();
    await user.click(within(dialog).getByRole('button', { name: 'Save' }));
    await waitFor(() => expect(screen.queryByRole('dialog')).not.toBeInTheDocument());
    expect(datasets.shares.get('orders')).toEqual({ restricted: false, entries: [] });
  });

  it('exports a dataset as files to review and promote (CWBA-81)', async () => {
    const user = userEvent.setup();
    const urls: Blob[] = [];
    const create = URL.createObjectURL;
    URL.createObjectURL = (b: Blob | MediaSource) => (urls.push(b as Blob), 'blob:x');
    URL.revokeObjectURL = () => undefined;
    const click = HTMLAnchorElement.prototype.click;
    let downloaded = '';
    HTMLAnchorElement.prototype.click = function () {
      downloaded = this.download;
    };
    try {
      await open('/datasets');
      await screen.findByRole('list', { name: 'Datasets' });
      await rowAction(user, 'Orders', 'Export definition');
      await waitFor(() => expect(downloaded).toBe('orders-dataset.zip'));
      // The fixture's "zip" is the portable dataset.json: no owner, which is this server's.
      const exported = JSON.parse(await urls[0]!.text());
      expect(exported).toMatchObject({ id: 'orders', name: 'Orders', source: { type: 'TABLES' } });
      expect(exported.owner).toBeUndefined();
    } finally {
      URL.createObjectURL = create;
      HTMLAnchorElement.prototype.click = click;
    }
  });

  it('deletes with the version it listed', async () => {
    const user = userEvent.setup();
    const { datasets } = await open('/datasets');
    await screen.findByRole('list', { name: 'Datasets' });

    await rowAction(user, 'Orders', 'Delete…');
    const dialog = screen.getByRole('dialog', { name: 'Delete "Orders"?' });
    await user.click(within(dialog).getByRole('button', { name: 'Delete' }));
    await waitFor(() => expect(items()).toHaveLength(1));
    expect(datasets.calls).toEqual(['delete orders']);
  });

  it('creates a dataset from a CSV file: upload, preview, choose columns, model, then load and publish', async () => {
    const user = userEvent.setup();
    const { datasets, router } = await open('/datasets');
    await user.click(await screen.findByRole('button', { name: 'New dataset' }));
    await screen.findByRole('heading', { name: 'New dataset', level: 1 });

    await user.click(screen.getByRole('button', { name: 'Preview data' }));
    expect(screen.getByText('Give the dataset a name')).toBeInTheDocument();
    expect(screen.getByText('Choose a file')).toBeInTheDocument();
    expect(datasets.calls).toEqual([]);

    await user.type(screen.getByLabelText('Name'), 'Regional sales 2026');
    await user.upload(screen.getByLabelText('CSV, Excel, Parquet or JSON file'), new File(['region,units\nEMEA,1\n'], 'Sales 2026.csv', { type: 'text/csv' }));
    await user.selectOptions(screen.getByLabelText('Separator'), 'Comma (,)');
    await user.click(screen.getByRole('button', { name: 'Preview data' }));

    await screen.findByRole('region', { name: 'First rows' });
    // The profile is read alongside, after the sample.
    expect(datasets.calls.filter((c) => !c.startsWith('profile ') && !c.startsWith('preview ') && !c.startsWith('draft-table '))).toEqual(['create regional-sales-2026', 'upload regional-sales-2026 Sales 2026.csv', 'sample regional-sales-2026']);
    await waitFor(() => expect(datasets.calls).toContain('profile regional-sales-2026'));
    // Before the first save, the preview reads the file's first rows, loaded for this session only (CWBA-828).
    await waitFor(() => expect(datasets.calls.filter((c) => c === 'draft-table regional-sales-2026')).toHaveLength(1));
    expect(await within(screen.getByRole('region', { name: 'What reports will see' })).findByText('From the file’s first 1,000 rows; save to see all.')).toBeInTheDocument();
    await waitFor(() => expect(datasets.calls.some((c) => c.startsWith('preview regional-sales-2026'))).toBe(true));
    expect(datasets.stored.get('regional-sales-2026')!.definition.source).toEqual({
      type: 'FILE',
      file: { format: 'CSV', path: 'regional-sales-2026/0000-fixture.csv', originalName: 'Sales 2026.csv', headerRow: true, delimiter: ',' },
    });

    await user.click(screen.getByRole('checkbox', { name: 'Keep month' }));
    await user.type(screen.getByRole('textbox', { name: 'Label for revenue' }), 'Revenue (EUR)');
    await user.selectOptions(screen.getByRole('combobox', { name: 'Type of units' }), 'Decimal');
    await user.click(screen.getByRole('button', { name: 'Next' }));

    // The model starts from the suggestion: numbers summed, the rest dimensions.
    expect(screen.getAllByRole('textbox', { name: /^Name of dimension/ }).map((e) => (e as HTMLInputElement).value)).toEqual(['region']);
    expect(screen.getByRole('textbox', { name: 'Name of measure 1' })).toHaveValue('units');
    expect(screen.getByRole('textbox', { name: 'Name of measure 2' })).toHaveValue('Revenue (EUR)');
    await user.clear(screen.getByRole('textbox', { name: 'Name of dimension 1' }));
    await user.type(screen.getByRole('textbox', { name: 'Name of dimension 1' }), 'Region');
    await user.selectOptions(screen.getByRole('combobox', { name: 'Total of units' }), 'Average');
    await user.type(screen.getByRole('textbox', { name: 'Format of Revenue (EUR)' }), '#,##0.00');
    await user.click(screen.getByRole('button', { name: 'Next' }));
    expect(screen.getByText('3 columns kept of 4')).toBeInTheDocument();
    expect(screen.getByText('1 dimension, 2 measures')).toBeInTheDocument();

    await user.click(screen.getByRole('button', { name: 'Publish' }));
    expect(await screen.findByText('Loaded 2 rows. Ready for reports.')).toBeInTheDocument();
    expect(screen.queryByText(/DS_REGIONAL_SALES_2026_/)).not.toBeInTheDocument();
    expect(screen.getByText('Published as "Regional sales 2026"')).toBeInTheDocument();
    expect(screen.getByText(/Choose it as a data source in analyses and reports/)).toBeInTheDocument();
    // loaded now: its first rows aren't loaded again
    expect(datasets.calls.filter((c) => c.startsWith('draft-table '))).toEqual(['draft-table regional-sales-2026']);
    expect(datasets.calls.filter((c) => !c.startsWith('profile ') && !c.startsWith('preview ') && !c.startsWith('draft-table ')).slice(3)).toEqual([
      'update regional-sales-2026',
      'start load regional-sales-2026',
      'stage regional-sales-2026',
      'publish regional-sales-2026',
    ]);
    const saved = datasets.stored.get('regional-sales-2026')!.definition;
    expect(saved.columns).toEqual([
      { name: 'region', sourceName: 'region', type: 'STRING' },
      { name: 'units', sourceName: 'units', type: 'DECIMAL' },
      { name: 'revenue', sourceName: 'revenue', type: 'DECIMAL', label: 'Revenue (EUR)' },
    ]);
    expect(saved.model).toEqual({
      dimensions: [{ name: 'Region', levels: ['region'] }],
      measures: [
        { name: 'units', column: 'units', aggregation: 'AVERAGE' },
        { name: 'Revenue (EUR)', column: 'revenue', aggregation: 'SUM', format: '#,##0.00' },
      ],
    });
    expect(saved.source?.file?.stagingTable).toMatch(/^DS_REGIONAL_SALES_2026_/);
    expect(saved.legacy).toEqual({ domainId: 'regional-sales-2026.xmi', modelId: 'MODEL_1', catalogName: 'Regional sales 2026' });

    await user.click(screen.getByRole('button', { name: 'Done' }));
    await waitFor(() => expect(router.state.location.pathname).toMatch(/\/datasets$/));
  });

  it('reads an Excel workbook from the chosen sheet and row', async () => {
    const user = userEvent.setup();
    const { datasets } = await open('/datasets/new');
    await user.type(await screen.findByLabelText('Name'), 'Sales workbook');
    await user.upload(screen.getByLabelText('CSV, Excel, Parquet or JSON file'), new File(['PK'], 'Sales 2026.xlsx'));
    // A workbook has no separator or encoding to choose.
    expect(screen.queryByLabelText('Separator')).not.toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: 'Preview data' }));
    await screen.findByRole('region', { name: 'First rows' });

    // The first sheet is read until another is chosen.
    expect(screen.getByLabelText('Sheet')).toHaveValue('Notes');
    expect(screen.getByRole('checkbox', { name: 'Keep Read me first' })).toBeInTheDocument();
    await user.selectOptions(screen.getByLabelText('Sheet'), 'Sales');
    await user.clear(screen.getByLabelText('Table starts at row'));
    await user.type(screen.getByLabelText('Table starts at row'), '3');
    await user.click(screen.getByRole('button', { name: 'Preview again' }));
    expect(await screen.findByRole('checkbox', { name: 'Keep region' })).toBeInTheDocument();

    expect(datasets.stored.get('sales-workbook')!.definition.source?.file).toMatchObject({
      format: 'XLSX',
      originalName: 'Sales 2026.xlsx',
      sheet: 'Sales',
      startRow: 3,
    });
    expect(datasets.stored.get('sales-workbook')!.definition.source?.file).not.toHaveProperty('delimiter');
  });

  it('reads a Parquet file, which names its own columns', async () => {
    const user = userEvent.setup();
    const { datasets } = await open('/datasets/new');
    await user.type(await screen.findByLabelText('Name'), 'Orders parquet');
    await user.upload(screen.getByLabelText('CSV, Excel, Parquet or JSON file'), new File(['PAR1'], 'orders.parquet'));
    expect(screen.queryByRole('checkbox', { name: 'The first row holds the column names' })).not.toBeInTheDocument();
    expect(screen.queryByLabelText('Separator')).not.toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: 'Preview data' }));
    await screen.findByRole('region', { name: 'First rows' });
    expect(datasets.stored.get('orders-parquet')!.definition.source?.file).toMatchObject({ format: 'PARQUET', originalName: 'orders.parquet' });
  });

  it('creates a dataset from a SQL query on a connection, without loading anything', async () => {
    const user = userEvent.setup();
    const { datasets, router } = await open('/datasets/new');
    await user.type(await screen.findByLabelText('Name'), 'Big orders');
    await user.click(screen.getByRole('radio', { name: 'SQL query' }));
    await user.selectOptions(await screen.findByLabelText('Connection'), 'SampleData');
    await user.type(screen.getByLabelText('Query'), 'SELECT * FROM ORDERS');
    await user.click(screen.getByRole('button', { name: 'Preview data' }));

    await screen.findByRole('region', { name: 'First rows' });
    expect(screen.getByText('The source has more rows than shown.')).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: 'Next' }));
    await user.click(screen.getByRole('button', { name: 'Next' }));
    await user.click(screen.getByRole('button', { name: 'Save as draft' }));

    await waitFor(() => expect(router.state.location.pathname).toMatch(/\/datasets$/));
    expect(datasets.calls.filter((c) => !c.startsWith('profile ') && !c.startsWith('preview '))).toEqual(['create big-orders', 'sample big-orders', 'update big-orders']);
    expect(datasets.calls).toContain('profile big-orders');
    const saved = datasets.stored.get('big-orders')!.definition;
    expect(saved.source).toEqual({ type: 'SQL', connection: 'SampleData', sql: 'SELECT * FROM ORDERS' });
    // Order and customer numbers identify rows: dimensions, not totals.
    expect(saved.model?.measures.map((m) => m.column)).toEqual(['AMOUNT']);
  });

  it('a second attempt with the same name goes on with the first draft instead of saving another (CWBA-778)', async () => {
    const user = userEvent.setup();
    const datasets = createFixtureDatasetSource();
    await open('/datasets/new', datasets);
    const attempt = async (name: string) => {
      await user.type(await screen.findByLabelText('Name'), name);
      await user.click(screen.getByRole('radio', { name: 'SQL query' }));
      await user.selectOptions(await screen.findByLabelText('Connection'), 'SampleData');
      await user.type(screen.getByLabelText('Query'), 'SELECT * FROM ORDERS');
      await user.click(screen.getByRole('button', { name: 'Preview data' }));
    };
    await attempt('Big orders');
    await screen.findByRole('region', { name: 'First rows' });
    // given up, then started again later
    cleanup();
    await open('/datasets/new', datasets);
    await attempt(' big Orders ');
    await screen.findByRole('region', { name: 'First rows' });
    expect(await screen.findByText('Went on with your draft "Big orders" instead of saving another with the same name.')).toBeInTheDocument();
    expect(datasets.calls.filter((c) => c.startsWith('create '))).toEqual(['create big-orders']);
    expect([...datasets.stored.values()].filter((d) => d.definition.name.trim().toLowerCase() === 'big orders')).toHaveLength(1);
  });

  it('says a name is taken by a published dataset or by someone else\'s draft, and saves nothing (CWBA-778)', async () => {
    const user = userEvent.setup();
    for (const name of ['Orders', 'Regional sales']) {
      const { datasets } = await open('/datasets/new');
      await user.type(await screen.findByLabelText('Name'), name);
      await user.click(screen.getByRole('radio', { name: 'SQL query' }));
      await user.selectOptions(await screen.findByLabelText('Connection'), 'SampleData');
      await user.type(screen.getByLabelText('Query'), 'SELECT * FROM ORDERS');
      await user.click(screen.getByRole('button', { name: 'Preview data' }));
      expect(await screen.findByText(`A dataset named "${name}" already exists. Give this one another name.`)).toBeInTheDocument();
      expect(datasets.calls.filter((c) => c.startsWith('create ') || c.startsWith('update '))).toEqual([]);
      cleanup();
    }
  });

  it('previews what reports will see, following the draft as the columns and the model change', async () => {
    const user = userEvent.setup();
    const { datasets } = await open('/datasets/new');
    await user.type(await screen.findByLabelText('Name'), 'Big orders');
    await user.click(screen.getByRole('radio', { name: 'SQL query' }));
    await user.selectOptions(await screen.findByLabelText('Connection'), 'SampleData');
    await user.type(screen.getByLabelText('Query'), 'SELECT * FROM ORDERS');
    await user.click(screen.getByRole('button', { name: 'Preview data' }));

    // The columns step: the kept columns' rows, named as reports will show them.
    const rowsPane = await screen.findByRole('region', { name: 'What reports will see' });
    expect(await within(rowsPane).findByRole('cell', { name: 'On Hold' })).toBeInTheDocument();
    await user.clear(screen.getByRole('textbox', { name: 'Label for STATUS' }));
    await user.type(screen.getByRole('textbox', { name: 'Label for STATUS' }), 'Order status');
    expect(await within(rowsPane).findByRole('columnheader', { name: 'Order status' })).toBeInTheDocument();
    // Previewed from the unsaved draft, once the typing settled.
    expect(datasets.calls).toContain('preview big-orders ORDERNUMBER,ORDERDATE,STATUS,AMOUNT,CUSTOMERNUMBER| draft');
    expect(datasets.calls).not.toContain('update big-orders');

    // The model step: the measures totalled by a level, re-queried as the model changes.
    await user.click(screen.getByRole('button', { name: 'Next' }));
    const modelPane = screen.getByRole('region', { name: 'What reports will see' });
    await user.selectOptions(within(modelPane).getByLabelText('By'), 'STATUS');
    const shipped = await within(modelPane).findByRole('row', { name: /^Shipped/ });
    expect(shipped).toHaveTextContent('20,772.84');
    await user.selectOptions(screen.getByRole('combobox', { name: 'Total of AMOUNT' }), 'Count');
    await waitFor(() => expect(within(modelPane).getByRole('row', { name: /^Shipped/ })).toHaveTextContent(/^Shipped2$/));
    expect(within(modelPane).getByRole('columnheader', { name: /\(Count\)/ })).toBeInTheDocument();

    // Nothing picked: nothing to ask for.
    await user.click(within(modelPane).getByRole('checkbox', { name: 'AMOUNT' }));
    await user.selectOptions(within(modelPane).getByLabelText('By'), '');
    expect(within(modelPane).getByText('Choose a level or a measure to preview.')).toBeInTheDocument();

    // What the server refused is said in the pane.
    datasets.failNextPreview = new DatasetError(422, 'source-failed', 'The preview took longer than 15 seconds');
    await user.click(within(modelPane).getByRole('checkbox', { name: 'AMOUNT' }));
    expect(await within(modelPane).findByRole('alert')).toHaveTextContent('The preview took longer than 15 seconds');
    expect(datasets.calls).not.toContain('update big-orders');
  });

  it('adds a calculated column and a calculated measure, flagged at their fields until the server can read them (CWBA-74)', async () => {
    const user = userEvent.setup();
    const { datasets, router } = await open('/datasets/new');
    await user.type(await screen.findByLabelText('Name'), 'Big orders');
    await user.click(screen.getByRole('radio', { name: 'SQL query' }));
    await user.selectOptions(await screen.findByLabelText('Connection'), 'SampleData');
    await user.type(screen.getByLabelText('Query'), 'SELECT * FROM ORDERS');
    await user.click(screen.getByRole('button', { name: 'Preview data' }));
    await screen.findByRole('region', { name: 'First rows' });

    // A calculated column with a misspelt name: the server says where.
    const calcs = screen.getByRole('region', { name: 'Calculated columns' });
    await user.click(within(calcs).getByRole('button', { name: 'Add a calculated column' }));
    await user.type(within(calcs).getByRole('textbox', { name: 'Name of calculated column 1' }), 'DOUBLED');
    const expression = within(calcs).getByRole('textbox', { name: 'Expression of DOUBLED' });
    await user.type(expression, '[[AMONT] * 2');
    await waitFor(() => expect(expression).toHaveAccessibleDescription('at 1: [AMONT] is not a column of this dataset'), { timeout: 3000 });
    await user.clear(expression);
    await user.type(expression, '[[AMOUNT] * 2');
    await waitFor(() => expect(expression).not.toHaveAccessibleDescription(), { timeout: 3000 });
    await user.type(within(calcs).getByRole('textbox', { name: 'Other names for DOUBLED' }), 'twice the amount, x2');

    // The model offers it, and takes a measure worked out from the others.
    await user.click(screen.getByRole('button', { name: 'Next' }));
    expect(within(screen.getByRole('combobox', { name: 'Level 1 of ORDERNUMBER' })).getByRole('option', { name: 'DOUBLED' })).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: 'Add a calculated measure' }));
    const measures = screen.getAllByRole('textbox', { name: /^Name of measure / });
    await user.type(measures[measures.length - 1]!, 'Share');
    const share = screen.getByRole('textbox', { name: 'Expression of Share' });
    await user.type(share, '[[AMOUNT] / [[AMOUNTX]');
    await waitFor(() => expect(share).toHaveAccessibleDescription('at 12: [AMOUNTX] is not a measure of the model'), { timeout: 3000 });
    await user.clear(share);
    await user.type(share, '[[AMOUNT] / [[AMOUNT]');
    const pane = screen.getByRole('region', { name: 'What reports will see' });
    expect(await within(pane).findByRole('columnheader', { name: 'Share' })).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: 'Describe Share' }));
    await user.type(screen.getByRole('textbox', { name: 'Description of Share' }), 'Always one');

    await user.click(screen.getByRole('button', { name: 'Next' }));
    await user.click(screen.getByRole('button', { name: 'Save as draft' }));
    await waitFor(() => expect(router.state.location.pathname).toMatch(/\/datasets$/));
    const saved = datasets.stored.get('big-orders')!.definition;
    expect(saved.columns?.find((c) => c.name === 'DOUBLED')).toEqual({
      name: 'DOUBLED',
      expression: '[AMOUNT] * 2',
      type: 'DECIMAL',
      synonyms: ['twice the amount', 'x2'],
    });
    expect(saved.model?.measures.find((m) => m.name === 'Share')).toEqual({ name: 'Share', expression: '[AMOUNT] / [AMOUNT]', description: 'Always one' });
  });

  it('says who sees which rows, and previews them as a role (CWBA-75)', async () => {
    const user = userEvent.setup();
    const { datasets } = await open('/datasets/new');
    await user.type(await screen.findByLabelText('Name'), 'Big orders');
    await user.click(screen.getByRole('radio', { name: 'SQL query' }));
    await user.selectOptions(await screen.findByLabelText('Connection'), 'SampleData');
    await user.type(screen.getByLabelText('Query'), 'SELECT * FROM ORDERS');
    await user.click(screen.getByRole('button', { name: 'Preview data' }));
    await screen.findByRole('region', { name: 'First rows' });
    await user.click(screen.getByRole('button', { name: 'Next' }));

    const security = screen.getByRole('region', { name: 'Who sees which rows' });
    await user.click(within(security).getByRole('button', { name: 'Add a rule' }));
    // Nothing named yet: said before going on.
    await user.click(screen.getByRole('button', { name: 'Next' }));
    expect(within(security).getByRole('textbox', { name: 'Role or user of rule 1' })).toHaveAccessibleDescription('Name the role or user');
    await user.type(within(security).getByRole('textbox', { name: 'Role or user of rule 1' }), 'Shipping');
    await user.selectOptions(within(security).getByRole('combobox', { name: 'Column of rule 1' }), 'STATUS');
    await user.type(within(security).getByRole('textbox', { name: 'Values of rule 1' }), 'Shipped');

    // As a member of the role: only shipped orders.
    const pane = screen.getByRole('region', { name: 'What reports will see' });
    await user.selectOptions(within(pane).getByLabelText('By'), 'STATUS');
    await user.type(within(pane).getByLabelText('Preview as role'), 'Shipping');
    await waitFor(() => expect(within(pane).getAllByRole('row').slice(1).map((r) => r.textContent?.split(/\d/)[0])).toEqual(['Shipped']), { timeout: 3000 });
    expect(datasets.calls.some((c) => c.startsWith('preview big-orders STATUS|'))).toBe(true);

    await user.click(screen.getByRole('button', { name: 'Next' }));
    await user.click(screen.getByRole('button', { name: 'Save as draft' }));
    await waitFor(() => expect(datasets.stored.get('big-orders')!.definition.security).toEqual({ rules: [{ role: 'Shipping', column: 'STATUS', values: ['Shipped'] }] }));
  });

  it('lists the published versions, compares them, and publishes an earlier one again (CWBA-76)', async () => {
    const user = userEvent.setup();
    const datasets = createFixtureDatasetSource();
    let { version } = await datasets.publish('orders', datasets.stored.get('orders')!.version, 'First cut');
    const d = datasets.stored.get('orders')!.definition;
    ({ version } = await datasets.update('orders', { ...d, description: 'Orders by status' }, version));
    await datasets.publish('orders', version);
    await open('/datasets', datasets);
    await screen.findByRole('list', { name: 'Datasets' });

    await rowAction(user, 'Orders', 'Versions');
    const sheet = await screen.findByRole('dialog', { name: 'Versions of Orders' });
    const versions = await within(sheet).findByRole('list', { name: 'Published versions' });
    expect(within(versions).getAllByRole('listitem').map((i) => i.getAttribute('aria-label'))).toEqual(['Version 2', 'Version 1']);
    expect(within(versions).getByRole('listitem', { name: 'Version 2' })).toHaveTextContent('Published now');
    expect(within(versions).getByRole('listitem', { name: 'Version 1' })).toHaveTextContent('First cut');
    // The latest version against the dataset now: nothing unpublished.
    expect(await within(sheet).findByText('No changes.')).toBeInTheDocument();

    await user.selectOptions(within(sheet).getByLabelText('From'), '1');
    await user.selectOptions(within(sheet).getByLabelText('To'), '2');
    expect(await within(sheet).findByRole('list', { name: 'Changes' })).toHaveTextContent('Description changed');

    await user.click(within(within(versions).getByRole('listitem', { name: 'Version 1' })).getByRole('button', { name: 'Restore' }));
    const confirm = within(sheet).getByRole('group', { name: 'Restore version 1' });
    await user.type(within(confirm).getByRole('textbox', { name: 'Why' }), 'Description was wrong');
    await user.click(within(confirm).getByRole('button', { name: 'Restore version 1' }));
    expect(await screen.findByText('Version 1 of Orders is published again')).toBeInTheDocument();
    expect(datasets.calls).toContain('restore orders 1');
    expect(datasets.stored.get('orders')!.definition.description).toBe('Steel Wheels orders');
    await waitFor(() => expect(within(within(sheet).getByRole('list', { name: 'Published versions' })).getAllByRole('listitem')).toHaveLength(3));
    expect(within(sheet).getByRole('listitem', { name: 'Version 3' })).toHaveTextContent('Description was wrong (restored version 1)');
  });

  it('imports an exported dataset: checked first, then imported and published (CWBA-81)', async () => {
    const user = userEvent.setup();
    const { datasets } = await open('/datasets');
    await screen.findByRole('list', { name: 'Datasets' });
    await user.click(screen.getByRole('button', { name: 'Import' }));
    const sheet = await screen.findByRole('dialog', { name: 'Import a dataset' });

    // On a connection this server doesn't have: said, and nothing imported.
    const elsewhere = { schemaVersion: 1, id: 'orders', name: 'Orders', description: 'From staging', source: { type: 'TABLES', connection: 'Warehouse', tables: ['ORDERS'] }, columns: [{ name: 'ORDERNUMBER', table: 'ORDERS', type: 'INTEGER' }] };
    await user.upload(within(sheet).getByLabelText('Exported dataset'), new File([JSON.stringify(elsewhere)], 'orders-dataset.json', { type: 'application/json' }));
    expect(await within(sheet).findByRole('alert')).toHaveTextContent('source.connection there is no connection named "Warehouse" on this server');
    expect(within(sheet).getByRole('button', { name: 'Import' })).toBeDisabled();

    // On SampleData: it updates the dataset here, and says what changes.
    const fine = { ...elsewhere, source: { ...elsewhere.source, connection: 'SampleData' } };
    await user.upload(within(sheet).getByLabelText('Exported dataset'), new File([JSON.stringify(fine)], 'orders-dataset.json', { type: 'application/json' }));
    expect(await within(sheet).findByText('Updates dataset orders.')).toBeInTheDocument();
    expect(within(sheet).getByRole('list', { name: 'What changes' })).toHaveTextContent('Description changed');
    await user.click(within(sheet).getByRole('button', { name: 'Import' }));
    expect(await screen.findByText('Imported and published orders')).toBeInTheDocument();
    expect(datasets.calls).toContain('import orders apply publish');
    expect(datasets.stored.get('orders')!.definition.description).toBe('From staging');
  });

  it('keeps the model work when the source renames a column, once the author confirms it', async () => {
    const user = userEvent.setup();
    const datasets = createFixtureDatasetSource();
    const orders = datasets.stored.get('orders')!;
    // Saved when the source called the amount TOTAL; it now calls it AMOUNT, and has ORDERDATE too.
    orders.definition = {
      ...orders.definition,
      columns: [
        { name: 'ORDERNUMBER', table: 'ORDERS', type: 'INTEGER', label: 'Order' },
        { name: 'TOTAL', table: 'ORDERS', sourceName: 'TOTAL', type: 'DECIMAL', label: 'Order total', format: '#,##0.00' },
        { name: 'STATUS', table: 'ORDERS', type: 'STRING', hidden: true },
      ],
      excludedColumns: [{ table: 'ORDERS', sourceName: 'CUSTOMERNUMBER' }],
      model: { dimensions: [{ name: 'Status', levels: ['STATUS'] }], measures: [{ name: 'Sales', column: 'TOTAL', aggregation: 'SUM' }] },
    };
    await open('/datasets/orders', datasets);
    await user.click(await screen.findByRole('button', { name: 'Preview data' }));

    const changes = await screen.findByRole('region', { name: 'The source changed' });
    expect(changes).toHaveTextContent('Used by measure "Sales"');
    expect(within(changes).getByLabelText('What became of TOTAL')).toHaveValue('');
    expect(screen.getByRole('button', { name: 'Next' })).toBeDisabled();
    expect(screen.getByText('Choose what became of each column that is no longer in the source.')).toBeInTheDocument();

    await user.click(within(changes).getByRole('button', { name: 'Use the suggested renames' }));
    expect(within(changes).getByLabelText('What became of TOTAL')).toHaveValue('AMOUNT');
    expect(screen.getByText('Was TOTAL')).toBeInTheDocument();
    // ORDERDATE is new and offered; CUSTOMERNUMBER was left out before and stays out.
    expect(screen.getByRole('checkbox', { name: 'Keep ORDERDATE' })).toBeChecked();
    expect(screen.getByRole('checkbox', { name: 'Keep ORDERDATE' }).closest('tr')).toHaveTextContent('New');
    expect(screen.getByRole('checkbox', { name: 'Keep CUSTOMERNUMBER' })).not.toBeChecked();
    expect(screen.getByRole('checkbox', { name: 'Hide STATUS from report authors' })).toBeChecked();

    await user.click(screen.getByRole('button', { name: 'Next' }));
    await user.click(screen.getByRole('button', { name: 'Next' }));
    await user.click(screen.getByRole('button', { name: 'Save as draft' }));

    await waitFor(() => expect(datasets.calls).toContain('update orders'));
    await waitFor(() => expect(datasets.stored.get('orders')!.definition.excludedColumns).toEqual([{ table: 'ORDERS', sourceName: 'CUSTOMERNUMBER' }]));
    const saved = datasets.stored.get('orders')!.definition;
    expect(saved.columns).toEqual([
      { name: 'ORDERNUMBER', table: 'ORDERS', sourceName: 'ORDERNUMBER', type: 'INTEGER', label: 'Order' },
      { name: 'ORDERDATE', table: 'ORDERS', sourceName: 'ORDERDATE', type: 'DATE' },
      { name: 'STATUS', table: 'ORDERS', sourceName: 'STATUS', type: 'STRING', hidden: true },
      { name: 'TOTAL', table: 'ORDERS', sourceName: 'AMOUNT', type: 'DECIMAL', label: 'Order total', format: '#,##0.00' },
    ]);
    expect(saved.model).toEqual({ dimensions: [{ name: 'Status', levels: ['STATUS'] }], measures: [{ name: 'Sales', column: 'TOTAL', aggregation: 'SUM' }] });
  });

  it('profiles each column in the columns step and says what to check, with examples', async () => {
    const user = userEvent.setup();
    const datasets = createFixtureDatasetSource();
    datasets.profiles.set('orders', {
      rows: 100000,
      truncated: false,
      typesFrom: 'FILE',
      columns: [
        {
          name: 'ORDERDATE',
          table: 'ORDERS',
          type: 'DATE',
          values: 100000,
          empty: 0,
          distinct: 365,
          typeConfidence: 0.88,
          min: '2026-01-01',
          max: '2026-12-31',
          histogram: { kind: 'RANGE', bins: [{ from: 20454, to: 20490, count: 40 }, { from: 20490, to: 20819, count: 60 }] },
          problems: [{ kind: 'TYPE_MISMATCH', share: 0.12, examples: [{ value: 'N/A', line: 126 }, { value: 'soon', line: 140 }] }],
        },
        { name: 'STATUS', table: 'ORDERS', type: 'STRING', values: 100000, empty: 60000, distinct: 4, minLength: 6, maxLength: 9, problems: [{ kind: 'MOSTLY_EMPTY', share: 0.6 }] },
      ],
    });
    await open('/datasets/orders', datasets);
    await user.click(await screen.findByRole('button', { name: 'Preview data' }));
    await screen.findByRole('region', { name: 'First rows' });

    const date = await screen.findByRole('list', { name: 'What to check in ORDERDATE' });
    expect(date).toHaveTextContent('12% of values don\'t read as Date, such as "N/A" (line 126), "soon" (line 140)');
    const row = screen.getByRole('checkbox', { name: 'Keep ORDERDATE' }).closest('tr')!;
    expect(row).toHaveTextContent('0% empty · 365 distinct · 2026-01-01 to 2026-12-31');
    expect(within(row).getByRole('img', { name: 'Distribution of ORDERDATE' })).toBeInTheDocument();
    expect(screen.getByRole('list', { name: 'What to check in STATUS' })).toHaveTextContent('Mostly empty: 60% of values');
    expect(datasets.calls).toContain('profile orders');

    // Read as text instead, the dates that didn't parse are no longer a problem.
    await user.click(screen.getByRole('checkbox', { name: 'Keep ORDERDATE' }));
    await user.selectOptions(screen.getByLabelText('Type of ORDERDATE'), 'Text');
    expect(screen.queryByRole('list', { name: 'What to check in ORDERDATE' })).not.toBeInTheDocument();
  });

  it('says what to fix in the model before going on', async () => {
    const user = userEvent.setup();
    const { datasets } = await open('/datasets/new');
    await user.type(await screen.findByLabelText('Name'), 'Big orders');
    await user.click(screen.getByRole('radio', { name: 'SQL query' }));
    await user.selectOptions(await screen.findByLabelText('Connection'), 'SampleData');
    await user.type(screen.getByLabelText('Query'), 'SELECT * FROM ORDERS');
    await user.click(screen.getByRole('button', { name: 'Preview data' }));
    await screen.findByRole('region', { name: 'First rows' });
    await user.click(screen.getByRole('button', { name: 'Next' }));

    await user.clear(screen.getByRole('textbox', { name: 'Name of dimension 1' }));
    await user.clear(screen.getByRole('textbox', { name: 'Name of measure 1' }));
    await user.type(screen.getByRole('textbox', { name: 'Name of measure 1' }), 'status');
    await user.click(screen.getByRole('button', { name: 'Add measure' }));
    await user.selectOptions(screen.getByRole('combobox', { name: 'Column of 2' }), 'STATUS');
    await user.selectOptions(screen.getByRole('combobox', { name: 'Total of 2' }), 'Sum');
    await user.click(screen.getByRole('button', { name: 'Next' }));

    expect(screen.getByText('Fix the marked fields to continue.')).toBeInTheDocument();
    expect(screen.getByRole('textbox', { name: 'Name of dimension 1' })).toHaveAccessibleDescription('Give it a name');
    expect(screen.getByRole('textbox', { name: 'Name of dimension 2' })).not.toHaveAccessibleDescription();
    expect(screen.getByRole('textbox', { name: 'Name of measure 1' })).toHaveAccessibleDescription('Another one has this name');
    expect(screen.getByRole('textbox', { name: 'Name of measure 2' })).toHaveAccessibleDescription('Give it a name');
    expect(screen.getByRole('combobox', { name: 'Column of 2' })).toHaveAccessibleDescription('Only numbers can be summed or averaged');

    await user.click(screen.getByRole('button', { name: 'Start from the suggestion' }));
    await user.click(screen.getByRole('button', { name: 'Next' }));
    expect(screen.getByRole('button', { name: 'Publish' })).toBeInTheDocument();
    expect(datasets.calls).not.toContain('update big-orders');
  });

  it('shows what the server refused, and keeps the draft to fix', async () => {
    const user = userEvent.setup();
    const datasets = createFixtureDatasetSource();
    datasets.failNextSample = new DatasetError(422, 'validation-failed', 'The source\'s sql must be a query (SELECT, WITH or VALUES)', 'source.sql', [
      { path: 'source.sql', message: 'must be a query (SELECT, WITH or VALUES)' },
    ]);
    await open('/datasets/orders', datasets);

    expect(await screen.findByLabelText('Name')).toHaveValue('Orders');
    expect(await screen.findByRole('checkbox', { name: 'ORDERS' })).toBeChecked();
    await user.click(screen.getByRole('button', { name: 'Preview data' }));
    expect(await screen.findByRole('alert')).toHaveTextContent('must be a query');

    await user.click(screen.getByRole('button', { name: 'Preview data' }));
    await screen.findByRole('region', { name: 'First rows' });
    // Columns chosen before stay chosen; the rest start unticked.
    expect(screen.getByRole('checkbox', { name: 'Keep ORDERNUMBER' })).toBeChecked();
    expect(screen.getByRole('checkbox', { name: 'Keep STATUS' })).not.toBeChecked();
  });

  it('picks tables from what the connection lists, and falls back to typing when it cannot list them', async () => {
    const user = userEvent.setup();
    const { datasets } = await open('/datasets/new');
    await user.type(await screen.findByLabelText('Name'), 'Sales');
    await user.click(screen.getByRole('radio', { name: 'Database tables' }));
    expect(screen.getByText('Choose a connection to see its tables.')).toBeInTheDocument();

    await user.selectOptions(await screen.findByLabelText('Connection'), 'SampleData');
    const group = await screen.findByRole('group', { name: 'Tables' });
    expect(within(group).getByText('None selected', { exact: false })).toBeInTheDocument();
    await user.type(within(group).getByRole('searchbox', { name: 'Filter tables' }), 'order');
    expect(within(group).getAllByRole('checkbox').map((c) => c.closest('label')!.textContent)).toEqual(['ORDERDETAILS', 'ORDERS', 'BIG_ORDERSView']);
    await user.click(within(group).getByRole('checkbox', { name: 'ORDERS' }));
    await user.click(within(group).getByRole('checkbox', { name: 'ORDERDETAILS' }));
    expect(within(group).getByText('2 selected', { exact: false })).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: 'Preview data' }));
    await screen.findByRole('region', { name: 'First rows' });
    expect(datasets.stored.get('sales')!.definition.source).toEqual({ type: 'TABLES', connection: 'SampleData', tables: ['ORDERS', 'ORDERDETAILS'] });

    await user.click(screen.getByRole('button', { name: 'Back' }));
    await user.selectOptions(screen.getByLabelText('Connection'), 'AgileBI');
    const typed = await screen.findByRole('textbox', { name: 'Tables' });
    expect(typed).toHaveValue('ORDERS, ORDERDETAILS');
    expect(screen.getByText(/Couldn't list this connection's tables: .*connection "AgileBI" is down\. Type their names instead\./)).toBeInTheDocument();
  });

  it('joins several tables as a star, then models and publishes them', async () => {
    const user = userEvent.setup();
    const { datasets } = await open('/datasets/new');
    await user.type(await screen.findByLabelText('Name'), 'Orders by customer');
    await user.click(screen.getByRole('radio', { name: 'Database tables' }));
    await user.selectOptions(await screen.findByLabelText('Connection'), 'SampleData');
    const group = await screen.findByRole('group', { name: 'Tables' });
    await user.click(within(group).getByRole('checkbox', { name: 'ORDERS' }));
    await user.click(within(group).getByRole('checkbox', { name: 'CUSTOMERS' }));
    await user.click(screen.getByRole('button', { name: 'Preview data' }));
    await screen.findByRole('region', { name: 'First rows' });

    // The join is guessed from the column both tables have.
    const joins = screen.getByRole('region', { name: 'Joins' });
    expect(within(joins).getByRole('combobox', { name: 'ORDERS column joined to CUSTOMERS' })).toHaveValue('CUSTOMERNUMBER');
    expect(within(joins).getByRole('combobox', { name: 'CUSTOMERS column' })).toHaveValue('CUSTOMERNUMBER');
    await user.selectOptions(within(joins).getByRole('combobox', { name: 'CUSTOMERS column' }), '');
    await user.click(screen.getByRole('button', { name: 'Next' }));
    expect(within(joins).getByRole('combobox', { name: 'CUSTOMERS column' })).toHaveAccessibleDescription('Choose a column');
    await user.selectOptions(within(joins).getByRole('combobox', { name: 'CUSTOMERS column' }), 'CUSTOMERNUMBER');
    await user.click(within(joins).getByRole('checkbox', { name: 'Keep ORDERS rows without a match in CUSTOMERS' }));
    await user.click(screen.getByRole('button', { name: 'Next' }));

    // Measures come from the fact table only.
    expect(screen.getAllByRole('textbox', { name: /^Name of measure/ }).map((e) => (e as HTMLInputElement).value)).toEqual(['AMOUNT']);
    await user.click(screen.getByRole('button', { name: 'Next' }));
    await user.click(screen.getByRole('button', { name: 'Publish' }));
    expect(await screen.findByText('Published as "Orders by customer"')).toBeInTheDocument();

    const saved = datasets.stored.get('orders-by-customer')!.definition;
    expect(saved.relationships).toEqual([
      { fromTable: 'ORDERS', fromColumn: 'CUSTOMERNUMBER', toTable: 'CUSTOMERS', toColumn: 'CUSTOMERNUMBER', joinType: 'LEFT_OUTER', cardinality: 'MANY_TO_ONE' },
    ]);
    expect(datasets.calls).toContain('publish orders-by-customer');
  });

  it('joins a snowflake: suggestions from the database, a diagram, and a circular join named before publishing', async () => {
    const user = userEvent.setup();
    const { datasets } = await open('/datasets/new');
    await user.type(await screen.findByLabelText('Name'), 'Orders by sales rep');
    await user.click(screen.getByRole('radio', { name: 'Database tables' }));
    await user.selectOptions(await screen.findByLabelText('Connection'), 'SampleData');
    const group = await screen.findByRole('group', { name: 'Tables' });
    for (const table of ['ORDERS', 'CUSTOMERS', 'EMPLOYEES']) await user.click(within(group).getByRole('checkbox', { name: table }));
    await user.click(screen.getByRole('button', { name: 'Preview data' }));
    await screen.findByRole('region', { name: 'First rows' });
    const joins = screen.getByRole('region', { name: 'Joins' });

    // No column in common with what is already joined: the guess leaves the employees' join to choose.
    expect(within(joins).getByRole('combobox', { name: 'Table EMPLOYEES is looked up from' })).toHaveValue('ORDERS');
    await user.click(within(joins).getByRole('button', { name: 'Suggest joins' }));
    const suggested = await within(joins).findByRole('list', { name: 'Suggested joins' });
    expect(suggested).toHaveTextContent("CUSTOMERS.SALESREPEMPLOYEENUMBER → EMPLOYEES.EMPLOYEENUMBERNamed like EMPLOYEES's key");
    await user.click(within(suggested).getByRole('button', { name: 'Use the join of EMPLOYEES' }));
    expect(within(joins).getByRole('combobox', { name: 'Table EMPLOYEES is looked up from' })).toHaveValue('CUSTOMERS');
    expect(within(joins).getByRole('combobox', { name: 'CUSTOMERS column joined to EMPLOYEES' })).toHaveValue('SALESREPEMPLOYEENUMBER');

    // The diagram: the fact table, then each table one step further than the one it is looked up from.
    const diagram = within(joins).getByRole('list', { name: 'Join diagram' });
    expect(within(diagram).getByRole('button', { name: 'ORDERS, the fact table' })).toBeDisabled();
    const employees = within(diagram).getByRole('button', { name: /^EMPLOYEES: edit its join\. CUSTOMERS\.SALESREPEMPLOYEENUMBER to EMPLOYEES\.EMPLOYEENUMBER/ });
    await user.click(employees);
    expect(within(joins).getByRole('combobox', { name: 'Table EMPLOYEES is looked up from' })).toHaveFocus();

    // Customers looked up from employees too: round in a circle, named before publishing.
    await user.selectOptions(within(joins).getByRole('combobox', { name: 'Table CUSTOMERS is looked up from' }), 'EMPLOYEES');
    await user.click(screen.getByRole('button', { name: 'Next' }));
    expect(within(joins).getByRole('combobox', { name: 'Table CUSTOMERS is looked up from' })).toHaveAccessibleDescription(
      'These tables join in a circle: CUSTOMERS \u2192 EMPLOYEES \u2192 CUSTOMERS. Look one of them up from the fact table instead',
    );
    await user.selectOptions(within(joins).getByRole('combobox', { name: 'Table CUSTOMERS is looked up from' }), 'ORDERS');
    await user.selectOptions(within(joins).getByRole('combobox', { name: 'ORDERS column joined to CUSTOMERS' }), 'CUSTOMERNUMBER');
    await user.click(screen.getByRole('button', { name: 'Next' }));
    await user.click(screen.getByRole('button', { name: 'Next' }));
    await user.click(screen.getByRole('button', { name: 'Publish' }));
    expect(await screen.findByText('Published as "Orders by sales rep"')).toBeInTheDocument();

    expect(datasets.stored.get('orders-by-sales-rep')!.definition.relationships).toEqual([
      { fromTable: 'ORDERS', fromColumn: 'CUSTOMERNUMBER', toTable: 'CUSTOMERS', toColumn: 'CUSTOMERNUMBER', joinType: 'INNER', cardinality: 'MANY_TO_ONE' },
      { fromTable: 'CUSTOMERS', fromColumn: 'SALESREPEMPLOYEENUMBER', toTable: 'EMPLOYEES', toColumn: 'EMPLOYEENUMBER', joinType: 'INNER', cardinality: 'MANY_TO_ONE' },
    ]);
  });

  it('uses a table again under another name, which joins as a table of its own', async () => {
    const user = userEvent.setup();
    const { datasets } = await open('/datasets/new');
    await user.type(await screen.findByLabelText('Name'), 'Orders by rep and manager');
    await user.click(screen.getByRole('radio', { name: 'Database tables' }));
    await user.selectOptions(await screen.findByLabelText('Connection'), 'SampleData');
    const group = await screen.findByRole('group', { name: 'Tables' });
    for (const table of ['ORDERS', 'CUSTOMERS', 'EMPLOYEES']) await user.click(within(group).getByRole('checkbox', { name: table }));

    await user.selectOptions(within(group).getByRole('combobox', { name: 'Table' }), 'EMPLOYEES');
    await user.type(within(group).getByRole('textbox', { name: 'New name' }), '2nd');
    await user.click(within(group).getByRole('button', { name: 'Add' }));
    expect(within(group).getByRole('textbox', { name: 'New name' })).toHaveAccessibleDescription(
      'Use letters, digits and underscores, not starting with a digit',
    );
    await user.clear(within(group).getByRole('textbox', { name: 'New name' }));
    await user.type(within(group).getByRole('textbox', { name: 'New name' }), 'MANAGER{Enter}');
    expect(within(group).getByRole('list', { name: 'Use a table again under another name' })).toHaveTextContent('MANAGERanother name for EMPLOYEES');
    // Another name, removed again.
    await user.type(within(group).getByRole('textbox', { name: 'New name' }), 'SPARE{Enter}');
    await user.click(within(group).getByRole('button', { name: 'Remove SPARE' }));
    expect(within(group).getByRole('list', { name: 'Use a table again under another name' })).not.toHaveTextContent('SPARE');

    await user.click(screen.getByRole('button', { name: 'Preview data' }));
    await screen.findByRole('region', { name: 'First rows' });
    const joins = screen.getByRole('region', { name: 'Joins' });
    // The manager is a table of its own: looked up from the sales rep's row.
    await user.selectOptions(within(joins).getByRole('combobox', { name: 'Table MANAGER is looked up from' }), 'EMPLOYEES');
    expect(within(joins).getByRole('combobox', { name: 'MANAGER column' })).toBeInTheDocument();
    const saved = datasets.stored.get('orders-by-rep-and-manager')!.definition;
    expect(saved.source).toMatchObject({ tables: ['ORDERS', 'CUSTOMERS', 'EMPLOYEES', 'MANAGER'], aliases: { MANAGER: 'EMPLOYEES' } });
  });

  it('refuses an alias named like a chosen table or a word SQL reserves, and a table named like an alias (CWBA-192)', async () => {
    const user = userEvent.setup();
    await open('/datasets/new');
    await user.click(await screen.findByRole('radio', { name: 'Database tables' }));
    await user.selectOptions(await screen.findByLabelText('Connection'), 'SampleData');
    const group = await screen.findByRole('group', { name: 'Tables' });
    await user.click(within(group).getByRole('checkbox', { name: 'ORDERS' }));

    const name = screen.getByRole('textbox', { name: 'New name' });
    await user.type(name, 'orders');
    await user.click(screen.getByRole('button', { name: 'Add' }));
    expect(name).toHaveAccessibleDescription('Another table already has this name');
    await user.clear(name);
    await user.type(name, 'order');
    await user.click(screen.getByRole('button', { name: 'Add' }));
    expect(name).toHaveAccessibleDescription('SQL reserves this word; choose another name, such as ORDER_DATE rather than ORDER');

    // An alias named like a table that isn't chosen yet: that table can't then be chosen too.
    await user.clear(name);
    await user.type(name, 'CUSTOMERS');
    await user.click(screen.getByRole('button', { name: 'Add' }));
    expect(screen.getByText('another name for ORDERS')).toBeInTheDocument();
    await user.click(within(group).getByRole('checkbox', { name: 'CUSTOMERS' }));
    expect(screen.getByRole('alert')).toHaveTextContent('CUSTOMERS is already another name for a table here; remove that name first');
    expect(within(group).getByRole('checkbox', { name: 'CUSTOMERS' })).not.toBeChecked();
    expect(within(group).getByRole('checkbox', { name: 'ORDERS' })).toBeChecked();
  });

  it('shows a background load\'s progress, and can stop it', async () => {
    const user = userEvent.setup();
    const datasets = createFixtureDatasetSource();
    datasets.loadSteps = 50;
    await open('/datasets/regional-sales', datasets);
    await user.click(await screen.findByRole('button', { name: 'Preview data' }));
    await screen.findByRole('region', { name: 'First rows' });
    await user.click(screen.getByRole('button', { name: 'Next' }));
    await user.click(screen.getByRole('button', { name: 'Next' }));
    await user.click(screen.getByRole('button', { name: 'Publish' }));

    expect(await screen.findByText(/Checked 2,000 rows, loaded 1,000…/, undefined, { timeout: 3000 })).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: 'Stop loading' }));
    expect(await screen.findByText("Loading stopped. The columns are saved; the file wasn't loaded.", undefined, { timeout: 3000 })).toBeInTheDocument();
    expect(datasets.calls).toContain('cancel load regional-sales');
    expect(datasets.calls).not.toContain('stage regional-sales');
    expect(datasets.calls).not.toContain('publish regional-sales');
    expect(screen.getByRole('button', { name: 'Publish' })).toBeEnabled();
  });
});
