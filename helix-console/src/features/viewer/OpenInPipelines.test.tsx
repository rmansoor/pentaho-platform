/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { beforeEach, describe, expect, it, vi } from 'vitest';
import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { renderApp } from '../../test/render-app';
import { createFixtureRepoSource } from '../../api/mock/repo-fixture';
import { createFixtureSchedulerSource } from '../../api/mock/scheduler-fixture';
import { createFixtureDataSourceSource } from '../../api/mock/datasource-fixture';
import { createFixtureAdminSource } from '../../api/mock/admin-fixture';
import { createFixtureDatasetSource } from '../../api/mock/dataset-fixture';
import { createFixturePluginMenuSource, EXTENSION_OVERLAYS } from '../../api/mock/plugin-menu-fixture';
import { pipelineRuns } from '../../api/pipeline-runs';
import { pipelinesUrl } from './open-in-pipelines';

/* CWBA-1022: a transformation or job opens in Studio Pipelines from More actions and from the run page. */
const PIPELINES = {
  id: 'startup.studioPipelines',
  priority: 4,
  source: `<overlay id="startup.studioPipelines" priority="4">
    <menubar id="newmenu">
      <menuitem id="studio-new-pipeline" label="Pipeline" command="mantleXulHandler.openUrl('Pipeline','Pipeline','api/repos/studio-pipelines/pipelines.edit')"/>
    </menubar>
  </overlay>`,
};
const KTR = '/public/Steel Wheels/Data Integration/Load orders.ktr';
const OPENED = `/pentaho/api/repos/studio-pipelines/pipelines.edit?path=${encodeURIComponent(KTR)}`;

const open = (at: string, overlays = [...EXTENSION_OVERLAYS, PIPELINES]) =>
  renderApp(
    at,
    createFixtureRepoSource(),
    createFixtureSchedulerSource(),
    createFixtureDataSourceSource(),
    createFixtureAdminSource(),
    createFixtureDatasetSource(),
    createFixturePluginMenuSource(overlays),
  );

describe('Open in Pipelines (CWBA-1022)', () => {
  const status = vi.spyOn(pipelineRuns, 'status');
  beforeEach(() => {
    vi.resetAllMocks();
    status.mockResolvedValue({ enabled: true, ready: true });
  });

  it('builds the address only for transformations and jobs', () => {
    const items = [{ url: '/pentaho/api/repos/studio-pipelines/pipelines.edit?new=ktr' }];
    const all = () => true;
    expect(pipelinesUrl(items, '/home/pat/a.KJB', all)).toBe('/pentaho/api/repos/studio-pipelines/pipelines.edit?path=%2Fhome%2Fpat%2Fa.KJB');
    expect(pipelinesUrl(items, '/home/pat/a.prpt', all)).toBeNull();
    expect(pipelinesUrl([], '/home/pat/a.ktr', all)).toBeNull();
    expect(pipelinesUrl(items, '/home/pat/a.ktr', () => false)).toBeNull();
  });

  it('is a button on the run page', async () => {
    const user = userEvent.setup();
    const { router } = await open(`/view?path=${encodeURIComponent(KTR)}`);
    await screen.findByRole('button', { name: 'Run' });
    await user.click(await screen.findByRole('button', { name: 'Open in Pipelines' }));
    await waitFor(() => expect(router.state.location.pathname).toMatch(/\/content$/));
    expect((router.state.location.search as { url?: string }).url).toBe(OPENED);
  });

  it('is in More actions in Files', async () => {
    const user = userEvent.setup();
    const { router } = await open('/files?path=/public/Steel Wheels/Data Integration');
    const grid = await screen.findByRole('grid', { name: 'Files in Data Integration' });
    const row = within(grid).getByRole('row', { name: /Load orders/ });
    await user.click(within(row).getByRole('button', { name: /Actions for/ }));
    await user.click(await screen.findByRole('menuitem', { name: 'Open in Pipelines' }));
    await waitFor(() => expect(router.state.location.pathname).toMatch(/\/content$/));
    expect((router.state.location.search as { url?: string }).url).toBe(OPENED);
  });

  it('is not offered without Studio Pipelines', async () => {
    await open(`/view?path=${encodeURIComponent(KTR)}`, EXTENSION_OVERLAYS);
    await screen.findByRole('button', { name: 'Run' });
    expect(screen.queryByRole('button', { name: 'Open in Pipelines' })).toBeNull();
  });
});
