/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { describe, expect, it } from 'vitest';
import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { renderApp } from '../../test/render-app';
import { createFixtureRepoSource } from '../../api/mock/repo-fixture';
import { createFixtureSchedulerSource } from '../../api/mock/scheduler-fixture';
import { createFixtureDataSourceSource } from '../../api/mock/datasource-fixture';
import { connectionBody, connectionFormFrom } from '../../api/datasources';

const open = () => {
  const ds = createFixtureDataSourceSource([
    { kind: 'jdbc', id: 'Memory', detail: 'H2 (test connector)' },
    { kind: 'jdbc', id: 'Gone', detail: 'Old connector' },
    { kind: 'jdbc', id: 'Shop MySQL', detail: 'MySQL' },
  ]);
  return renderApp('/datasources', createFixtureRepoSource(), createFixtureSchedulerSource(), ds).then((r) => ({ ...r, ds }));
};

/** CWBA-622: a connector plugin's connection form, generated from its descriptor. */
describe('Connector connection form', () => {
  it('is generated from the connector: groups, defaults, a setting that depends on another, required ones', async () => {
    const user = userEvent.setup();
    const { ds } = await open();
    await user.click(await screen.findByRole('button', { name: 'New database connection' }));
    const sheet = await screen.findByRole('dialog', { name: 'New database connection' });
    const type = within(sheet).getByLabelText('Database type');
    await waitFor(() => expect(within(type).getByRole('group', { name: 'Connector plugins' })).toBeInTheDocument());
    await user.selectOptions(type, 'CONNECTOR_H2');

    expect(await within(sheet).findByText('An in-memory database for tests.')).toBeInTheDocument();
    expect(within(sheet).getByText('Can: read, write, test the connection')).toBeInTheDocument();
    expect(within(sheet).queryByLabelText('Server (host name)')).not.toBeInTheDocument();
    expect(within(sheet).getByRole('group', { name: 'Sign-in' })).toBeInTheDocument();
    expect(within(sheet).getByLabelText('Password')).toHaveAttribute('type', 'password');
    // advanced settings are folded away, with their default and help
    expect(within(sheet).getByText('Advanced settings')).toBeInTheDocument();
    expect(within(sheet).getByLabelText('Mode *')).toHaveValue('regular');
    expect(within(sheet).getByLabelText('Mode *')).toHaveAccessibleDescription('How H2 behaves');
    expect(within(sheet).queryByLabelText('Legacy token *')).not.toBeInTheDocument();

    await user.type(within(sheet).getByLabelText('Connection name'), 'Mem');
    expect(within(sheet).getByText('Enter Database')).toBeInTheDocument();
    await user.type(within(sheet).getByLabelText('Database *'), 'mem2');
    await user.selectOptions(within(sheet).getByLabelText('Mode *'), 'legacy');
    expect(within(sheet).getByText('Enter Legacy token')).toBeInTheDocument();
    await user.type(within(sheet).getByLabelText('Legacy token *'), 'tok');
    await user.type(within(sheet).getByLabelText('User'), 'sa');
    await user.type(within(sheet).getByLabelText('Password'), 'pw');
    await user.click(within(sheet).getByLabelText('Trace'));

    await user.click(within(sheet).getByRole('button', { name: 'Create connection' }));
    expect(await screen.findByText('Created connection "Mem"')).toBeInTheDocument();
    expect(ds.saved[0]).toMatchObject({
      name: 'Mem',
      databaseType: { shortName: 'CONNECTOR_H2' },
      accessType: 'NATIVE',
      databaseName: 'mem2',
      username: 'sa',
      password: 'pw',
      attributes: { mode: 'legacy', legacyToken: 'tok', trace: 'true' },
    });
  });

  it('edits a connector connection without retyping its secrets', async () => {
    const user = userEvent.setup();
    const { ds } = await open();
    await user.click(await screen.findByRole('button', { name: 'Edit Memory' }));
    const sheet = await screen.findByRole('dialog', { name: 'Edit "Memory"' });
    expect(await within(sheet).findByLabelText('Database *')).toHaveValue('mem1');
    expect(within(sheet).getByLabelText('Password')).toHaveValue('');
    expect(within(sheet).getByLabelText('Password')).toHaveAccessibleDescription('Saved. Leave blank to keep it.');
    await user.clear(within(sheet).getByLabelText('User'));
    await user.type(within(sheet).getByLabelText('User'), 'sa2');
    await user.click(within(sheet).getByRole('button', { name: 'Save' }));
    expect(await screen.findByText('Saved connection "Memory"')).toBeInTheDocument();
    expect(ds.saved[0]).toMatchObject({ username: 'sa2', password: '', attributes: { HELIX_SECRETS_ID: 's-1', mode: 'regular' } });
  });

  it('says when the connector of a connection is not installed, and neither tests nor saves it', async () => {
    const user = userEvent.setup();
    const { ds } = await open();
    await user.click(await screen.findByRole('button', { name: 'Edit Gone' }));
    const sheet = await screen.findByRole('dialog', { name: 'Edit "Gone"' });
    expect(await within(sheet).findByRole('alert')).toHaveTextContent("This connection's connector isn't installed");
    await user.click(within(sheet).getByRole('button', { name: 'Save' }));
    await user.click(within(sheet).getByRole('button', { name: 'Test connection' }));
    expect(ds.saved).toHaveLength(0);
  });
});

