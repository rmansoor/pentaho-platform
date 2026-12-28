/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { beforeEach, describe, expect, it, vi } from 'vitest';
import { cleanup, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { renderApp, adminPageLink } from '../../test/render-app';
import { createFixtureRepoSource } from '../../api/mock/repo-fixture';
import { createFixtureSchedulerSource } from '../../api/mock/scheduler-fixture';
import { createFixtureDataSourceSource } from '../../api/mock/datasource-fixture';
import { createFixtureAdminSource } from '../../api/mock/admin-fixture';
import { createFixtureDatasetSource } from '../../api/mock/dataset-fixture';
import { createFixturePluginMenuSource, EXTENSION_OVERLAYS } from '../../api/mock/plugin-menu-fixture';
import { pipelineRuns } from '../../api/pipeline-runs';
import type { EngineState } from '../../api/bootstrap';

/** CWBA-1034: screens without the Pipelines plugin, or with its runtime but not its designer. */

const engines = (pipelines: 'none' | 'runtime' | 'all'): EngineState[] => [
  { id: 'reporting', runtime: true, designer: true, fileTypes: ['prpt', 'prpti', 'xtable'] },
  { id: 'pipelines', runtime: pipelines !== 'none', designer: pipelines === 'all', fileTypes: ['ktr', 'kjb'] },
  { id: 'analysis', runtime: true, designer: true, fileTypes: ['xview', 'xanalyzer'] },
];

const PIPELINES_OVERLAY = {
  id: 'startup.studioPipelines',
  priority: 4,
  source: `<overlay id="startup.studioPipelines" priority="4">
    <menubar id="newmenu">
      <menuitem id="studio-new-pipeline" label="Pipeline" command="mantleXulHandler.openUrl('Pipeline','Pipeline','api/repos/studio-pipelines/pipelines.edit')"/>
    </menubar>
  </overlay>`,
};
const KTR = '/public/Steel Wheels/Data Integration/Load orders.ktr';

const open = (at: string, pipelines: 'none' | 'runtime' | 'all', datasets = createFixtureDatasetSource()) =>
  renderApp(
    at,
    createFixtureRepoSource({ about: { engines: engines(pipelines) } }),
    createFixtureSchedulerSource({ jobs: [] }),
    createFixtureDataSourceSource(),
    createFixtureAdminSource(),
    datasets,
    createFixturePluginMenuSource([...EXTENSION_OVERLAYS, PIPELINES_OVERLAY]),
  );

describe('Without the Pipelines plugin (CWBA-1034)', () => {
  beforeEach(() => {
    vi.spyOn(pipelineRuns, 'status').mockResolvedValue({ enabled: true, ready: true });
  });

  it('has no Pipeline runs page and no Transformations card; nothing breaks', async () => {
    const user = userEvent.setup();
    await open('/admin', 'none');
    await adminPageLink('Data storage');
    expect(screen.queryByRole('link', { name: 'Pipeline runs' })).not.toBeInTheDocument();
    await user.click(await adminPageLink('Data storage'));
    expect(await screen.findByRole('heading', { name: 'Uploaded files' })).toBeInTheDocument();
    expect(screen.queryByRole('heading', { name: 'Transformations for datasets' })).not.toBeInTheDocument();
  });

  it('answers an address of the Pipeline runs page with the message', async () => {
    await open('/admin?tab=pdi', 'none');
    expect(await screen.findByText('This needs the Pipelines plugin.')).toBeInTheDocument();
  });

  it('offers no transformation as a new dataset\'s source', async () => {
    await open('/datasets/new', 'none');
    await screen.findByRole('radio', { name: 'Upload a file' });
    expect(screen.queryByRole('radio', { name: 'Pipeline (transformation)' })).not.toBeInTheDocument();
  });

  it('keeps an existing transformation dataset, saying it can\'t be loaded again until Pipelines is back', async () => {
    const datasets = createFixtureDatasetSource();
    datasets.transformations.set('/public/etl/orders.ktr', { steps: ['Out'], parameters: {} });
    const user = userEvent.setup();
    await open('/datasets/new', 'all', datasets);
    await user.type(await screen.findByLabelText('Name'), 'Daily orders');
    await user.click(screen.getByRole('radio', { name: 'Pipeline (transformation)' }));
    await user.type(screen.getByLabelText('Transformation'), '/public/etl/orders.ktr');
    await user.selectOptions(await screen.findByLabelText('Step'), 'Out');
    await user.click(screen.getByRole('button', { name: 'Preview data' }));
    await screen.findByRole('region', { name: 'First rows' });
    cleanup();

    await open('/datasets/daily-orders', 'none', datasets);
    expect(await screen.findByText('This needs the Pipelines plugin.')).toBeInTheDocument();
    expect(screen.getByText("Its data stays as last loaded; it can't be loaded again until then.")).toBeInTheDocument();
    expect(screen.getByRole('radio', { name: 'Pipeline (transformation)' })).toBeChecked();
  });

  it('opens a transformation to the message, with no Run panel or Open in Pipelines', async () => {
    await open(`/view?path=${encodeURIComponent(KTR)}`, 'none');
    expect(await screen.findByText('This needs the Pipelines plugin.')).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Run' })).not.toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Open in Pipelines' })).not.toBeInTheDocument();
  });

  it('with the runtime but not Studio Pipelines: runs, but nothing opens in Pipelines', async () => {
    const user = userEvent.setup();
    await open('/files?path=/public/Steel Wheels/Data Integration', 'runtime');
    const grid = await screen.findByRole('grid', { name: 'Files in Data Integration' });
    const row = within(grid).getByRole('row', { name: /Load orders/ });
    await user.click(within(row).getByRole('button', { name: /Actions for/ }));
    const menu = await screen.findByRole('menu');
    await waitFor(() => expect(within(menu).queryByText('Checking your permissions…')).not.toBeInTheDocument());
    expect(within(menu).getByRole('menuitem', { name: /^Schedule/ })).toBeInTheDocument();
    expect(within(menu).queryByRole('menuitem', { name: 'Open in Pipelines' })).not.toBeInTheDocument();
  });

  it('with everything installed, all of it is there', async () => {
    await open('/admin', 'all');
    expect(await adminPageLink('Pipeline runs')).toBeInTheDocument();
  });
});
