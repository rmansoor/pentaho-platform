/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { describe, expect, it } from 'vitest';
import { screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { renderApp } from '../../test/render-app';
import { createFixtureRepoSource } from '../../api/mock/repo-fixture';
import { createFixtureSchedulerSource } from '../../api/mock/scheduler-fixture';
import { createFixtureDataSourceSource } from '../../api/mock/datasource-fixture';
import { createFixtureAdminSource } from '../../api/mock/admin-fixture';
import { createFixtureDatasetSource } from '../../api/mock/dataset-fixture';
import { createFixturePluginMenuSource, EXTENSION_OVERLAYS } from '../../api/mock/plugin-menu-fixture';
import { importXdashUrl } from './ViewerPage';

/* CWBA-1018: an .xdash has no viewer; with Studio Dashboards installed, the page offers to import it. */
const DASHBOARDS = {
  id: 'startup.studioDashboards',
  priority: 3,
  source: `<overlay id="startup.studioDashboards" priority="3">
    <menubar id="newmenu">
      <menuitem id="studio-new-dashboard" label="Studio Dashboard" command="mantleXulHandler.openUrl('Studio Dashboard','Studio Dashboard','api/repos/studio-dashboards/dashboards.new?type=dashboard')"/>
    </menubar>
  </overlay>`,
};

const open = (path: string, overlays = [...EXTENSION_OVERLAYS, DASHBOARDS]) =>
  renderApp(
    `/view?path=${path}`,
    createFixtureRepoSource(),
    createFixtureSchedulerSource(),
    createFixtureDataSourceSource(),
    createFixtureAdminSource(),
    createFixtureDatasetSource(),
    createFixturePluginMenuSource(overlays),
  );

describe('Import as Helix dashboard (CWBA-1018)', () => {
  it('opens Studio Dashboards proposing the import of this file', async () => {
    const user = userEvent.setup();
    const { router } = await open('/public/Sales/Overview.xdash');
    expect(await screen.findByText('No viewer for .xdash files')).toBeInTheDocument();
    const button = await screen.findByRole('button', { name: 'Import as Helix dashboard' });
    expect(screen.getByText(/The original is unchanged/)).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'Download' })).toBeInTheDocument();
    await user.click(button);
    await waitFor(() => expect(router.state.location.pathname).toMatch(/\/content$/));
    expect((router.state.location.search as { url?: string }).url).toBe(
      '/pentaho/api/repos/studio-dashboards/dashboards.new?type=dashboard#import=%2Fpublic%2FSales%2FOverview.xdash',
    );
  });

  it('is not offered without Studio Dashboards', async () => {
    await open('/public/Sales/Overview.xdash', EXTENSION_OVERLAYS);
    expect(await screen.findByText('No viewer for .xdash files')).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Import as Helix dashboard' })).toBeNull();
  });

  it('is not offered for other files', async () => {
    await open('/public/notes.txt');
    expect(await screen.findByText('No viewer for .txt files')).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Import as Helix dashboard' })).toBeNull();
  });

  it('needs what the New item needs', () => {
    const items = [{ url: '/pentaho/api/repos/studio-dashboards/dashboards.new?type=dashboard', requires: ['canCreate'] }];
    expect(importXdashUrl(items, '/a b.xdash', () => false)).toBeNull();
    expect(importXdashUrl(items, '/a b.xdash', () => true)).toBe(`${items[0]!.url}#import=%2Fa%20b.xdash`);
    expect(importXdashUrl([{ url: '/pentaho/api/repos/wcdf/new' }], '/a.xdash', () => true)).toBeNull();
  });
});
