/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { describe, expect, it } from 'vitest';
import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { renderApp } from '../../test/render-app';
import { createFixtureRepoSource } from '../../api/mock/repo-fixture';
import { createFixtureSchedulerSource } from '../../api/mock/scheduler-fixture';
import { createFixtureDataSourceSource } from '../../api/mock/datasource-fixture';
import { createFixtureConnectorConnections, SHOP_CONNECTOR } from '../../api/mock/connector-connections-fixture';
import type { DataSourceSource } from '../../api/datasources';
import { createFixtureAdminSource } from '../../api/mock/admin-fixture';
import { createFixtureDatasetSource } from '../../api/mock/dataset-fixture';

/** The Data Sources page with the connector connections the test can watch (the API is a fake: nothing reaches a server). */
async function open(permissions = {}, connectorConnections: DataSourceSource['connectorConnections'] | null = createFixtureConnectorConnections()) {
  const dataSources = createFixtureDataSourceSource();
  if (connectorConnections) dataSources.connectorConnections = connectorConnections;
  else delete dataSources.connectorConnections;
  await renderApp('/datasources', createFixtureRepoSource({ user: 'pat', administrator: false, permissions }), createFixtureSchedulerSource(), dataSources);
  await screen.findByRole('list', { name: 'Databases and models' });
  return connectorConnections as ReturnType<typeof createFixtureConnectorConnections>;
}

