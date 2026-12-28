/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { describe, expect, it } from 'vitest';
import { screen, within } from '@testing-library/react';
import { renderApp } from '../../test/render-app';
import { createFixtureRepoSource } from '../../api/mock/repo-fixture';
import { createFixtureSchedulerSource } from '../../api/mock/scheduler-fixture';
import { createFixtureDataSourceSource } from '../../api/mock/datasource-fixture';
import { createFixtureAdminSource } from '../../api/mock/admin-fixture';
import { createFixtureDatasetSource } from '../../api/mock/dataset-fixture';
import type { EngineState } from '../../api/bootstrap';

/** CWBA-1036: screens without the Analysis plugin. */

const engines = (analysis: boolean): EngineState[] => [
  { id: 'reporting', runtime: true, designer: true, fileTypes: ['prpt', 'prpti', 'xtable'] },
  { id: 'pipelines', runtime: true, designer: true, fileTypes: ['ktr', 'kjb'] },
  { id: 'analysis', runtime: analysis, designer: analysis, fileTypes: ['xview', 'xanalyzer'] },
];

const open = (at: string, analysis: boolean) =>
  renderApp(
    at,
    createFixtureRepoSource({ about: { engines: engines(analysis) } }),
    createFixtureSchedulerSource({ jobs: [] }),
    createFixtureDataSourceSource(),
    createFixtureAdminSource(),
    createFixtureDatasetSource(),
  );

describe('Without the Analysis plugin (CWBA-1036)', () => {
  it('keeps the analysis models out of the list, saying how many are kept', async () => {
    await open('/connections', false);
    const list = await screen.findByRole('list', { name: 'Databases and models' });
    expect(within(list).queryByText('SteelWheels')).not.toBeInTheDocument();
    expect(screen.getByText('2 analysis models are kept. They need the Analysis plugin.')).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: /^Analysis/ })).not.toBeInTheDocument();
  });

  it('says a published dataset\'s analysis model needs the plugin', async () => {
    await open('/datasets', false);
    const list = await screen.findByRole('list', { name: 'Datasets' });
    const tag = within(list).getAllByText('Needs the Analysis plugin')[0]!;
    expect(tag).toHaveAttribute('title', expect.stringMatching(/^Analysis model: needs the Analysis plugin/));
  });

  it('with the plugin, lists every model and tags nothing', async () => {
    await open('/connections', true);
    const list = await screen.findByRole('list', { name: 'Databases and models' });
    expect(within(list).getByText('SteelWheels')).toBeInTheDocument();
    expect(screen.queryByText(/analysis models? (is|are) kept/)).not.toBeInTheDocument();
    await open('/datasets', true);
    await screen.findAllByRole('list', { name: 'Datasets' });
    expect(screen.queryByText('Needs the Analysis plugin')).not.toBeInTheDocument();
  });
});
