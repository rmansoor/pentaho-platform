/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { describe, expect, it } from 'vitest';
import { fireEvent, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { renderApp } from '../../test/render-app';
import { createFixtureRepoSource } from '../../api/mock/repo-fixture';
import { createFixtureSchedulerSource } from '../../api/mock/scheduler-fixture';
import { createFixtureDataSourceSource } from '../../api/mock/datasource-fixture';
import { createFixtureAdminSource } from '../../api/mock/admin-fixture';
import { SAMPLE_PORTAL } from '../../api/mock/plugin-fixture';
import { connectionBody, describeTest, type Connector } from '../../api/datasources';

const open = (ds = createFixtureDataSourceSource()) =>
  renderApp('/datasources', createFixtureRepoSource(), createFixtureSchedulerSource(), ds).then((r) => ({ ...r, ds }));

describe('Database connection editor', () => {
  it('creates a connection after a successful test', async () => {
    const user = userEvent.setup();
    const { ds } = await open();
    await user.click(await screen.findByRole('button', { name: 'New database connection' }));
    const sheet = await screen.findByRole('dialog', { name: 'New database connection' });

    // No type is chosen at first (CWBA-785, C3); picking one fills in its default port.
    const type = await within(sheet).findByLabelText('Database type');
    expect(type).toHaveValue('');
    expect(within(type).getByRole('option', { name: 'Choose a database type' })).toBeDisabled();
    await user.selectOptions(within(sheet).getByLabelText('Database type'), 'POSTGRESQL');
    expect(within(sheet).getByLabelText('Port')).toHaveValue('5432');

    await user.type(within(sheet).getByLabelText('Connection name'), 'Warehouse');
    await user.clear(within(sheet).getByLabelText('Server (host name)'));
    await user.type(within(sheet).getByLabelText('Server (host name)'), 'db.example.com');
    await user.type(within(sheet).getByLabelText('Database name'), 'dw');
    await user.type(within(sheet).getByLabelText('User name'), 'etl');
    await user.type(within(sheet).getByLabelText('Password'), 's3cret');

    await user.click(within(sheet).getByRole('button', { name: 'Test connection' }));
    expect(await within(sheet).findByText('Connected to "dw".')).toBeInTheDocument();

    await user.click(within(sheet).getByRole('button', { name: 'Create connection' }));
    expect(await screen.findByText('Created connection "Warehouse"')).toBeInTheDocument();
    expect(ds.saved[0]).toMatchObject({
      name: 'Warehouse',
      accessType: 'NATIVE',
      hostname: 'db.example.com',
      databasePort: '5432',
      databaseName: 'dw',
      username: 'etl',
      password: 's3cret',
      databaseType: { shortName: 'POSTGRESQL', name: 'PostgreSQL' },
    });
    await waitFor(() => expect(within(screen.getByRole('list', { name: 'Databases and models' })).getByText('Warehouse')).toBeInTheDocument());
  });

  it('marks what is missing at the field when Test or Create is pressed too early (CWBA-785)', async () => {
    const user = userEvent.setup();
    const { ds } = await open();
    await user.click(await screen.findByRole('button', { name: 'New database connection' }));
    const sheet = await screen.findByRole('dialog', { name: 'New database connection' });
    const name = within(sheet).getByLabelText('Connection name');
    expect(name).not.toHaveAttribute('aria-invalid');

    await user.click(within(sheet).getByRole('button', { name: 'Test connection' }));
    expect(name).toHaveAttribute('aria-invalid', 'true');
    expect(name).toHaveAccessibleDescription('Give the connection a name');
    expect(name).toHaveFocus();

    await user.type(name, 'Warehouse');
    await user.click(within(sheet).getByRole('button', { name: 'Create connection' }));
    const type = within(sheet).getByLabelText('Database type');
    expect(type).toHaveAttribute('aria-invalid', 'true');
    expect(type).toHaveAccessibleDescription('Choose a database type');
    expect(type).toHaveFocus();

    await user.selectOptions(type, 'HYPERSONIC');
    await user.click(within(sheet).getByRole('button', { name: 'Create connection' }));
    const database = within(sheet).getByLabelText('Database name');
    expect(database).toHaveAttribute('aria-invalid', 'true');
    expect(database).toHaveAccessibleDescription('Enter the database name');
    expect(database).toHaveFocus();
    expect(name).not.toHaveAttribute('aria-invalid');
    expect(ds.saved).toHaveLength(0);
  });

  it('says so in words when the test fails', async () => {
    const user = userEvent.setup();
    await open();
    await user.click(await screen.findByRole('button', { name: 'New database connection' }));
    const sheet = await screen.findByRole('dialog', { name: 'New database connection' });
    await user.type(within(sheet).getByLabelText('Connection name'), 'Broken');
    await user.selectOptions(within(sheet).getByLabelText('Database type'), 'HYPERSONIC');
    await user.type(within(sheet).getByLabelText('Database name'), 'x');
    await user.click(within(sheet).getByRole('button', { name: 'Test connection' }));
    expect(await within(sheet).findByText("Couldn't connect: no database answers at localhost:9001. Check the server and port.")).toBeInTheDocument();
  });

  it('edits a JNDI connection, keeping fields the form does not show', async () => {
    const user = userEvent.setup();
    const { ds } = await open();
    await user.click(await screen.findByRole('button', { name: 'Edit SampleData' }));
    const sheet = await screen.findByRole('dialog', { name: 'Edit "SampleData"' });

    expect(await within(sheet).findByRole('radio', { name: 'JNDI' })).toBeChecked();
    expect(within(sheet).getByLabelText('JNDI name')).toHaveValue('SampleData');
    expect(within(sheet).getByLabelText('Connection name')).toBeDisabled();
    await user.clear(within(sheet).getByLabelText('JNDI name'));
    await user.type(within(sheet).getByLabelText('JNDI name'), 'SampleDataV2');
    await user.click(within(sheet).getByRole('button', { name: 'Save' }));

    expect(await screen.findByText('Saved connection "SampleData"')).toBeInTheDocument();
    expect(ds.saved[0]).toMatchObject({ databaseName: 'SampleDataV2', accessType: 'JNDI', attributes: { keep: 'me' }, hostname: '' });
  });

  it('is offered from the New menu too', async () => {
    const user = userEvent.setup();
    await open();
    await screen.findAllByRole('button', { name: /^New/ });
    await user.click(screen.getAllByRole('button', { name: /^New/ }).find((b) => b.getAttribute('aria-haspopup') === 'menu')!);
    await user.click(screen.getByRole('menuitem', { name: 'Database connection' }));
    expect(await screen.findByRole('dialog', { name: 'New database connection' })).toBeInTheDocument();
  });
});

// CWBA-1037: PostgreSQL and Hypersonic installed both as a built-in type and as a connector
function withTwins() {
  const ds = createFixtureDataSourceSource();
  const types = ds.databaseTypes.bind(ds);
  const connectors = ds.connectors!.bind(ds);
  const twin = (id: string, name: string): Connector => ({
    id,
    name,
    description: '',
    category: 'database',
    kind: 'jdbc',
    type: `CONNECTOR_${id.toUpperCase()}`,
    icon: null,
    capabilities: ['read', 'test'],
    properties: [{ name: 'database', label: 'Database', type: 'string' as const, required: true, secret: false, default: null, values: null, group: 'basic', showWhen: null, help: null }],
  });
  ds.databaseTypes = async (...a: Parameters<typeof types>) => [
    ...(await types(...a)),
    { name: 'PostgreSQL', shortName: 'CONNECTOR_POSTGRESQL', accessTypes: ['NATIVE'] },
    { name: 'Hypersonic', shortName: 'CONNECTOR_HSQLDB', accessTypes: ['NATIVE'] },
  ];
  ds.connectors = async (...a: Parameters<typeof connectors>) => [...(await connectors(...a)), twin('postgresql', 'PostgreSQL'), twin('hsqldb', 'Hypersonic')];
  return ds;
}

describe('one entry per database (CWBA-1037)', () => {
  it('lists PostgreSQL once, as its connector, with a switch to the built-in driver', async () => {
    const user = userEvent.setup();
    await open(withTwins());
    await user.click(await screen.findByRole('button', { name: 'New database connection' }));
    const sheet = await screen.findByRole('dialog', { name: 'New database connection' });
    const type = await within(sheet).findByLabelText('Database type');
    await waitFor(() => expect(within(type).getAllByRole('option', { name: 'PostgreSQL' })).toHaveLength(1));
    expect(within(type).getByRole('option', { name: 'PostgreSQL' })).toHaveValue('CONNECTOR_POSTGRESQL');
    expect(within(sheet).queryByLabelText(/built-in driver/)).toBeNull();

    await user.selectOptions(type, 'CONNECTOR_POSTGRESQL');
    const builtIn = within(sheet).getByRole('checkbox', { name: /Use the server's built-in driver/ });
    expect(builtIn).not.toBeChecked();
    await user.click(builtIn);
    expect(type).toHaveValue('POSTGRESQL');
    expect(within(type).getByRole('option', { name: 'PostgreSQL (built-in driver)' })).toBeInTheDocument();
    expect(within(sheet).getByLabelText('Port')).toHaveValue('5432');
    await user.click(within(sheet).getByRole('checkbox', { name: /Use the server's built-in driver/ }));
    expect(type).toHaveValue('CONNECTOR_POSTGRESQL');
  });

  it('opens a connection made with the built-in type as it is, the box ticked', async () => {
    const user = userEvent.setup();
    await open(withTwins());
    await user.click(await screen.findByRole('button', { name: 'Edit SampleData' }));
    const sheet = await screen.findByRole('dialog', { name: 'Edit "SampleData"' });
    const type = await within(sheet).findByLabelText('Database type');
    await waitFor(() => expect(type).toHaveValue('HYPERSONIC'));
    expect(within(type).getByRole('option', { name: 'Hypersonic (built-in driver)' })).toBeInTheDocument();
    expect(within(sheet).getByRole('checkbox', { name: /Use the server's built-in driver/ })).toBeChecked();
    expect(within(sheet).getByRole('radio', { name: 'JNDI' })).toBeChecked();
  });

  it('shows no switch for a database with only one way in', async () => {
    const user = userEvent.setup();
    await open();
    await user.click(await screen.findByRole('button', { name: 'New database connection' }));
    const sheet = await screen.findByRole('dialog', { name: 'New database connection' });
    await user.selectOptions(await within(sheet).findByLabelText('Database type'), 'POSTGRESQL');
    expect(within(sheet).queryByRole('checkbox', { name: /built-in driver/ })).toBeNull();
  });
});

describe('connectionBody', () => {
  it('blanks the password when unchanged so the server keeps the saved one', () => {
    const body = JSON.parse(
      connectionBody(
        { name: 'A', typeShortName: 'POSTGRESQL', access: 'NATIVE', host: 'h', port: '5432', database: 'd', username: 'u', password: '', raw: { id: 'x', extraOptions: { a: '1' } } },
        [{ name: 'PostgreSQL', shortName: 'POSTGRESQL', accessTypes: ['NATIVE'] }],
      ),
    );
    expect(body).toMatchObject({ id: 'x', password: '', extraOptions: { a: '1' }, databaseType: { name: 'PostgreSQL' } });
  });
});

describe('a connection\'s files (CWBA-1370)', () => {
  const listed = () => createFixtureDataSourceSource([{ kind: 'jdbc', id: 'Memory', detail: 'H2 (test connector)' }]);
  const withFiles = () => {
    const ds = listed();
    const connectors = ds.connectors!.bind(ds);
    ds.connectors = async (...a: Parameters<typeof connectors>) =>
      (await connectors(...a)).map((c) => (c.id === 'h2' ? { ...c, capabilities: [...c.capabilities, 'files'] } : c));
    return ds;
  };

  it('shows the Files section when editing a saved connection whose connector takes files', async () => {
    const user = userEvent.setup();
    await open(withFiles());
    await user.click(await screen.findByRole('button', { name: 'Edit Memory' }));
    const sheet = await screen.findByRole('dialog', { name: 'Edit "Memory"' });
    expect(await within(sheet).findByRole('heading', { name: 'Files' })).toBeInTheDocument();
    // no files folder saved yet: it says how to get one, and asks the server nothing
    expect(within(sheet).getByText(/Set a files folder in the settings above/)).toBeInTheDocument();
    expect(within(sheet).getByText('Can: read, write, test the connection, upload files')).toBeInTheDocument();
  });

  it('shows no Files section for other connectors', async () => {
    const user = userEvent.setup();
    await open(listed());
    await user.click(await screen.findByRole('button', { name: 'Edit Memory' }));
    const sheet = await screen.findByRole('dialog', { name: 'Edit "Memory"' });
    expect(await within(sheet).findByLabelText('Database *')).toHaveValue('mem1');
    expect(within(sheet).queryByRole('heading', { name: 'Files' })).toBeNull();
  });
});

// CWBA-1420: a new connection starts with the connector's own host and port, not the form's `localhost`
function withGoogle(items?: Parameters<typeof createFixtureDataSourceSource>[0]) {
  const ds = createFixtureDataSourceSource(items);
  const types = ds.databaseTypes.bind(ds);
  const connectors = ds.connectors!.bind(ds);
  const prop = (name: string, label: string, def: string | number | null, group: 'basic' | 'advanced', required = true) =>
    ({ name, label, type: 'string' as const, required, secret: false, default: def, values: null, group, showWhen: null, help: null });
  const google = (id: string, name: string, host: string): Connector => ({
    id,
    name,
    description: '',
    category: 'database',
    kind: 'jdbc',
    type: `CONNECTOR_${id.toUpperCase().replace(/-/g, '_')}`,
    icon: null,
    capabilities: ['read', 'test'],
    properties: [prop('host', 'Endpoint host', host, 'advanced'), prop('port', 'Endpoint port', 443, 'advanced'), prop('database', 'Project ID', null, 'basic')],
  });
  ds.databaseTypes = async (...a: Parameters<typeof types>) => [
    ...(await types(...a)),
    { name: 'Google BigQuery (JDBC)', shortName: 'CONNECTOR_BIGQUERY_JDBC', accessTypes: ['NATIVE'] },
    { name: 'Google Cloud Spanner', shortName: 'CONNECTOR_SPANNER', accessTypes: ['NATIVE'] },
  ];
  ds.connectors = async (...a: Parameters<typeof connectors>) => [
    ...(await connectors(...a)),
    google('bigquery-jdbc', 'Google BigQuery (JDBC)', 'bigquery.googleapis.com'),
    google('spanner', 'Google Cloud Spanner', 'spanner.googleapis.com'),
  ];
  return ds;
}

describe('a new connection starts with the connector\'s host and port (CWBA-1420)', () => {
  const openNew = async (ds = withGoogle()) => {
    const user = userEvent.setup();
    await open(ds);
    await user.click(await screen.findByRole('button', { name: 'New database connection' }));
    const sheet = await screen.findByRole('dialog', { name: 'New database connection' });
    await within(sheet).findByLabelText('Database type');
    return { user, sheet, ds };
  };
  const choose = async (user: ReturnType<typeof userEvent.setup>, sheet: HTMLElement, value: string) => {
    await user.selectOptions(within(sheet).getByLabelText('Database type'), value);
    await within(sheet).findByLabelText(/^Endpoint host/, {}, { timeout: 3000 }).catch(() => undefined);
  };

  it('shows and saves Google\'s host and port for BigQuery and for Spanner', async () => {
    const { user, sheet } = await openNew();
    await choose(user, sheet, 'CONNECTOR_BIGQUERY_JDBC');
    expect(await within(sheet).findByLabelText(/^Endpoint host/)).toHaveValue('bigquery.googleapis.com');
    expect(within(sheet).getByLabelText(/^Endpoint port/)).toHaveValue('443');
    // an untouched form moves on to the next connector's host
    await choose(user, sheet, 'CONNECTOR_SPANNER');
    expect(await within(sheet).findByLabelText(/^Endpoint host/)).toHaveValue('spanner.googleapis.com');
  });

  it('saves the connector\'s host, not localhost', async () => {
    const { user, sheet, ds } = await openNew();
    await choose(user, sheet, 'CONNECTOR_BIGQUERY_JDBC');
    await user.type(within(sheet).getByLabelText('Connection name'), 'Google');
    await user.type(await within(sheet).findByLabelText('Project ID *'), 'my-project');
    await user.click(within(sheet).getByRole('button', { name: 'Create connection' }));
    await screen.findByText('Created connection "Google"');
    expect(ds.saved[0]).toMatchObject({ hostname: 'bigquery.googleapis.com', databasePort: '443' });
  });

  it('keeps a host the person typed when the type changes', async () => {
    const { user, sheet } = await openNew();
    await choose(user, sheet, 'CONNECTOR_BIGQUERY_JDBC');
    const host = await within(sheet).findByLabelText(/^Endpoint host/);
    fireEvent.change(host, { target: { value: 'localhost:9050' } });
    await choose(user, sheet, 'CONNECTOR_SPANNER');
    expect(await within(sheet).findByLabelText(/^Endpoint host/)).toHaveValue('localhost:9050');
  });

  it('puts the usual host back when the type changes to one without a host default and nothing was typed', async () => {
    const { user, sheet } = await openNew();
    await choose(user, sheet, 'CONNECTOR_BIGQUERY_JDBC');
    expect(await within(sheet).findByLabelText(/^Endpoint host/)).toHaveValue('bigquery.googleapis.com');
    await user.selectOptions(within(sheet).getByLabelText('Database type'), 'POSTGRESQL');
    expect(await within(sheet).findByLabelText('Server (host name)')).toHaveValue('localhost');
  });

  it('never changes the values of a saved connection being edited', async () => {
    const ds = withGoogle([{ kind: 'jdbc', id: 'Memory', detail: 'Google BigQuery (JDBC)' }]);
    const saved = await ds.getConnection('Memory');
    ds.getConnection = async () => ({ ...saved, typeShortName: 'CONNECTOR_BIGQUERY_JDBC', host: 'bq.internal.example', port: '8443' });
    const user = userEvent.setup();
    await open(ds);
    await user.click(await screen.findByRole('button', { name: 'Edit Memory' }));
    const sheet = await screen.findByRole('dialog', { name: 'Edit "Memory"' });
    expect(await within(sheet).findByLabelText(/^Endpoint host/)).toHaveValue('bq.internal.example');
    expect(within(sheet).getByLabelText(/^Endpoint port/)).toHaveValue('8443');
  });
});

// CWBA-1452: the form's own test of a file database names the file, not ""
describe('a file database says which file it connected to (CWBA-1452)', () => {
  it('names the file as typed', async () => {
    const ds = createFixtureDataSourceSource();
    const types = ds.databaseTypes.bind(ds);
    const connectors = ds.connectors!.bind(ds);
    ds.databaseTypes = async (...a: Parameters<typeof types>) => [...(await types(...a)), { name: 'SQLite', shortName: 'CONNECTOR_SQLITE', accessTypes: ['NATIVE'] }];
    ds.connectors = async (...a: Parameters<typeof connectors>) => [
      ...(await connectors(...a)),
      {
        id: 'sqlite', name: 'SQLite', description: '', category: 'database', kind: 'jdbc', type: 'CONNECTOR_SQLITE', icon: null, capabilities: ['read', 'test'],
        properties: [{ name: 'file', label: 'Database file', type: 'string' as const, required: true, secret: false, default: null, values: null, group: 'basic', showWhen: null, help: null }],
      } satisfies Connector,
    ];
    ds.testConnection = async (body) => describeTest(JSON.parse(body) as Record<string, unknown>, 200, { connected: true });
    const user = userEvent.setup();
    await open(ds);
    await user.click(await screen.findByRole('button', { name: 'New database connection' }));
    const sheet = await screen.findByRole('dialog', { name: 'New database connection' });
    await within(sheet).findByLabelText('Database type');
    await user.selectOptions(within(sheet).getByLabelText('Database type'), 'CONNECTOR_SQLITE');
    await user.type(within(sheet).getByLabelText('Connection name'), 'Local');
    await user.type(await within(sheet).findByLabelText(/^Database file/), 'sales/s.db');
    await user.click(within(sheet).getByRole('button', { name: 'Test connection' }));
    expect(await within(sheet).findByText('Connected to "sales/s.db".')).toBeInTheDocument();
  });
});

// CWBA-946: one list. Native connectors are in New database connection too; connectors the portal offers but that
// aren't installed are listed, disabled, for those who may manage plugins.
describe('one connection list (CWBA-946)', () => {
  const openNew = async (ds = createFixtureDataSourceSource(), admin = createFixtureAdminSource()) => {
    const user = userEvent.setup();
    await renderApp('/datasources', createFixtureRepoSource(), createFixtureSchedulerSource(), ds, admin);
    await user.click(await screen.findByRole('button', { name: 'New database connection' }));
    const sheet = await screen.findByRole('dialog', { name: 'New database connection' });
    const type = await within(sheet).findByLabelText('Database type');
    await waitFor(() => expect(within(type).queryByRole('option', { name: 'Shop API (test connector)' })).not.toBeNull());
    return { user, sheet, type, ds };
  };

  it('lists a native connector with the others and opens its own editor; saving makes a connector connection', async () => {
    const { user, sheet, type, ds } = await openNew();
    const group = within(type).getByRole('group', { name: 'Connector plugins' });
    expect(within(group).getByRole('option', { name: 'Shop API (test connector)' })).toBeEnabled();
    await user.selectOptions(within(sheet).getByLabelText('Database type'), within(group).getByRole('option', { name: 'Shop API (test connector)' }));
    const editor = await screen.findByRole('dialog', { name: 'New connector connection' });
    await waitFor(() => expect(screen.queryByRole('dialog', { name: 'New database connection' })).toBeNull());
    expect(within(editor).getByLabelText('Connector')).toHaveValue('shop');
    await user.type(within(editor).getByLabelText('Name'), 'Orders shop');
    await user.type(within(editor).getByLabelText(/^Host/), 'shop.example.com');
    await user.type(within(editor).getByLabelText(/^API token/), 'tok');
    await user.click(within(editor).getByRole('button', { name: 'Save' }));
    expect(await screen.findByText('Saved connector connection "Orders shop"')).toBeInTheDocument();
    expect((ds.connectorConnections as unknown as { sent: { name: string; connector: string }[] }).sent.at(-1)).toMatchObject({ name: 'Orders shop', connector: 'shop' });
    expect(ds.saved).toHaveLength(0);
  });

  it('keeps a JDBC type on the usual form', async () => {
    const { user, sheet } = await openNew();
    await user.selectOptions(within(sheet).getByLabelText('Database type'), 'POSTGRESQL');
    expect(within(sheet).getByLabelText('Port')).toHaveValue('5432');
    expect(screen.queryByRole('dialog', { name: 'New connector connection' })).toBeNull();
  });

  const offering = () =>
    createFixtureAdminSource({
      portal: {
        ...SAMPLE_PORTAL,
        offers: {
          ...SAMPLE_PORTAL.offers,
          available: [
            ...SAMPLE_PORTAL.offers.available,
            { id: 'connector-duckdb', name: 'DuckDB connector', installed: null, version: '0.2.1', channel: 'stable', size: 1, license: null, newerVersion: null, newerNotHere: [] },
            { id: 'connector-shop', name: 'Shop API (test connector)', installed: null, version: '1.0.0', channel: 'stable', size: 1, license: null, newerVersion: null, newerNotHere: [] },
          ],
        },
      },
    });

  it('lists connectors the portal offers but that are not installed, disabled, with a link to the catalog', async () => {
    const { type, sheet } = await openNew(createFixtureDataSourceSource(), offering());
    const notInstalled = await within(type).findByRole('group', { name: 'Not installed' });
    expect(within(notInstalled).getByRole('option', { name: 'DuckDB connector' })).toBeDisabled();
    // an installed connector is never listed as not installed; plugins that aren't connectors neither
    expect(within(notInstalled).queryByRole('option', { name: 'Shop API (test connector)' })).toBeNull();
    expect(within(notInstalled).queryByRole('option', { name: 'CDC Input' })).toBeNull();
    const link = within(sheet).getByRole('link', { name: 'Administration > Plugins from the portal' });
    expect(link.getAttribute('href')).toContain('/admin');
  });

  it('shows nothing extra when the server is not linked to the portal', async () => {
    const { type, sheet } = await openNew();
    expect(within(type).queryByRole('group', { name: 'Not installed' })).toBeNull();
    expect(within(sheet).queryByRole('link', { name: 'Administration > Plugins from the portal' })).toBeNull();
  });
});