describe('Connector connections (CWBA-717)', () => {
  it('lists the connections with their connector and shares, never a secret', async () => {
    await open();
    const list = await screen.findByRole('list', { name: 'Connector connections' });
    const shop = within(list).getByRole('listitem', { name: 'Shop' });
    expect(shop).toHaveTextContent('Shop · Shop API (test connector)');
    expect(shop).toHaveTextContent('Shared with Business Analyst (Read)');
    expect(document.body).not.toHaveTextContent('fixture-token');
  });

  it('is hidden from users without Create Content, and on a server without connector connections', async () => {
    await open({ canCreate: false });
    expect(screen.queryByRole('heading', { name: 'Connector connections' })).not.toBeInTheDocument();
  });

  it('is hidden on a server without the connector connections API', async () => {
    await open({}, null);
    expect(screen.queryByRole('heading', { name: 'Connector connections' })).not.toBeInTheDocument();
  });

  it('edits without showing or prefilling a secret: a set one says Set and is kept unless replaced', async () => {
    const user = userEvent.setup();
    const api = await open();
    await user.click(await screen.findByRole('button', { name: 'Edit Shop' }));
    const dialog = screen.getByRole('dialog', { name: 'Edit "Shop"' });
    const token = within(dialog).getByLabelText('API token');
    expect(token).toHaveValue('');
    expect(token).toHaveAttribute('type', 'password');
    expect(within(dialog).getByText('Set. Leave blank to keep it.')).toBeInTheDocument();
    expect(within(dialog).getByLabelText('Host *')).toHaveValue('shop.example.com');

    await user.click(within(dialog).getByRole('checkbox', { name: 'Write for Business Analyst' }));
    await user.click(within(dialog).getByRole('button', { name: 'Save' }));

    expect(await screen.findByText('Saved connector connection "Shop"')).toBeInTheDocument();
    // The secret was left out (kept), not sent back empty.
    expect(api.sent.at(-1)).toMatchObject({ name: 'Shop', connector: 'shop', settings: { host: 'shop.example.com', region: 'eu' }, secrets: {} });
    expect(api.sent.at(-1)!.shares).toEqual([{ kind: 'role', name: 'Business Analyst', access: ['READ', 'WRITE'] }]);
    await waitFor(() => expect(screen.getByRole('listitem', { name: 'Shop' })).toHaveTextContent('Business Analyst (Read, Write)'));
  });

  it('has a "Usable by workers" switch, on unless turned off, kept without asking for the secret again (CWBA-624e)', async () => {
    const user = userEvent.setup();
    const api = await open();
    await user.click(await screen.findByRole('button', { name: 'Edit Shop' }));
    const dialog = screen.getByRole('dialog', { name: 'Edit "Shop"' });
    const usable = within(dialog).getByRole('switch', { name: /Usable by workers/ });
    expect(usable).toBeChecked();
    await user.click(usable);
    expect(usable).not.toBeChecked();
    await user.click(within(dialog).getByRole('button', { name: 'Save' }));
    expect(await screen.findByText('Saved connector connection "Shop"')).toBeInTheDocument();
    expect(api.sent.at(-1)).toMatchObject({ name: 'Shop', usableByWorkers: false, secrets: {} });
    expect(api.sent.at(-1)!.settings).not.toHaveProperty('HELIX_USABLE_BY_WORKERS');

    await user.click(await screen.findByRole('button', { name: 'Edit Shop' }));
    expect(within(screen.getByRole('dialog', { name: 'Edit "Shop"' })).getByRole('switch', { name: /Usable by workers/ })).not.toBeChecked();
  });

  it("shows the server's problem with a secret at its field, e.g. when the settings changed", async () => {
    const user = userEvent.setup();
    await open();
    await user.click(await screen.findByRole('button', { name: 'Edit Shop' }));
    const dialog = screen.getByRole('dialog', { name: 'Edit "Shop"' });
    const host = within(dialog).getByLabelText('Host *');
    await user.clear(host);
    await user.type(host, 'other.example.com');
    await user.click(within(dialog).getByRole('button', { name: 'Save' }));
    expect(await within(dialog).findByRole('alert')).toHaveTextContent('Enter the API token again');
    expect(within(dialog).getByLabelText('API token')).toHaveAttribute('aria-invalid', 'true');
  });

  it('makes a connection with a native connector, tests it and shares it', async () => {
    const user = userEvent.setup();
    const api = await open();
    await user.click(await screen.findByRole('button', { name: 'New connector connection' }));
    const dialog = screen.getByRole('dialog', { name: 'New connector connection' });
    // Only native connectors are offered (not the H2 JDBC one); with one, it is chosen.
    const connector = within(dialog).getByLabelText('Connector');
    expect(within(connector).getAllByRole('option').map((o) => o.textContent)).toEqual(['Choose a connector', 'Shop API (test connector)']);
    expect(connector).toHaveValue('shop');
    expect(within(dialog).getByLabelText('Region')).toHaveValue('eu');

    await user.type(within(dialog).getByLabelText('Name'), 'Shop US');
    await user.click(within(dialog).getByRole('button', { name: 'Save' }));
    expect(within(dialog).getByRole('alert')).toHaveTextContent('Enter Host');

    await user.type(within(dialog).getByLabelText('Host *'), 'unknown.example.com');
    await user.type(within(dialog).getByLabelText('API token *'), 'typed-secret');
    await user.click(within(dialog).getByRole('button', { name: 'Test' }));
    expect(await within(dialog).findByRole('status')).toHaveTextContent("Couldn't connect: Couldn't reach unknown.example.com");

    await user.click(within(dialog).getByRole('button', { name: 'Add a role or user' }));
    await user.selectOptions(within(dialog).getByLabelText('Role or user for share 1'), 'user');
    await user.type(within(dialog).getByLabelText('Name of share 1'), 'suzy');
    await user.click(within(dialog).getByRole('checkbox', { name: 'Write for suzy' }));
    // The last access can't be unchecked: a share grants something.
    await user.click(within(dialog).getByRole('checkbox', { name: 'Read for suzy' }));
    await user.click(within(dialog).getByRole('checkbox', { name: 'Write for suzy' }));
    expect(within(dialog).getByRole('checkbox', { name: 'Write for suzy' })).toBeChecked();

    await user.click(within(dialog).getByRole('button', { name: 'Save' }));
    expect(await screen.findByText('Saved connector connection "Shop US"')).toBeInTheDocument();
    expect(api.sent.at(-1)).toEqual({
      name: 'Shop US',
      connector: 'shop',
      settings: { host: 'unknown.example.com', region: 'eu' },
      secrets: { token: 'typed-secret' },
      shares: [{ kind: 'user', name: 'suzy', access: ['WRITE'] }],
      usableByWorkers: true,
    });
    // Saved, the secret is never shown again.
    await user.click(await screen.findByRole('button', { name: 'Edit Shop US' }));
    expect(within(screen.getByRole('dialog', { name: 'Edit "Shop US"' })).getByLabelText('API token')).toHaveValue('');
  });

  it('removes a set secret only when asked', async () => {
    const user = userEvent.setup();
    const api = await open();
    await user.click(await screen.findByRole('button', { name: 'Edit Shop' }));
    const dialog = screen.getByRole('dialog', { name: 'Edit "Shop"' });
    await user.click(within(dialog).getByRole('button', { name: 'Remove the saved API token' }));
    expect(within(dialog).getByText('Removed when you save')).toBeInTheDocument();
    await user.click(within(dialog).getByRole('button', { name: 'Save' }));
    expect(within(dialog).getByRole('alert')).toHaveTextContent('Enter API token');
    expect(api.sent).toHaveLength(0);
  });

  it('deletes after saying which datasets read from it', async () => {
    const user = userEvent.setup();
    await open();
    await user.click(await screen.findByRole('button', { name: 'Delete Shop' }));
    let dialog = screen.getByRole('dialog', { name: 'Delete "Shop"?' });
    await user.click(within(dialog).getByRole('button', { name: 'Delete' }));
    dialog = await screen.findByRole('dialog', { name: 'Delete "Shop"?' });
    expect(await within(dialog).findByRole('list', { name: 'Used by' })).toHaveTextContent('Shop orders');
    await user.click(within(dialog).getByRole('button', { name: 'Delete anyway' }));
    expect(await screen.findByText('Deleted connector connection "Shop"')).toBeInTheDocument();
    await waitFor(() => expect(screen.queryByRole('listitem', { name: 'Shop' })).not.toBeInTheDocument());
  });

  it('picks a VFS connection for a vfs-connection setting, by its name, and sends its id (CWBA-652)', async () => {
    const user = userEvent.setup();
    const dataSources = createFixtureDataSourceSource();
    const connectorConnections = createFixtureConnectorConnections();
    dataSources.connectorConnections = connectorConnections;
    const all = dataSources.connectors!.bind(dataSources);
    dataSources.connectors = async (signal) =>
      (await all(signal)).map((c) =>
        c.id === 'shop'
          ? { ...c, properties: [...c.properties, { name: 'storage', label: 'Storage', type: 'vfs-connection' as const, required: false, secret: false, default: null, values: null, group: 'basic' as const, showWhen: null, help: null }] }
          : c,
      );
    const datasets = createFixtureDatasetSource();
    const made = await datasets.createVfsConnection({ name: 'Sales bucket', type: 's3', container: 'sales', settings: { auth: 'iam' } });
    await renderApp('/datasources', createFixtureRepoSource({ user: 'pat', administrator: false, permissions: {} }), createFixtureSchedulerSource(), dataSources, createFixtureAdminSource(), datasets);
    await screen.findByRole('list', { name: 'Databases and models' });
    await user.click(await screen.findByRole('button', { name: 'Edit Shop' }));
    const dialog = screen.getByRole('dialog', { name: 'Edit "Shop"' });
    const storage = within(dialog).getByLabelText('Storage');
    await waitFor(() => expect(within(storage).getAllByRole('option').map((o) => o.textContent)).toEqual(['Not set', 'Sales bucket']));
    await user.selectOptions(storage, made.id);
    // the settings change, so the saved token is asked for again
    await user.type(within(dialog).getByLabelText('API token'), 'typed-secret');
    await user.click(within(dialog).getByRole('button', { name: 'Save' }));
    expect(await screen.findByText('Saved connector connection "Shop"')).toBeInTheDocument();
    expect(connectorConnections.sent.at(-1)!.settings).toMatchObject({ storage: made.id });
  });

  it('picks a server-choice from the names the server lists, and sends the name (CWBA-1061)', async () => {
    const user = userEvent.setup();
    const dataSources = createFixtureDataSourceSource();
    const connectorConnections = createFixtureConnectorConnections();
    dataSources.connectorConnections = connectorConnections;
    const all = dataSources.connectors!.bind(dataSources);
    dataSources.connectors = async (signal) =>
      (await all(signal)).map((c) =>
        c.id === 'shop'
          ? { ...c, properties: [...c.properties, { name: 'endpoint', label: 'S3 endpoint', type: 'server-choice' as const, required: false, secret: false, default: 'aws', values: ['aws', 'minio'], group: 'basic' as const, showWhen: null, help: 'A name the administrator lists.' }] }
          : c,
      );
    await renderApp('/datasources', createFixtureRepoSource({ user: 'pat', administrator: false, permissions: {} }), createFixtureSchedulerSource(), dataSources, createFixtureAdminSource(), createFixtureDatasetSource());
    await screen.findByRole('list', { name: 'Databases and models' });
    await user.click(await screen.findByRole('button', { name: 'Edit Shop' }));
    const dialog = screen.getByRole('dialog', { name: 'Edit "Shop"' });
    const endpoint = within(dialog).getByLabelText('S3 endpoint');
    expect(endpoint.tagName).toBe('SELECT');
    expect(within(endpoint).getAllByRole('option').map((o) => o.textContent)).toEqual(['Not set', 'aws', 'minio']);
    await user.selectOptions(endpoint, 'minio');
    await user.type(within(dialog).getByLabelText('API token'), 'typed-secret');
    await user.click(within(dialog).getByRole('button', { name: 'Save' }));
    expect(await screen.findByText('Saved connector connection "Shop"')).toBeInTheDocument();
    expect(connectorConnections.sent.at(-1)!.settings).toMatchObject({ endpoint: 'minio' });
  });

  it('says an administrator lists the choices when the server lists none (CWBA-1061)', async () => {
    const user = userEvent.setup();
    const dataSources = createFixtureDataSourceSource();
    const all = dataSources.connectors!.bind(dataSources);
    dataSources.connectors = async (signal) =>
      (await all(signal)).map((c) =>
        c.id === 'shop'
          ? { ...c, properties: [...c.properties, { name: 'endpoint', label: 'S3 endpoint', type: 'server-choice' as const, required: true, secret: false, default: null, values: [], group: 'basic' as const, showWhen: null, help: null }] }
          : c,
      );
    await renderApp('/datasources', createFixtureRepoSource({ user: 'pat', administrator: false, permissions: {} }), createFixtureSchedulerSource(), dataSources, createFixtureAdminSource(), createFixtureDatasetSource());
    await screen.findByRole('list', { name: 'Databases and models' });
    await user.click(await screen.findByRole('button', { name: 'Edit Shop' }));
    const dialog = screen.getByRole('dialog', { name: 'Edit "Shop"' });
    expect(within(dialog).getByText('None listed on this server yet: an administrator sets them.')).toBeInTheDocument();
    expect(within(within(dialog).getByLabelText(/^S3 endpoint/)).getAllByRole('option').map((o) => o.textContent)).toEqual(['Not set']);
  });

  it('a new connection starts with the connector\'s "Usable by workers" default; an existing one keeps its own (CWBA-1369)', async () => {
    const user = userEvent.setup();
    const dataSources = createFixtureDataSourceSource();
    const api = createFixtureConnectorConnections();
    dataSources.connectorConnections = api;
    dataSources.connectors = async () => [SHOP_CONNECTOR, { ...SHOP_CONNECTOR, id: 'filedb', name: 'File database', workersDefault: false }];
    await renderApp('/datasources', createFixtureRepoSource({ user: 'pat', administrator: false, permissions: {} }), createFixtureSchedulerSource(), dataSources);
    await screen.findByRole('list', { name: 'Databases and models' });

    await user.click(await screen.findByRole('button', { name: 'New connector connection' }));
    const dialog = screen.getByRole('dialog', { name: 'New connector connection' });
    await user.selectOptions(within(dialog).getByLabelText('Connector'), 'filedb');
    expect(within(dialog).getByRole('switch', { name: /Usable by workers/ })).not.toBeChecked();
    expect(within(dialog).getByText(/a worker opens the database file on its own disk/)).toBeInTheDocument();
    await user.selectOptions(within(dialog).getByLabelText('Connector'), 'shop');
    expect(within(dialog).getByRole('switch', { name: /Usable by workers/ })).toBeChecked();
    expect(within(dialog).queryByText(/a worker opens the database file on its own disk/)).not.toBeInTheDocument();
    await user.click(within(dialog).getByRole('button', { name: 'Cancel' }));

    // an existing connection keeps its setting, whatever the connector's default
    await user.click(await screen.findByRole('button', { name: 'Edit Shop' }));
    expect(within(screen.getByRole('dialog', { name: 'Edit "Shop"' })).getByRole('switch', { name: /Usable by workers/ })).toBeChecked();
    expect(api.sent).toEqual([]);
  });
});
