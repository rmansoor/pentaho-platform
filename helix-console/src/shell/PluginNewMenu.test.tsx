/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { afterEach, describe, expect, it } from 'vitest';
import { screen, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { renderApp } from '../test/render-app';
import { createFixtureRepoSource } from '../api/mock/repo-fixture';
import { createFixtureSchedulerSource } from '../api/mock/scheduler-fixture';
import { createFixtureDataSourceSource } from '../api/mock/datasource-fixture';
import { createFixtureAdminSource } from '../api/mock/admin-fixture';
import { createFixtureDatasetSource } from '../api/mock/dataset-fixture';
import { createFixturePluginMenuSource, SAMPLE_OVERLAYS } from '../api/mock/plugin-menu-fixture';
import { applyLanguage, pseudo } from '../i18n';

const open = (overlays = SAMPLE_OVERLAYS) =>
  renderApp(
    '/home',
    createFixtureRepoSource(),
    createFixtureSchedulerSource(),
    createFixtureDataSourceSource(),
    createFixtureAdminSource(),
    createFixtureDatasetSource(),
    createFixturePluginMenuSource(overlays),
  );

describe('The New menu', () => {
  it('groups its own entries and what deployed plugins declare, and opens those in the content frame', async () => {
    const user = userEvent.setup();
    const { router } = await open();
    await user.click(await screen.findByRole('button', { name: 'New' }));
    const menu = await screen.findByRole('menu');
    await within(menu).findByRole('menuitem', { name: 'CDE Dashboard' });
    // make something, prepare data, files (CWBA-785, H2)
    expect(within(menu).getAllByRole('menuitem').map((i) => i.textContent)).toEqual([
      'Studio Report',
      'Studio Analysis',
      'Studio Dashboard',
      'CDE Dashboard',
      'Dataset',
      'Database connection',
      'New folder',
      'Upload files',
    ]);
    expect(within(menu).getAllByRole('separator')).toHaveLength(2);

    await user.click(within(menu).getByRole('menuitem', { name: 'Studio Report' }));
    expect(router.state.location.pathname).toMatch(/\/content$/);
    expect(await screen.findByRole('heading', { name: 'Studio Report' })).toBeInTheDocument();
    expect(screen.getByTitle('Studio Report')).toHaveAttribute('src', '/pentaho/api/repos/analytics-studio/studio.new?type=report');
  });

  describe('in the pseudo-locale (CWBA-54)', () => {
    afterEach(() => applyLanguage('en'));

    it("shows the plugins' labels as pseudo text too, so a layout check covers them", async () => {
      await applyLanguage('qps');
      const user = userEvent.setup();
      await open();
      await user.click(await screen.findByRole('button', { name: pseudo('New') }));
      const menu = await screen.findByRole('menu');
      await within(menu).findByRole('menuitem', { name: pseudo('CDE Dashboard') });
      expect(within(menu).getAllByRole('menuitem').map((i) => i.textContent)).toEqual(
        expect.arrayContaining([pseudo('New folder'), pseudo('Studio Report'), pseudo('Studio Dashboard')]),
      );
    });
  });

  it('keeps only its own entries when no plugin adds any', async () => {
    const user = userEvent.setup();
    await open([]);
    await user.click(await screen.findByRole('button', { name: 'New' }));
    const menu = await screen.findByRole('menu');
    expect(within(menu).getAllByRole('menuitem').map((i) => i.textContent)).toEqual(['Dataset', 'Database connection', 'New folder', 'Upload files']);
    expect(within(menu).getAllByRole('separator')).toHaveLength(1);
  });
});

describe('New-menu entries in the command palette', () => {
  // Studio Pipelines declares its entry as any plugin does (CWDI-218): menubar newmenu, openUrl(...).
  const PIPELINES = {
    id: 'startup.studioPipelines',
    priority: 5,
    source: `<overlay id="startup.studioPipelines" priority="5">
      <menubar id="newmenu">
        <menuitem id="studio-new-pipeline" label="Pipeline" command="mantleXulHandler.openUrl('Pipeline','New pipeline','api/repos/studio-pipelines/pipelines.edit')"/>
      </menubar>
    </overlay>`,
  };

  it('offers each as "New <label>", and opens it as the New menu does', async () => {
    const user = userEvent.setup();
    const { router } = await open([...SAMPLE_OVERLAYS, PIPELINES]);
    await user.keyboard('{Control>}k{/Control}');
    const palette = await screen.findByRole('dialog', { name: 'Command palette' });
    await user.type(within(palette).getByRole('combobox', { name: 'Search commands' }), 'new');
    expect(await within(palette).findByRole('option', { name: 'New Pipeline' })).toBeInTheDocument();
    expect(within(palette).getAllByRole('option').map((o) => o.textContent)).toEqual(
      expect.arrayContaining(['New CDE Dashboard', 'New Pipeline', 'New Studio Analysis', 'New Studio Dashboard', 'New Studio Report']),
    );
    await user.click(within(palette).getByRole('option', { name: 'New Pipeline' }));
    expect(router.state.location.pathname).toMatch(/\/content$/);
    expect(await screen.findByTitle('Pipeline')).toHaveAttribute('src', '/pentaho/api/repos/studio-pipelines/pipelines.edit');
  });

  it('finds them by what they make, too', async () => {
    const user = userEvent.setup();
    await open([...SAMPLE_OVERLAYS, PIPELINES]);
    await user.keyboard('{Control>}k{/Control}');
    const palette = await screen.findByRole('dialog', { name: 'Command palette' });
    await user.type(within(palette).getByRole('combobox', { name: 'Search commands' }), 'pipeline');
    expect(await within(palette).findByRole('option', { name: 'New Pipeline' })).toBeInTheDocument();
  });
});
