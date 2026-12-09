import { afterEach, describe, expect, it } from 'vitest';
import { screen, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { renderApp } from '../../test/render-app';
import { createFixtureRepoSource } from '../../api/mock/repo-fixture';
import { createFixtureSchedulerSource } from '../../api/mock/scheduler-fixture';
import { createFixtureDataSourceSource } from '../../api/mock/datasource-fixture';
import { createFixtureAdminSource } from '../../api/mock/admin-fixture';
import { createFixtureDatasetSource } from '../../api/mock/dataset-fixture';
import { createFixturePluginMenuSource } from '../../api/mock/plugin-menu-fixture';
import { createFixtureTraySource, type TrayFixtureMode } from '../../api/mock/tray-fixture';
import { applyLanguage } from '../../i18n';

afterEach(() => applyLanguage('en'));

async function openTrayTab(mode: TrayFixtureMode = 'normal') {
  const user = userEvent.setup();
  await renderApp(
    '/admin',
    createFixtureRepoSource(),
    createFixtureSchedulerSource({ jobs: [] }),
    createFixtureDataSourceSource(),
    createFixtureAdminSource(),
    createFixtureDatasetSource(),
    createFixturePluginMenuSource(),
    createFixtureTraySource({ mode }),
  );
  await user.click(await screen.findByRole('tab', { name: 'Tray' }));
  return user;
}

const rowNames = (table: HTMLElement) =>
  within(table).getAllByRole('row').slice(1).map((r) => within(r).getByRole('rowheader').querySelector('span')!.textContent);

describe('Tray tab', () => {
  it('summarises the environment and lists every worker', async () => {
    await openTrayTab();
    const table = await screen.findByRole('table', { name: 'Workers' });
    expect(rowNames(table)).toEqual(['etl-box (9.4)', 'worker-01', 'worker-02', 'worker-03', 'worker-04', 'worker-05', 'worker-06']);

    const summary = screen.getByRole('heading', { name: 'Execution environment' }).closest('div')!.parentElement!;
    expect(within(summary).getByText('Slots in use').nextSibling).toHaveTextContent('4 of 10');
    expect(within(summary).getByText('Waiting for approval')).toBeInTheDocument();

    const w1 = within(table).getByRole('rowheader', { name: /worker-01/ }).closest('tr')!;
    expect(w1).toHaveTextContent('Online');
    expect(w1).toHaveTextContent('https://worker-01.internal:8081');
    expect(w1).toHaveTextContent('3 / 4');
    expect(w1).toHaveTextContent('region=eu-west');

    const legacy = within(table).getByRole('rowheader', { name: /etl-box/ }).closest('tr')!;
    expect(within(legacy).getByText('Legacy')).toBeInTheDocument();
    expect(legacy).toHaveTextContent('Never');
  });

  it('warns about stale workers and marks their heartbeat late', async () => {
    await openTrayTab();
    expect(await screen.findByText('1 worker has missed heartbeats. Check it before sending work.')).toBeInTheDocument();
    const table = screen.getByRole('table', { name: 'Workers' });
    const stale = within(table).getByRole('rowheader', { name: /worker-03/ }).closest('tr')!;
    expect(within(stale).getByTitle('Late: missed 3 heartbeats')).toBeInTheDocument();
    const offline = within(table).getByRole('rowheader', { name: /worker-04/ }).closest('tr')!;
    expect(within(offline).queryByTitle('Late: missed 3 heartbeats')).toBeNull();
  });

  it('filters by state, label and text, and clears the filters', async () => {
    const user = await openTrayTab();
    const table = await screen.findByRole('table', { name: 'Workers' });

    await user.selectOptions(screen.getByLabelText('State'), 'STALE');
    expect(rowNames(table)).toEqual(['worker-03']);
    await user.selectOptions(screen.getByLabelText('State'), '');

    await user.click(within(table).getAllByTitle('Show only workers labelled tier=heavy')[0]!);
    expect(rowNames(table)).toEqual(['worker-01', 'worker-02', 'worker-06']);
    await user.click(screen.getByRole('button', { name: 'Stop filtering on tier=heavy' }));

    await user.type(screen.getByLabelText('Search workers'), 'zzz');
    expect(screen.getByText('No workers match these filters')).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: 'Clear filters' }));
    expect(rowNames(screen.getByRole('table', { name: 'Workers' }))).toHaveLength(7);
  });

  it('sorts by state, with workers that need attention first', async () => {
    const user = await openTrayTab();
    const table = await screen.findByRole('table', { name: 'Workers' });
    await user.click(within(table).getByRole('button', { name: 'State' }));
    expect(rowNames(table).slice(0, 3)).toEqual(['worker-03', 'worker-04', 'worker-05']);
    expect(within(table).getByRole('columnheader', { name: /State/ })).toHaveAttribute('aria-sort', 'ascending');
  });

  it('opens a worker with its figures and state history', async () => {
    const user = await openTrayTab();
    const table = await screen.findByRole('table', { name: 'Workers' });
    await user.click(within(table).getByRole('button', { name: 'Open details for worker-02' }));
    const sheet = await screen.findByRole('dialog', { name: 'Worker worker-02' });
    expect(within(sheet).getByText('carte-worker-21ab')).toBeInTheDocument();
    expect(within(sheet).getByText('Draining')).toBeInTheDocument();
    const history = await within(sheet).findByRole('list', { name: 'State history' });
    const items = within(history).getAllByRole('listitem');
    expect(items[0]).toHaveTextContent('Online → Draining');
    expect(items[0]).toHaveTextContent('drained by admin · admin');
    expect(items[1]).toHaveTextContent('Online');
  });

  it('shows the legacy worker without figures', async () => {
    const user = await openTrayTab();
    const table = await screen.findByRole('table', { name: 'Workers' });
    await user.click(within(table).getByRole('button', { name: 'Open details for etl-box (9.4)' }));
    const sheet = await screen.findByRole('dialog', { name: 'Worker etl-box (9.4)' });
    expect(within(sheet).getByText(/No figures yet/)).toBeInTheDocument();
  });

  it('explains the setup when Tray is not configured', async () => {
    await openTrayTab('disabled');
    expect(await screen.findByRole('heading', { name: 'Tray isn’t set up on this server' })).toBeInTheDocument();
    expect(screen.getByText(/tray\.adminToken=/)).toBeInTheDocument();
    expect(screen.getByText(/<tray>/)).toBeInTheDocument();
    expect(screen.queryByRole('table')).toBeNull();
  });

  it('names the missing setting when the configuration is incomplete', async () => {
    await openTrayTab('incomplete');
    expect(await screen.findByRole('heading', { name: 'Tray settings are incomplete' })).toBeInTheDocument();
    expect(screen.getByRole('alert')).toHaveTextContent('Fix tray.properties: tray.adminToken is not set.');
  });

  it('says so when Tray is down, without hiding Try again', async () => {
    await openTrayTab('unreachable');
    const alert = await screen.findByRole('alert');
    expect(alert).toHaveTextContent('Tray can’t be reached');
    expect(alert).toHaveTextContent('https://tray.internal:8443');
    expect(within(alert).getByRole('button', { name: 'Try again' })).toBeInTheDocument();
  });

  it('points at the admin token when Tray refuses the server', async () => {
    await openTrayTab('auth-failed');
    expect(await screen.findByRole('alert')).toHaveTextContent('Tray refused this server');
  });

  it('tells how to add the first worker', async () => {
    await openTrayTab('empty');
    expect(await screen.findByText('No workers registered yet')).toBeInTheDocument();
    expect(screen.getByText(/TRAY_URL and TRAY_TOKEN/)).toBeInTheDocument();
  });

  it('is translated into German', async () => {
    await applyLanguage('de_DE');
    const user = userEvent.setup();
    await renderApp('/admin', createFixtureRepoSource(), createFixtureSchedulerSource({ jobs: [] }), createFixtureDataSourceSource(), createFixtureAdminSource(), createFixtureDatasetSource(), createFixturePluginMenuSource(), createFixtureTraySource());
    await user.click(await screen.findByRole('tab', { name: 'Tray' }));
    const table = await screen.findByRole('table', { name: 'Worker' });
    expect(within(table).getByRole('columnheader', { name: /Letztes Lebenszeichen/ })).toBeInTheDocument();
    expect(screen.getByText('Ausführungsumgebung')).toBeInTheDocument();
    expect(screen.getByText(/1 Worker hat Lebenszeichen verpasst/)).toBeInTheDocument();
  });
});
