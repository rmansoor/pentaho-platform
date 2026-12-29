/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { describe, expect, it } from 'vitest';
import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { renderApp, adminPageLink } from '../../test/render-app';
import { createFixtureRepoSource } from '../../api/mock/repo-fixture';
import { createFixtureSchedulerSource, SAMPLE_JOBS, type FixtureJob } from '../../api/mock/scheduler-fixture';
import { createFixtureDataSourceSource } from '../../api/mock/datasource-fixture';
import { createFixtureAdminSource } from '../../api/mock/admin-fixture';
import type { EngineState } from '../../api/bootstrap';

/** CWBA-1032: screens and schedules on a server without an engine plugin. */

const engines = (installed: Partial<Record<'reporting' | 'pipelines' | 'analysis', 'all' | 'runtime'>>): EngineState[] => [
  { id: 'reporting', fileTypes: ['prpt', 'prpti', 'xtable'] },
  { id: 'pipelines', fileTypes: ['ktr', 'kjb'] },
  { id: 'analysis', fileTypes: ['xview', 'xanalyzer'] },
].map((e) => {
  const has = installed[e.id as keyof typeof installed];
  return { ...e, runtime: !!has, designer: has === 'all' };
});

const noReporting = engines({ pipelines: 'all', analysis: 'all' });
const repo = (administrator: boolean, list = noReporting) => createFixtureRepoSource({ administrator, about: { engines: list } });
const REPORT = '/public/Steel Wheels/Reports/Buyer Report.prpt';

describe('A file whose engine is missing (CWBA-1032)', () => {
  it('opens to a message with Install it for an administrator, and Download', async () => {
    const { router } = await renderApp(`/view?path=${REPORT}`, repo(true));
    expect(await screen.findByText('This needs the Reporting plugin.')).toBeInTheDocument();
    expect(screen.queryByText(/No viewer/)).not.toBeInTheDocument();
    expect(screen.queryByTitle('Buyer Report')).not.toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'Download' })).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Schedule' })).not.toBeInTheDocument();
    await userEvent.setup().click(screen.getByRole('button', { name: 'Install it' }));
    await waitFor(() => expect(router.state.location.pathname).toBe('/admin'));
    expect(router.state.location.search).toEqual({ tab: 'catalog' });
  });

  it('asks anyone else to tell their administrator', async () => {
    await renderApp(`/view?path=${REPORT}`, repo(false));
    expect(await screen.findByText('This needs the Reporting plugin.')).toBeInTheDocument();
    expect(screen.getByText('Ask your administrator to install it.')).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Install it' })).not.toBeInTheDocument();
  });

  it('stays listed with a tag; its menu keeps Open and Download, without Edit, Run or Schedule', async () => {
    const user = userEvent.setup();
    await renderApp('/files?path=/public/Steel Wheels/Reports', repo(true));
    const grid = await screen.findByRole('grid', { name: 'Files in Reports' });
    const row = within(grid).getByText('Buyer Report').closest('[role="row"]') as HTMLElement;
    expect(within(row).getByText('Needs the Reporting plugin')).toBeInTheDocument();
    await user.click(within(row).getByRole('button', { name: 'Actions for Buyer Report' }));
    const menu = await screen.findByRole('menu');
    await waitFor(() => expect(within(menu).queryByText('Checking your permissions…')).not.toBeInTheDocument());
    expect(within(menu).getByRole('menuitem', { name: 'Open' })).toBeInTheDocument();
    expect(within(menu).getByRole('menuitem', { name: /^Download/ })).toBeInTheDocument();
    for (const gone of [/^Edit/, /^Run in background/, /^Schedule/]) expect(within(menu).queryByRole('menuitem', { name: gone })).not.toBeInTheDocument();
  });

  it('with only the designer missing, views and schedules but has no Edit', async () => {
    const user = userEvent.setup();
    await renderApp('/files?path=/public/Steel Wheels/Reports', repo(true, engines({ reporting: 'runtime', pipelines: 'all', analysis: 'all' })));
    const grid = await screen.findByRole('grid', { name: 'Files in Reports' });
    const row = within(grid).getByText('Buyer Report').closest('[role="row"]') as HTMLElement;
    expect(within(row).queryByText(/Needs the/)).not.toBeInTheDocument();
    await user.click(within(row).getByRole('button', { name: 'Actions for Buyer Report' }));
    const menu = await screen.findByRole('menu');
    await waitFor(() => expect(within(menu).queryByText('Checking your permissions…')).not.toBeInTheDocument());
    expect(within(menu).getByRole('menuitem', { name: /^Schedule/ })).toBeInTheDocument();
    expect(within(menu).queryByRole('menuitem', { name: /^Edit/ })).not.toBeInTheDocument();
  });

  it('changes nothing on a server that doesn\'t list engines', async () => {
    const user = userEvent.setup();
    await renderApp('/files?path=/public/Steel Wheels/Reports', createFixtureRepoSource());
    const grid = await screen.findByRole('grid', { name: 'Files in Reports' });
    const row = within(grid).getByText('Buyer Report').closest('[role="row"]') as HTMLElement;
    await user.click(within(row).getByRole('button', { name: 'Actions for Buyer Report' }));
    const menu = await screen.findByRole('menu');
    await waitFor(() => expect(within(menu).queryByText('Checking your permissions…')).not.toBeInTheDocument());
    expect(within(menu).getByRole('menuitem', { name: /^Edit/ })).toBeInTheDocument();
  });
});

