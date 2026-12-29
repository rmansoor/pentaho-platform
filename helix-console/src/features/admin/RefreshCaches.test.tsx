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
import { createFixturePluginMenuSource, SAMPLE_OVERLAYS } from '../../api/mock/plugin-menu-fixture';
import type { Overlay } from '../../api/plugin-menu';
import { useLastRefreshed } from './cache-refresh';

const BUILT_IN = [
  '/system/refresh/systemSettings',
  '/system/refresh/metadata',
  '/system/refresh/globalActions',
  '/system/refresh/mondrianSchemaCache',
  '/system/refresh/reportingDataCache',
  '/system/refresh/authorizationDecisionCache',
];
const CDA = '/pentaho/plugin/cda/api/clearCache';

async function render(path: string, { overlays = SAMPLE_OVERLAYS, administrator = true }: { overlays?: Overlay[]; administrator?: boolean } = {}) {
  const user = userEvent.setup();
  const admin = createFixtureAdminSource();
  await renderApp(
    path,
    createFixtureRepoSource({ administrator }),
    createFixtureSchedulerSource({ jobs: [] }),
    createFixtureDataSourceSource(),
    admin,
    undefined,
    createFixturePluginMenuSource(overlays),
  );
  return { user, admin };
}

async function openSettings(options?: Parameters<typeof render>[1]) {
  const r = await render('/admin', options);
  await r.user.click(await adminPageLink('Maintenance'));
  return r;
}

describe('Administration › Settings: Refresh caches', () => {
  it('lists the built-in caches and the ones plugins declare, such as CDA', async () => {
    await openSettings();
    const card = (await screen.findByRole('heading', { name: 'Refresh caches' })).closest('div.flex.flex-col') as HTMLElement;
    await within(card).findByRole('button', { name: 'Refresh CDA Cache' });
    expect(within(card).getAllByRole('listitem').map((li) => within(li).getByRole('button').getAttribute('aria-label'))).toEqual([
      'Refresh System settings',
      'Refresh Reporting metadata',
      'Refresh Global variables',
      'Refresh Analysis schema cache',
      'Refresh Reporting data cache',
      'Refresh Authorization cache',
      'Refresh CDA Cache',
    ]);
  });

  it('clears one cache, says so, and shows when it was last refreshed', async () => {
    localStorage.removeItem('helix.console.cacheRefreshed');
    useLastRefreshed.setState({ at: {} });
    const { user, admin } = await openSettings();
    expect(screen.queryByText(/^Last refreshed/)).not.toBeInTheDocument();
    await user.click(await screen.findByRole('button', { name: 'Refresh Analysis schema cache' }));
    expect(await screen.findByText('Analysis schema cache refreshed')).toBeInTheDocument();
    expect(admin.refreshed).toEqual(['/system/refresh/mondrianSchemaCache']);
    expect(await screen.findByText(/^Last refreshed /)).toBeInTheDocument();
    expect(useLastRefreshed.getState().at.mondrianSchemaCache).toBeGreaterThan(0);
  });

  it('clears them all, the plugin ones too', async () => {
    const { user, admin } = await openSettings();
    await screen.findByRole('button', { name: 'Refresh CDA Cache' });
    await user.click(screen.getByRole('button', { name: 'Refresh all' }));
    expect(await screen.findByText('All 7 caches refreshed')).toBeInTheDocument();
    expect(admin.refreshed).toEqual([...BUILT_IN, CDA]);
  });

  it('reports a cache that fails, and still clears the rest', async () => {
    const broken: Overlay = {
      id: 'startup.broken',
      source: `<overlay><menubar id="refreshmenu"><menuitem label="Broken Cache" command="mantleXulHandler.openUrl('a','b','plugin/broken/api/clearCache')"/></menubar></overlay>`,
    };
    const { user, admin } = await openSettings({ overlays: [...SAMPLE_OVERLAYS, broken] });
    await screen.findByRole('button', { name: 'Refresh Broken Cache' });
    await user.click(screen.getByRole('button', { name: 'Refresh all' }));
    expect(await screen.findByText(/Broken Cache couldn't be refreshed: 500/)).toBeInTheDocument();
    await waitFor(() => expect(admin.refreshed).toEqual([...BUILT_IN, CDA]));
    expect(screen.queryByText(/caches refreshed/)).not.toBeInTheDocument();
  });
});

describe('Command palette: refresh caches', () => {
  it('lets an administrator clear a cache by typing', async () => {
    const { user, admin } = await render('/home');
    await user.keyboard('{Control>}k{/Control}');
    const palette = await screen.findByRole('dialog', { name: 'Command palette' });
    await user.type(within(palette).getByRole('combobox'), 'refresh cda');
    await user.click(await within(palette).findByRole('option', { name: 'Refresh CDA Cache' }));
    expect(await screen.findByText('CDA Cache refreshed')).toBeInTheDocument();
    expect(admin.refreshed).toEqual([CDA]);
  });

  it('offers nothing of the kind to anyone else', async () => {
    const { user } = await render('/home', { administrator: false });
    await user.keyboard('{Control>}k{/Control}');
    const palette = await screen.findByRole('dialog', { name: 'Command palette' });
    await user.type(within(palette).getByRole('combobox'), 'refresh');
    expect(await within(palette).findByText(/^No matching pages, favorites, commands, files or datasets/)).toBeInTheDocument();
  });
});
