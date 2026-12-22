import { afterEach, describe, expect, it, vi } from 'vitest';
import { screen, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { renderApp } from '../../test/render-app';
import { createFixtureRepoSource } from '../../api/mock/repo-fixture';
import { createFixtureSchedulerSource } from '../../api/mock/scheduler-fixture';
import { createFixtureDataSourceSource } from '../../api/mock/datasource-fixture';
import { createFixtureAdminSource, SAMPLE_INSTALLED_PLUGINS } from '../../api/mock/admin-fixture';
import { httpAdminSource } from '../../api/admin';
import { ApiError } from '../../api/http';
import { applyLanguage } from '../../i18n';
import { admin as de } from '../../i18n/de/admin';
import { admin as en } from '../../i18n/en/admin';

afterEach(() => {
  vi.restoreAllMocks();
  applyLanguage('en');
});

async function openPluginsTab(admin = createFixtureAdminSource(), tab = 'Plugins') {
  const user = userEvent.setup();
  await renderApp('/admin', createFixtureRepoSource(), createFixtureSchedulerSource({ jobs: [] }), createFixtureDataSourceSource(), admin);
  await user.click(await screen.findByRole('tab', { name: tab }));
  return user;
}

const rowOf = (table: HTMLElement, name: string) => within(table).getByRole('rowheader', { name: new RegExp(name) }).closest('tr')!;

describe('Plugins tab', () => {
  it('lists built-in and Plugin Manager plugins with version, origin and status', async () => {
    await openPluginsTab();
    const table = await screen.findByRole('table', { name: 'Installed plugins' });
    expect(within(table).getAllByRole('row')).toHaveLength(1 + SAMPLE_INSTALLED_PLUGINS.plugins.length);

    const cda = rowOf(table, 'Community Data Access');
    expect(cda).toHaveTextContent('11.1.0.0-SNAPSHOT');
    expect(cda).toHaveTextContent('Built in');
    expect(within(cda).getByText('Running')).toBeInTheDocument();

    const reporting = rowOf(table, 'Studio Reporting');
    expect(reporting).toHaveTextContent('Plugin Manager');
    expect(reporting).toHaveTextContent('Installed by admin on 2026-12-22');
    expect(reporting).toHaveTextContent('SHA-256 9f86d081884c');
    expect(reporting).toHaveTextContent('Helix');

    expect(within(rowOf(table, 'old-reports')).getByText('Turned off')).toBeInTheDocument();
    expect(rowOf(table, 'old-reports')).toHaveTextContent('—');
    expect(within(rowOf(table, 'Studio Pipelines')).getByText('Restart needed')).toBeInTheDocument();
  });

  it('says why a plugin failed', async () => {
    await openPluginsTab();
    const failed = rowOf(await screen.findByRole('table', { name: 'Installed plugins' }), 'sales-widgets');
    expect(within(failed).getByText('Failed')).toBeInTheDocument();
    expect(failed).toHaveTextContent('class org.example.SalesWidget not found');
  });

  it('says when a change waits for a restart, and not otherwise', async () => {
    await openPluginsTab();
    expect(await screen.findByRole('status')).toHaveTextContent('A change waits for the next start of the server.');
  });

  it('has no restart note when nothing waits', async () => {
    await openPluginsTab(createFixtureAdminSource({ plugins: { restartNeeded: false, plugins: [] } }));
    expect(await screen.findByText('No plugins are installed.')).toBeInTheDocument();
    expect(screen.queryByText('A change waits for the next start of the server.')).not.toBeInTheDocument();
  });

  it('offers nothing that changes plugins', async () => {
    await openPluginsTab();
    const panel = (await screen.findByRole('table', { name: 'Installed plugins' })).closest('[role="tabpanel"]') ?? document.body;
    const buttons = within(panel as HTMLElement).queryAllByRole('button').map((b) => b.getAttribute('aria-label') ?? b.textContent);
    expect(buttons).toEqual(['Refresh']);
  });

  it('tells a user who may not see plugins so', async () => {
    const admin = createFixtureAdminSource();
    admin.getInstalledPlugins = async () => {
      throw new ApiError(403, '/pentaho/api/plugin-manager/v1/installed', '403 Forbidden');
    };
    await openPluginsTab(admin);
    expect(await screen.findByRole('alert')).toHaveTextContent('Only administrators can see the plugins.');
  });

  it('is in German too', async () => {
    applyLanguage('de_DE');
    await openPluginsTab(createFixtureAdminSource(), 'Plugins');
    const table = await screen.findByRole('table', { name: 'Installierte Plugins' });
    expect(within(rowOf(table, 'Community Data Access')).getByText('Läuft')).toBeInTheDocument();
    expect(rowOf(table, 'Community Data Access')).toHaveTextContent('Mitgeliefert');
    expect(within(rowOf(table, 'Studio Pipelines')).getByText('Neustart nötig')).toBeInTheDocument();
  });

  it('has every text in both languages', () => {
    expect(Object.keys(de.plugins).sort()).toEqual(Object.keys(en.plugins).sort());
    expect(Object.keys(de.plugins.status).sort()).toEqual(Object.keys(en.plugins.status).sort());
  });

  it('reads the Plugin Manager API v1', async () => {
    const fetch = vi.spyOn(globalThis, 'fetch').mockResolvedValue(
      new Response(JSON.stringify(SAMPLE_INSTALLED_PLUGINS), { status: 200, headers: { 'Content-Type': 'application/json' } }),
    );
    const got = await httpAdminSource.getInstalledPlugins();
    expect(String(fetch.mock.calls[0]![0])).toMatch(/\/api\/plugin-manager\/v1\/installed$/);
    expect(got.plugins.map((p) => p.id)).toEqual(SAMPLE_INSTALLED_PLUGINS.plugins.map((p) => p.id));
  });
});