describe('Schedules of a missing engine (CWBA-1032)', () => {
  const paused: FixtureJob = {
    ...SAMPLE_JOBS[0]!,
    state: 'PAUSED',
    extra: [{ name: 'helix.pausedFor', value: 'reporting' }],
  };
  const resumed: FixtureJob = { ...SAMPLE_JOBS[2]!, extra: [{ name: 'helix.missedRuns', value: '3' }] };

  it('show the reason, can\'t be resumed or run by hand, and are counted above the list', async () => {
    const scheduler = createFixtureSchedulerSource({ jobs: [paused, SAMPLE_JOBS[1]!, resumed] });
    await renderApp('/schedules', repo(true), scheduler);
    const table = await screen.findByRole('table', { name: 'Schedules' });
    const row = within(table).getByRole('rowheader', { name: /Inventory daily/ }).closest('tr')!;
    expect(within(row).getByText('Paused: needs the Reporting plugin')).toBeInTheDocument();
    const resume = within(row).getByRole('button', { name: 'Resume Inventory daily' });
    expect(resume).toHaveAttribute('aria-disabled', 'true');
    expect(resume).toHaveAttribute('title', 'This needs the Reporting plugin.');
    expect(within(row).getByRole('button', { name: 'Run Inventory daily now' })).toHaveAttribute('aria-disabled', 'true');
    await userEvent.setup().click(resume);
    expect(scheduler.requests).toEqual([]);
    // still deletable and editable
    expect(within(row).getByRole('button', { name: 'Delete Inventory daily' })).not.toHaveAttribute('aria-disabled', 'true');
    expect(screen.getByText('1 schedule is paused until the Reporting plugin is installed. They resume by themselves.')).toBeInTheDocument();

    // a schedule a person paused keeps its Resume
    const own = within(table).getByRole('rowheader', { name: /Top customers weekly/ }).closest('tr')!;
    expect(within(own).getByText('Paused')).toBeInTheDocument();
    expect(within(own).getByRole('button', { name: 'Resume Top customers weekly' })).not.toHaveAttribute('aria-disabled', 'true');

    // resumed after the engine came back: the missed runs are named, not made up
    const back = within(table).getByRole('rowheader', { name: /Orders refresh/ }).closest('tr')!;
    expect(within(back).getByText('3 runs were missed while paused')).toBeInTheDocument();
  });

  it('can be found under Blocked as well as Paused', async () => {
    await renderApp('/schedules', repo(true), createFixtureSchedulerSource());
    const state = await screen.findByRole('combobox', { name: 'State' });
    expect(within(state).getByRole('option', { name: 'Blocked' })).toBeInTheDocument();
  });
});

describe('Engines on Administration > Plugins (CWBA-1032)', () => {
  it('lists each engine, installed or not, with Install for the missing ones', async () => {
    const user = userEvent.setup();
    await renderApp(
      '/admin',
      repo(true, engines({ reporting: 'runtime', analysis: 'all' })),
      createFixtureSchedulerSource({ jobs: [] }),
      createFixtureDataSourceSource(),
      createFixtureAdminSource(),
    );
    await user.click(await adminPageLink('Installed plugins'));
    const card = (await screen.findByRole('heading', { name: 'Engines' })).closest('div')!;
    const item = (name: string) => within(card).getByText(name).closest('li')!;
    expect(within(item('Reporting')).getByText('Designer not installed')).toBeInTheDocument();
    expect(within(item('Pipelines')).getByText('Not installed')).toBeInTheDocument();
    expect(within(item('Analysis')).getByText('Installed')).toBeInTheDocument();
    expect(within(item('Analysis')).queryByRole('button', { name: 'Install it' })).not.toBeInTheDocument();
    await user.click(within(item('Pipelines')).getByRole('button', { name: 'Install it' }));
    expect((await screen.findAllByText('Plugins from the portal')).length).toBeGreaterThan(0);
  });
});