describe('Connection types that need a driver (CWBA-772)', () => {
  it('lists them as "driver needed", not to be picked, with where to get the driver', async () => {
    const user = userEvent.setup();
    await open();
    await user.click(await screen.findByRole('button', { name: 'New database connection' }));
    const sheet = await screen.findByRole('dialog', { name: 'New database connection' });
    const option = await within(sheet).findByRole('option', { name: 'MySQL (driver needed)' });
    expect(option).toBeDisabled();
    expect(sheet).toHaveTextContent('Needs a driver that an administrator installs first: MySQL.');
    expect(within(sheet).getByRole('link', { name: 'Get MySQL Connector/J' })).toHaveAttribute('href', 'https://dev.mysql.com/downloads/connector/j/');
  });

  it('says a saved connection waits for its driver, and keeps it', async () => {
    const user = userEvent.setup();
    const { ds } = await open();
    await user.click(await screen.findByRole('button', { name: 'Edit Shop MySQL' }));
    const sheet = await screen.findByRole('dialog', { name: 'Edit "Shop MySQL"' });
    expect(await within(sheet).findByRole('alert')).toHaveTextContent('MySQL needs a driver that an administrator installs (MySQL Connector/J)');
    await user.click(within(sheet).getByRole('button', { name: 'Save' }));
    expect(ds.saved).toHaveLength(0);
  });
});

describe('connectionBody for connectors', () => {
  it('sends the settings as attributes, a blank secret as blank, and keeps other attributes', () => {
    const form = connectionFormFrom({
      name: 'M',
      databaseType: { shortName: 'CONNECTOR_H2' },
      accessType: 'NATIVE',
      databaseName: 'd',
      attributes: { HELIX_SECRETS_ID: 's', token: '', other: 'x' },
    });
    form.settings = { ...form.settings, mode: 'legacy' };
    const body = JSON.parse(connectionBody(form, [{ name: 'H2', shortName: 'CONNECTOR_H2', accessTypes: ['NATIVE'] }]));
    expect(body.attributes).toEqual({ HELIX_SECRETS_ID: 's', token: '', other: 'x', mode: 'legacy' });
    expect(body.password).toBe('');
  });

  it('has a "Usable by workers" switch, on by default, that an administrator can turn off (CWBA-624d)', async () => {
    const user = userEvent.setup();
    const { ds } = await open();
    await user.click(await screen.findByRole('button', { name: 'Edit Memory' }));
    const sheet = await screen.findByRole('dialog', { name: 'Edit "Memory"' });
    const usable = await within(sheet).findByRole('switch', { name: /Usable by workers/ });
    expect(usable).toHaveAttribute('aria-checked', 'true');
    expect(within(sheet).getByText(/use a read-only database account/)).toBeInTheDocument();
    await user.click(usable);
    expect(usable).toHaveAttribute('aria-checked', 'false');
    await user.click(within(sheet).getByRole('button', { name: 'Save' }));
    expect(await screen.findByText('Saved connection "Memory"')).toBeInTheDocument();
    expect(ds.saved[0]).toMatchObject({ attributes: { HELIX_USABLE_BY_WORKERS: 'N' } });
  });

  it('starts "Usable by workers" off for a connector whose database is a file on this server; an existing connection keeps it on (CWBA-1369)', async () => {
    const user = userEvent.setup();
    const ds = createFixtureDataSourceSource([{ kind: 'jdbc', id: 'Memory', detail: 'H2 (test connector)' }]);
    const all = await ds.connectors!();
    ds.connectors = async () => all.map((c) => (c.id === 'h2' ? { ...c, workersDefault: false } : c));
    await renderApp('/datasources', createFixtureRepoSource(), createFixtureSchedulerSource(), ds);

    await user.click(await screen.findByRole('button', { name: 'New database connection' }));
    const sheet = await screen.findByRole('dialog', { name: 'New database connection' });
    const type = within(sheet).getByLabelText('Database type');
    await waitFor(() => expect(within(type).getByRole('group', { name: 'Connector plugins' })).toBeInTheDocument());
    await user.selectOptions(type, 'CONNECTOR_H2');
    const usable = await within(sheet).findByRole('switch', { name: /Usable by workers/ });
    await waitFor(() => expect(usable).not.toBeChecked());
    expect(within(sheet).getByText(/a worker opens the database file on its own disk/)).toBeInTheDocument();
    await user.type(within(sheet).getByLabelText('Connection name'), 'Files');
    await user.type(within(sheet).getByLabelText('Database *'), 'f1');
    await user.click(within(sheet).getByRole('button', { name: 'Create connection' }));
    expect(await screen.findByText('Created connection "Files"')).toBeInTheDocument();
    expect(ds.saved.at(-1)!.attributes).toMatchObject({ HELIX_USABLE_BY_WORKERS: 'N' });
  });
});
