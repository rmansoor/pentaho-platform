/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { describe, expect, it } from 'vitest';
import { screen, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { renderApp } from '../../test/render-app';
import { createFixtureRepoSource } from '../../api/mock/repo-fixture';
import { createFixtureSchedulerSource } from '../../api/mock/scheduler-fixture';
import { createFixtureDataSourceSource } from '../../api/mock/datasource-fixture';
import type { UpgradeReport } from '../../api/datasources';

const report: UpgradeReport = {
  at: '2026-12-26T15:00:00Z',
  connections: [
    { name: 'Sales', type: 'POSTGRESQL', result: 'upgraded', connector: 'postgresql', detail: null, notCarried: [], securityDefaults: ['sslmode=require'] },
    { name: 'Shop', type: 'MYSQL', result: 'connector-not-installed', connector: 'mysql', detail: null, notCarried: [], securityDefaults: [] },
    { name: 'Warehouse', type: 'POSTGRESQL', result: 'needs-administrator', connector: 'postgresql', detail: 'sslfactory', notCarried: [], securityDefaults: [] },
    { name: 'Erp', type: 'ORACLE', result: 'no-connector', connector: null, detail: null, notCarried: [], securityDefaults: [] },
  ],
};

async function open(upgrade: UpgradeReport | null) {
  const dataSources = createFixtureDataSourceSource();
  dataSources.upgradeReport = async () => upgrade;
  await renderApp('/datasources', createFixtureRepoSource({ user: 'pat', administrator: false, permissions: {} }), createFixtureSchedulerSource(), dataSources);
  await screen.findByRole('list', { name: 'Databases and models' });
  return dataSources;
}

describe('Connections made before connectors (CWBA-999)', () => {
  it('lists the connections that still wait, and why, but not the ones that moved', async () => {
    await open(report);
    const list = await screen.findByRole('list', { name: 'Connections made before connectors' });
    const items = within(list).getAllByRole('listitem').map((i) => i.textContent);
    expect(items).toEqual([
      'Shop (MYSQL): install the mysql connector (Administration › Plugins); it moves at the next start',
      'Warehouse (POSTGRESQL): needs an administrator: sslfactory. Open it and set this with the connector, or leave it as it is',
      'Erp (ORACLE): no connector replaces ORACLE yet',
    ]);
  });

  it('is hidden when nothing waits, or the server can not say', async () => {
    await open({ at: null, connections: [report.connections[0]!] });
    expect(screen.queryByRole('heading', { name: 'Connections made before connectors' })).not.toBeInTheDocument();
  });

  it('says in the editor why a connection was not moved', async () => {
    const user = userEvent.setup();
    const dataSources = createFixtureDataSourceSource();
    const get = dataSources.getConnection.bind(dataSources);
    dataSources.getConnection = async (name, signal) => {
      const form = await get(name, signal);
      return name === 'SampleData' ? { ...form, raw: { ...form.raw, attributes: { HELIX_UPGRADE: 'connector not installed: postgresql' } } } : form;
    };
    await renderApp('/datasources', createFixtureRepoSource({ user: 'pat', administrator: false, permissions: {} }), createFixtureSchedulerSource(), dataSources);
    await screen.findByRole('list', { name: 'Databases and models' });
    await user.click(await screen.findByRole('button', { name: 'Edit SampleData' }));
    const sheet = await screen.findByRole('dialog', { name: 'Edit "SampleData"' });
    expect(within(sheet).getByRole('status')).toHaveTextContent('This connection was made before connectors and was not moved to one: connector not installed: postgresql.');
  });
});
