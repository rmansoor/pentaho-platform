/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { afterEach, describe, expect, it, vi } from 'vitest';
import { screen, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { renderApp, adminPageLink } from '../../test/render-app';
import { createFixtureRepoSource } from '../../api/mock/repo-fixture';
import { createFixtureSchedulerSource } from '../../api/mock/scheduler-fixture';
import { createFixtureDataSourceSource } from '../../api/mock/datasource-fixture';
import { createFixtureAdminSource, SAMPLE_INSTALLED_PLUGINS } from '../../api/mock/admin-fixture';
import { httpAdminSource } from '../../api/admin';
import { ApiError } from '../../api/http';
import { PluginForbiddenError, PluginRefusedError } from '../../api/plugin-manager';
import { errorText, refusalLines, sourceName } from './PluginsTab';
import { applyLanguage } from '../../i18n';
import { admin as de } from '../../i18n/de/admin';
import { admin as en } from '../../i18n/en/admin';

afterEach(async () => {
  vi.restoreAllMocks();
  await applyLanguage('en');
});

async function openPluginsTab(admin = createFixtureAdminSource(), tab = 'Installed plugins', list?: string) {
  const user = userEvent.setup();
  await renderApp('/admin', createFixtureRepoSource(), createFixtureSchedulerSource({ jobs: [] }), createFixtureDataSourceSource(), admin);
  await user.click(await adminPageLink(tab, list));
  return user;
}

const rowOf = (table: HTMLElement, name: string) => within(table).getByRole('rowheader', { name: new RegExp(name) }).closest('tr')!;


/** A plugin row's action, through its "More actions" menu (CWBA-785, AD1). */
async function choose(user: ReturnType<typeof userEvent.setup>, plugin: string, action: string) {
  await user.click(await screen.findByRole('button', { name: `More actions for ${plugin}` }));
  await user.click(await screen.findByRole('menuitem', { name: action }));
}

describe('Plugins tab', () => {
  it('lists built-in and Plugin Manager plugins with version, origin and status', async () => {
    await openPluginsTab();
    const table = await screen.findByRole('table', { name: 'Installed plugins' });
    // the platform's own parts (common-ui, data-access) aren't listed as plugins
    expect(within(table).getAllByRole('row')).toHaveLength(1 + SAMPLE_INSTALLED_PLUGINS.plugins.filter((p) => !p.part).length);
    expect(within(table).queryByRole('rowheader', { name: /Common UI/ })).not.toBeInTheDocument();

    const bus = rowOf(table, 'Report prompt libraries');
    expect(bus).toHaveTextContent('11.1.0.0-SNAPSHOT');
    expect(bus).toHaveTextContent('Comes with Helix');
    expect(within(bus).getByText('Running')).toBeInTheDocument();
    expect(rowOf(table, 'old-reports')).toHaveTextContent('Added outside the Plugin Manager');

    const reporting = rowOf(table, 'Studio Reporting');
    expect(reporting).toHaveTextContent('Plugin Manager');
    expect(reporting).toHaveTextContent('Installed by admin on 2026\u201112\u201122');
    expect(reporting).toHaveTextContent('SHA-256 9f86d081884c');
    expect(reporting).toHaveTextContent('studio-reporting-0.2.0.hpk');
    expect(reporting).toHaveTextContent('Helix');

    expect(within(rowOf(table, 'old-reports')).getByText('Turned off')).toBeInTheDocument();
    expect(rowOf(table, 'old-reports')).toHaveTextContent('—');
    expect(within(rowOf(table, 'Studio Pipelines')).getByText('Restart needed')).toBeInTheDocument();
  });

  it('shows the platform’s own parts only when asked (CWBA-761)', async () => {
    const user = await openPluginsTab();
    const table = await screen.findByRole('table', { name: 'Installed plugins' });
    await user.click(screen.getByRole('checkbox', { name: 'Show the platform’s own parts (2)' }));
    expect(rowOf(table, 'Common UI')).toHaveTextContent('Part of the platform');
    expect(rowOf(table, 'Pentaho Data Access')).toHaveTextContent('Part of the platform');
    expect(within(rowOf(table, 'Pentaho Data Access')).queryAllByRole('button')).toHaveLength(0);
    await user.click(screen.getByRole('checkbox', { name: 'Show the platform’s own parts (2)' }));
    expect(within(table).queryByRole('rowheader', { name: /Common UI/ })).not.toBeInTheDocument();
  });

  it('says when CDF or CDE files need the Legacy dashboards packages, and lists them (CWBA-774)', async () => {
    const legacyDashboards = {
      installed: false,
      files: [
        { path: '/public/Sales/board.wcdf', kind: 'wcdf', owner: 'suzy', lastModified: '2025-03-01T10:00:00Z' },
        { path: '/public/Sales/q.cda', kind: 'cda', owner: null, lastModified: null },
      ],
    };
    const user = await openPluginsTab(createFixtureAdminSource({ legacyDashboards }));
    const notice = await screen.findByRole('status', { name: 'Legacy dashboards' });
    expect(notice).toHaveTextContent('This server has 2 CDF or CDE dashboards');
    expect(notice).toHaveTextContent('Nothing is installed automatically.');
    expect(within(notice).getByRole('link', { name: 'Download as CSV' })).toHaveAttribute(
      'href',
      expect.stringMatching(/\/plugin-manager\/v1\/legacy-dashboards\?format=csv$/),
    );
    await user.click(within(notice).getByRole('button', { name: 'Show the files' }));
    const list = within(notice).getByRole('table', { name: 'Files that need the Legacy dashboards' });
    expect(rowOf(list, '/public/Sales/board.wcdf')).toHaveTextContent('CDE dashboardsuzy2025-03-01');
    expect(rowOf(list, '/public/Sales/q.cda')).toHaveTextContent('CDA query');
  });

  it('shows no notice on a server without legacy files', async () => {
    await openPluginsTab();
    await screen.findByRole('table', { name: 'Installed plugins' });
    expect(screen.queryByRole('status', { name: 'Legacy dashboards' })).not.toBeInTheDocument();
  });

  it('lists legacy files without the warning when the packages are installed', async () => {
    const legacyDashboards = { installed: true, files: [{ path: '/public/a.xcdf', kind: 'xcdf', owner: 'admin', lastModified: null }] };
    await openPluginsTab(createFixtureAdminSource({ legacyDashboards }));
    const section = await screen.findByRole('region', { name: 'Legacy dashboards' });
    expect(section).toHaveTextContent('Files that use the Legacy dashboards: 1.');
    expect(screen.queryByRole('status', { name: 'Legacy dashboards' })).not.toBeInTheDocument();
  });

  it('names the package a plugin came from', () => {
    expect(sourceName('file:/tmp/helix/studio-reporting-0.2.0.hpk')).toBe('studio-reporting-0.2.0.hpk');
    expect(sourceName('https://plugins.example.com/p/helix%20sso-1.0.hpk?x=1')).toBe('helix sso-1.0.hpk');
    expect(sourceName('upload:studio-reporting-0.2.0.hpk')).toBe('studio-reporting-0.2.0.hpk');
    expect(sourceName('C:\\pkgs\\a.hpk')).toBe('a.hpk');
  });

  it('shows what plugins.yaml could not match at the last start, and nothing when all was in place', async () => {
    const wanted = {
      file: '/opt/helix/plugins.yaml',
      checkedAt: '2026-12-22T10:00:00Z',
      error: null,
      steps: [
        { kind: 'keep', id: 'cda', message: null },
        { kind: 'problem', id: 'cdc-plugin', message: 'no package of cdc-plugin in ^1.2.0' },
      ],
    };
    await openPluginsTab(createFixtureAdminSource({ plugins: { ...structuredClone(SAMPLE_INSTALLED_PLUGINS), wanted } }));
    const banner = await screen.findByRole('alert', { name: "plugins.yaml couldn't be matched at the last start" });
    expect(banner).toHaveTextContent('/opt/helix/plugins.yaml');
    expect(banner).toHaveTextContent('cdc-plugin: no package of cdc-plugin in ^1.2.0');
    expect(banner).not.toHaveTextContent('cda');
  });

  it('shows no plugins.yaml banner when everything was in place', async () => {
    const wanted = { file: '/opt/helix/plugins.yaml', steps: [{ kind: 'keep', id: 'cda' }] };
    await openPluginsTab(createFixtureAdminSource({ plugins: { ...structuredClone(SAMPLE_INSTALLED_PLUGINS), wanted } }));
    await screen.findByRole('table', { name: 'Installed plugins' });
    expect(screen.queryByRole('alert', { name: /plugins.yaml/ })).toBeNull();
  });

  it('says plainly why a plugin failed, with the server’s message under Details (CWBA-843)', async () => {
    const user = await openPluginsTab();
    const failed = rowOf(await screen.findByRole('table', { name: 'Installed plugins' }), 'sales-widgets');
    expect(within(failed).getByText('Failed')).toBeInTheDocument();
    expect(failed).toHaveTextContent('A class the plugin needs is missing: org.example.SalesWidget.');
    const details = within(failed).getByText('Details');
    expect(within(failed).getByText(/ERROR_0011/)).not.toBeVisible();
    await user.click(details);
    expect(within(failed).getByText(/ERROR_0011 - Failed to register plugin sales-widgets/)).toBeVisible();
  });

  it('gives each kind of reason its own sentence, and an older server’s message as it is', async () => {
    const base = structuredClone(SAMPLE_INSTALLED_PLUGINS);
    const failed = (id: string, extra: object) => ({ id, name: id, builtIn: true, status: 'failed' as const, origin: 'added' as const, ...extra });
    base.plugins = [
      failed('bad-xml', { reason: 'SystemPathXmlPluginProvider.ERROR_0001 - Failed to process plugin in system/bad-xml', reasonCode: 'plugin-xml' }),
      failed('no-start', { reason: 'PluginManager.ERROR_0011 - Failed to register plugin no-start (caused by x)', reasonCode: 'not-registered', reasonSubject: 'x' }),
      failed('quiet', { reason: 'The plugin did not load. The server log from the last start says why.', reasonCode: 'unknown' }),
      failed('old-server', { reason: 'raw message from an older server' }),
      failed('new-kind', { reason: 'r', reasonCode: 'some-later-kind' }),
    ];
    await openPluginsTab(createFixtureAdminSource({ plugins: base }));
    const table = await screen.findByRole('table', { name: 'Installed plugins' });
    expect(rowOf(table, 'bad-xml')).toHaveTextContent('plugin.xml can’t be read'.replace('’', "'"));
    expect(rowOf(table, 'no-start')).toHaveTextContent("The plugin couldn't be started.");
    expect(rowOf(table, 'quiet')).toHaveTextContent("The plugin didn't load. The server log from the last start says why.");
    expect(within(rowOf(table, 'quiet')).queryByText('Details')).toBeNull();
    expect(rowOf(table, 'old-server')).toHaveTextContent('raw message from an older server');
    expect(within(rowOf(table, 'old-server')).queryByText('Details')).toBeNull();
    // a kind this page doesn't know yet: shown as its message, like an older server
    expect(rowOf(table, 'new-kind')).toHaveTextContent('r');
  });

  it('says when a change waits for a restart', async () => {
    await openPluginsTab();
    const banner = await screen.findByRole('status', { name: 'Waiting for the next start' });
    expect(banner).toHaveTextContent('Changes wait for the next start of the server.');
    expect(banner).toHaveTextContent('Install Studio Pipelines 0.3.0');
  });

  it('labels a plugin with only PDI steps and offers no Turn off for it (CWBA-589)', async () => {
    const steps = { id: 'cdc-plugin', name: 'CDC', version: '1.0.0', vendor: 'Helix', kind: 'pdi', builtIn: false, status: 'running' as const };
    await openPluginsTab(createFixtureAdminSource({ plugins: { restartNeeded: false, plugins: [steps] } }));
    const row = rowOf(await screen.findByRole('table', { name: 'Installed plugins' }), 'CDC');
    expect(row).toHaveTextContent("Pipeline steps, in the server's Kettle plugins");
    await userEvent.setup().click(within(row).getByRole('button', { name: 'More actions for CDC' }));
    expect(screen.getAllByRole('menuitem').map((m) => m.textContent)).toEqual(['Remove']);
  });

  it('has no restart note when nothing waits', async () => {
    await openPluginsTab(createFixtureAdminSource({ plugins: { restartNeeded: false, plugins: [] } }));
    expect(await screen.findByText('No plugins are installed.')).toBeInTheDocument();
    expect(screen.queryByText('Changes wait for the next start of the server.')).not.toBeInTheDocument();
  });

  it('offers changes only for Plugin Manager plugins that have none waiting', async () => {
    await openPluginsTab();
    const table = await screen.findByRole('table', { name: 'Installed plugins' });
    expect(within(rowOf(table, 'Report prompt libraries')).queryAllByRole('button')).toHaveLength(0);
    expect(within(rowOf(table, 'Studio Pipelines')).queryAllByRole('button')).toHaveLength(0);
    // one menu with text (CWBA-785, AD1)
    expect(within(rowOf(table, 'Studio Reporting')).getAllByRole('button').map((b) => b.getAttribute('aria-label'))).toEqual(['More actions for Studio Reporting']);
    await userEvent.setup().click(within(rowOf(table, 'Studio Reporting')).getByRole('button', { name: 'More actions for Studio Reporting' }));
    expect(screen.getAllByRole('menuitem').map((m) => m.textContent)).toEqual(['Turn off', 'Roll back', 'Remove']);
  });

  it('checks a package and shows what changes before staging it', async () => {
    const admin = createFixtureAdminSource();
    const user = await openPluginsTab(admin);
    await user.upload(await screen.findByLabelText('Plugin package (.hpk)'), new File(['x'], 'studio-reporting-0.3.0.hpk'));
    const dialog = await screen.findByRole('dialog', { name: 'Upgrade Studio Reporting?' });
    expect(dialog).toHaveTextContent('0.2.0 → 0.3.0');
    expect(dialog).toHaveTextContent('Helix >=1.0.0 <2.0.0');
    expect(dialog).toHaveTextContent('Signed by helix-release');
    expect(admin.pluginActions.calls).toEqual(['check studio-reporting-0.3.0.hpk']);
    await user.click(within(dialog).getByRole('button', { name: 'Upgrade at the next start' }));
    expect(await screen.findByText('Studio Reporting is upgraded to 0.3.0 at the next start.')).toBeInTheDocument();
    expect(admin.pluginActions.calls).toContain('upgrade studio-reporting-0.3.0.hpk');
    expect(await screen.findByRole('status', { name: 'Waiting for the next start' })).toHaveTextContent('Upgrade Studio Reporting to 0.3.0');
  });

  it('says a new connector is added at once, and that it is in use (CWBA-840)', async () => {
    const admin = createFixtureAdminSource();
    const user = await openPluginsTab(admin);
    expect(await screen.findByText('The plugins on this server. Most changes apply at the next start of the server; a new connector is added at once.')).toBeInTheDocument();
    await user.upload(await screen.findByLabelText('Plugin package (.hpk)'), new File(['x'], 'connector-redshift-0.1.0.hpk'));
    const dialog = await screen.findByRole('dialog', { name: 'Install connector-redshift?' });
    expect(dialog).toHaveTextContent('This connector is added at once; no restart is needed.');
    expect(dialog).not.toHaveTextContent('next start');
    await user.click(within(dialog).getByRole('button', { name: 'Install now' }));
    expect(await screen.findByText('connector-redshift 0.1.0 is installed and in use.')).toBeInTheDocument();
    expect(admin.pluginActions.calls).toContain('install connector-redshift-0.1.0.hpk');
    const table = await screen.findByRole('table', { name: 'Installed plugins' });
    expect(within(rowOf(table, 'connector-redshift')).getByText('Running')).toBeInTheDocument();
    expect(screen.queryByRole('status', { name: 'Waiting for the next start' })?.textContent ?? '').not.toContain('connector-redshift');
  });

  it('says which connectors of a live install can’t be used', async () => {
    const admin = createFixtureAdminSource();
    admin.pluginActions.stage = async () => ({ appliedNow: true, connectors: ['redshift'], connectorProblems: ['redshift: driver missing'] });
    const user = await openPluginsTab(admin);
    await user.upload(await screen.findByLabelText('Plugin package (.hpk)'), new File(['x'], 'connector-redshift-0.1.0.hpk'));
    await user.click(within(await screen.findByRole('dialog', { name: 'Install connector-redshift?' })).getByRole('button', { name: 'Install now' }));
    expect(await screen.findByText("connector-redshift 0.1.0 is installed, but some of its connectors can't be used: redshift: driver missing")).toBeInTheDocument();
  });

  it('keeps saying "at the next start" for any other install', async () => {
    const admin = createFixtureAdminSource();
    const user = await openPluginsTab(admin);
    await user.upload(await screen.findByLabelText('Plugin package (.hpk)'), new File(['x'], 'sales-1.0.0.hpk'));
    const dialog = await screen.findByRole('dialog', { name: 'Install sales?' });
    expect(dialog).toHaveTextContent('Nothing changes until the next start of the server');
    await user.click(within(dialog).getByRole('button', { name: 'Install at the next start' }));
    expect(await screen.findByText('sales 1.0.0 is installed at the next start.')).toBeInTheDocument();
  });

  it('says why a package is refused, until it is closed, and stages nothing (CWBA-1190)', async () => {
    const admin = createFixtureAdminSource();
    const user = await openPluginsTab(admin);
    await user.upload(await screen.findByLabelText('Plugin package (.hpk)'), new File(['x'], 'studio-reporting-0.1.0.hpk'));
    // a dialog, not a toast: a toast closed by itself before the reason could be read
    const dialog = await screen.findByRole('dialog', { name: 'studio-reporting-0.1.0.hpk can’t be installed' });
    expect(within(dialog).getByRole('alert')).toHaveTextContent(/not newer than the installed 0.2.0/);
    expect(within(dialog).queryByRole('button', { name: /next start/ })).not.toBeInTheDocument();
    expect(admin.pluginActions.calls).toEqual(['check studio-reporting-0.1.0.hpk']);
    await user.click(within(dialog).getByRole('button', { name: 'Close' }));
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument();
  });

  it('says what to do about an unsigned package (CWBA-1190)', async () => {
    const admin = createFixtureAdminSource();
    vi.spyOn(admin.pluginActions, 'check').mockRejectedValue(
      new PluginRefusedError([{ reason: 'UNSIGNED', message: 'connector-bigquery-0.1.0.hpk has no signature, and this server accepts only signed packages' }]),
    );
    const user = await openPluginsTab(admin);
    await user.upload(await screen.findByLabelText('Plugin package (.hpk)'), new File(['x'], 'connector-bigquery-0.1.0.hpk'));
    const dialog = await screen.findByRole('dialog', { name: 'connector-bigquery-0.1.0.hpk can’t be installed' });
    expect(dialog).toHaveTextContent('has no signature, and this server accepts only signed packages');
    expect(dialog).toHaveTextContent('Install a signed version of the plugin.');
    expect(dialog).toHaveTextContent('allow-unsigned');
  });

  it('says why a request was refused with 403, by what refused it (CWBA-1190)', async () => {
    const admin = createFixtureAdminSource();
    vi.spyOn(admin.pluginActions, 'check').mockRejectedValue(new PluginForbiddenError('/check', 'server', "This can't be checked now"));
    const user = await openPluginsTab(admin);
    await user.upload(await screen.findByLabelText('Plugin package (.hpk)'), new File(['x'], 'sales-1.0.0.hpk'));
    const dialog = await screen.findByRole('dialog', { name: 'sales-1.0.0.hpk can’t be installed' });
    expect(dialog).toHaveTextContent("The server refused it: This can't be checked now");

    expect(errorText(new PluginForbiddenError('/check', 'permission'))).toBe('You need the Manage Plugins permission to see and change plugins.');
    expect(errorText(new PluginForbiddenError('/check', 'token'))).toBe('The page’s security token was refused. Reload the page and try again.');
    expect(refusalLines(new PluginRefusedError([{ reason: 'CLASH', message: 'not newer' }]))).toEqual([{ message: 'not newer' }]);
    expect(refusalLines(new PluginRefusedError([{ reason: 'HELIX_VERSION', message: 'needs 12' }]))[0]!.hint).toBe('Get a version of the plugin for this Helix version.');
  });

  it('tells apart the 403s the check can get (CWBA-1190)', async () => {
    let answer: () => Response = () => new Response(null, { status: 403 });
    vi.spyOn(globalThis, 'fetch').mockImplementation(async (input) => {
      if (String(input).includes('/csrf/token')) return new Response(null, { status: 204, headers: { 'X-CSRF-HEADER': 'X-CSRF-TOKEN', 'X-CSRF-TOKEN': 'tok' } });
      return answer();
    });
    const check = () =>
      httpAdminSource.pluginActions.check(new File(['x'], 'a-1.0.0.hpk')).then(
        () => { throw new Error('not refused'); },
        (e: unknown) => e as PluginForbiddenError,
      );
    // the Plugin Manager's own: no body
    expect((await check()).why).toBe('permission');
    // the security token, refused also after a fresh one
    answer = () => new Response('', { status: 403, headers: { 'X-CSRF-REJECTED': 'true' } });
    expect((await check()).why).toBe('token');
    // a check before the Plugin Manager that says why
    answer = () => new Response(JSON.stringify({ code: 'permission-required', message: "This can't be checked now" }), { status: 403, headers: { 'Content-Type': 'application/json' } });
    const server = await check();
    expect(server.why).toBe('server');
    expect(server.serverMessage).toBe("This can't be checked now");
    expect(server).toBeInstanceOf(ApiError);
    expect(server.status).toBe(403);
  });

  it('says which changes the last start could not apply, until dismissed (CWBA-839)', async () => {
    const failedChanges = [
      { id: 'lanea-two', version: '1.0.0', action: 'install', message: 'step 1 (move) failed: lanea-two is in the way', at: '2026-12-23T21:00:00Z', part: 'server' },
      { id: 'studio-reporting', version: '0.3.0', action: 'upgrade', message: null, at: '2026-12-23T20:00:00Z', part: 'server' },
    ];
    const admin = createFixtureAdminSource({ plugins: { ...structuredClone(SAMPLE_INSTALLED_PLUGINS), failedChanges } });
    const user = await openPluginsTab(admin);
    const banner = await screen.findByRole('alert', { name: "Some changes couldn't be applied at the last start" });
    expect(banner).toHaveTextContent('Install lanea-two 1.0.0');
    expect(banner).toHaveTextContent('step 1 (move) failed: lanea-two is in the way');
    // a plugin on the server goes by its name
    expect(banner).toHaveTextContent('Upgrade Studio Reporting to 0.3.0');
    expect(banner).toHaveTextContent('Fix the cause and install the package again.');

    await user.click(within(banner).getByRole('button', { name: 'Dismiss the message about lanea-two' }));
    expect(await screen.findByText('The message about lanea-two is dismissed.')).toBeInTheDocument();
    expect(admin.pluginActions.calls).toEqual(['dismissFailed lanea-two']);
    const after = await screen.findByRole('alert', { name: "Some changes couldn't be applied at the last start" });
    expect(after).not.toHaveTextContent('lanea-two');
  });

  it('lists refused packages with why, until the list is cleared (CWBA-1223)', async () => {
    const refusals = [
      { at: '2026-12-28T10:00:00Z', what: 'check', id: 'connector-duckdb', version: '2.0.0', file: 'connector-duckdb-2.0.0.hpk', user: 'admin', reasons: 'HELIX_VERSION', message: 'needs Helix >=99.0.0' },
      { at: '2026-12-28T09:00:00Z', what: 'install', id: 'odd file.hpk', version: null, file: 'odd file.hpk', user: 'suzy', reasons: 'NOT_A_PACKAGE', message: 'odd file.hpk is not a zip file' },
    ];
    const admin = createFixtureAdminSource({ plugins: { ...structuredClone(SAMPLE_INSTALLED_PLUGINS), refusals } });
    const user = await openPluginsTab(admin);
    const list = await screen.findByRole('region', { name: 'Refused packages' });
    const items = within(list).getAllByRole('listitem');
    expect(items[0]).toHaveTextContent('connector-duckdb 2.0.0');
    expect(items[0]).toHaveTextContent('checked · admin');
    expect(items[0]).toHaveTextContent('needs Helix >=99.0.0');
    expect(items[1]).toHaveTextContent('odd file.hpk');
    expect(items[1]).toHaveTextContent('install · suzy');

    await user.click(within(list).getByRole('button', { name: 'Clear list' }));
    expect(await screen.findByText('The list of refused packages is cleared.')).toBeInTheDocument();
    expect(admin.pluginActions.calls).toEqual(['clearRefusals']);
    expect(screen.queryByRole('region', { name: 'Refused packages' })).not.toBeInTheDocument();
  });

  it('shows no refused packages from an older server', async () => {
    await openPluginsTab(createFixtureAdminSource());
    await screen.findByRole('table', { name: 'Installed plugins' });
    expect(screen.queryByRole('region', { name: 'Refused packages' })).not.toBeInTheDocument();
  });

  it('copies the reason a package was refused (CWBA-1223)', async () => {
    const admin = createFixtureAdminSource();
    vi.spyOn(admin.pluginActions, 'check').mockRejectedValue(
      new PluginRefusedError([{ reason: 'HELIX_VERSION', message: 'needs Helix >=99.0.0' }]),
    );
    const user = await openPluginsTab(admin);
    const writeText = vi.spyOn(navigator.clipboard, 'writeText').mockResolvedValue();
    await user.upload(await screen.findByLabelText('Plugin package (.hpk)'), new File(['x'], 'connector-duckdb-2.0.0.hpk'));
    const dialog = await screen.findByRole('dialog', { name: 'connector-duckdb-2.0.0.hpk can’t be installed' });
    await user.click(within(dialog).getByRole('button', { name: 'Copy' }));
    expect(writeText).toHaveBeenCalledWith(
      'connector-duckdb-2.0.0.hpk can’t be installed\nneeds Helix >=99.0.0\nGet a version of the plugin for this Helix version.',
    );
    expect(await screen.findByText('The reason is copied.')).toBeInTheDocument();
    // copying leaves the reason on screen
    expect(screen.getByRole('dialog', { name: 'connector-duckdb-2.0.0.hpk can’t be installed' })).toBeInTheDocument();
  });

  it('shows no failed-changes banner when nothing failed, also from an older server', async () => {
    await openPluginsTab(createFixtureAdminSource({ plugins: { ...structuredClone(SAMPLE_INSTALLED_PLUGINS), failedChanges: [] } }));
    await screen.findByRole('table', { name: 'Installed plugins' });
    expect(screen.queryByRole('alert', { name: /couldn't be applied/ })).toBeNull();
  });

  it('cancels a waiting change from the banner', async () => {
    const admin = createFixtureAdminSource();
    const user = await openPluginsTab(admin);
    await user.click(await screen.findByRole('button', { name: 'Cancel the change to Studio Pipelines' }));
    expect(await screen.findByText('The change to Studio Pipelines is cancelled.')).toBeInTheDocument();
    expect(admin.pluginActions.calls).toEqual(['cancel studio-pipelines']);
    expect(await screen.findByRole('table', { name: 'Installed plugins' })).not.toHaveTextContent('Studio Pipelines');
  });

  it('removes keeping the data, and removes the data only after the id is typed', async () => {
    const admin = createFixtureAdminSource();
    const user = await openPluginsTab(admin);
    await choose(user, 'Studio Reporting', 'Remove');
    let dialog = await screen.findByRole('dialog', { name: 'Remove Studio Reporting?' });
    const folders = within(dialog).getByRole('list', { name: 'Data folders' });
    expect(within(folders).getAllByRole('listitem').map((li) => li.textContent)).toEqual(['solution:public/studio-reporting', 'system:studio-reporting/settings']);
    await user.click(within(dialog).getByRole('checkbox', { name: /Also remove its data/ }));
    const go = within(dialog).getByRole('button', { name: 'Remove with its data' });
    expect(go).toHaveAttribute('aria-disabled', 'true');
    await user.click(go);
    expect(admin.pluginActions.calls).toEqual([]);
    await user.type(within(dialog).getByLabelText('Type studio-reporting to remove the data too'), 'studio-reporting');
    expect(go).toHaveAttribute('aria-disabled', 'false');
    await user.click(go);
    expect(await screen.findByText('Studio Reporting and its data are removed at the next start.')).toBeInTheDocument();
    expect(admin.pluginActions.calls).toEqual(['remove studio-reporting with data']);

    await user.click(await screen.findByRole('button', { name: 'Cancel the change to Studio Reporting' }));
    await choose(user, 'Studio Reporting', 'Remove');
    dialog = await screen.findByRole('dialog', { name: 'Remove Studio Reporting?' });
    await user.click(within(dialog).getByRole('button', { name: 'Remove at the next start' }));
    expect(await screen.findByText('Studio Reporting is removed at the next start. Its data is kept.')).toBeInTheDocument();
    expect(admin.pluginActions.calls.at(-1)).toBe('remove studio-reporting');
  });

  it('turns the SSO plugin off only after a local administrator sign-in is shown to work', async () => {
    const admin = createFixtureAdminSource();
    const user = await openPluginsTab(admin);
    await choose(user, 'Helix SSO', 'Turn off');
    const dialog = await screen.findByRole('dialog', { name: 'Check a local administrator sign-in' });
    await user.type(within(dialog).getByLabelText('Local administrator'), 'admin');
    await user.type(within(dialog).getByLabelText('Password'), 'wrong');
    await user.click(within(dialog).getByRole('button', { name: 'Check and continue' }));
    expect(await within(dialog).findByRole('alert')).toHaveTextContent('admin could not sign in without SSO as an administrator');
    expect(within(dialog).getByLabelText('Password')).toHaveValue('');
    await user.type(within(dialog).getByLabelText('Password'), 'password');
    await user.click(within(dialog).getByRole('button', { name: 'Check and continue' }));
    expect(await screen.findByText('Helix SSO is turned off from the next start.')).toBeInTheDocument();
    expect(admin.pluginActions.calls).toEqual(['disable helix-sso', 'sign-in-check admin', 'sign-in-check admin', 'disable helix-sso']);
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument();
  });

  it('asks before rolling back, naming both versions (CWBA-841)', async () => {
    const admin = createFixtureAdminSource();
    const user = await openPluginsTab(admin);
    await choose(user, 'Studio Reporting', 'Roll back');
    const dialog = await screen.findByRole('dialog', { name: 'Roll back Studio Reporting?' });
    expect(dialog).toHaveTextContent('Studio Reporting goes from 0.2.0 back to 0.1.0 at the next start of the server.');
    expect(dialog).toHaveTextContent('Until the next start you can cancel it.');
    expect(within(dialog).queryByRole('alert')).toBeNull();
    expect(admin.pluginActions.calls).toEqual([]);
    await user.click(within(dialog).getByRole('button', { name: 'Roll back at the next start' }));
    expect(await screen.findByText('Studio Reporting goes back to 0.1.0 at the next start.')).toBeInTheDocument();
    expect(admin.pluginActions.calls).toEqual(['rollback studio-reporting']);
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument();
  });

  it('stages nothing when the roll back question is cancelled', async () => {
    const admin = createFixtureAdminSource();
    const user = await openPluginsTab(admin);
    await choose(user, 'Studio Reporting', 'Roll back');
    const dialog = await screen.findByRole('dialog', { name: 'Roll back Studio Reporting?' });
    await user.click(within(dialog).getByRole('button', { name: 'Cancel' }));
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument();
    expect(admin.pluginActions.calls).toEqual([]);
  });

  it('warns when the kept version failed to load before (CWBA-841)', async () => {
    const plugins = structuredClone(SAMPLE_INSTALLED_PLUGINS);
    const reporting = plugins.plugins.find((p) => p.id === 'studio-reporting')!;
    Object.assign(reporting, { previousVersion: '0.3.0', previousFailed: true });
    const user = await openPluginsTab(createFixtureAdminSource({ plugins }));
    await choose(user, 'Studio Reporting', 'Roll back');
    const dialog = await screen.findByRole('dialog', { name: 'Roll back Studio Reporting?' });
    expect(within(dialog).getByRole('alert')).toHaveTextContent("0.3.0 didn't load the last time it was used on this server.");
  });

  it('asks without versions when an older server names none', async () => {
    const user = await openPluginsTab();
    await choose(user, 'Helix SSO', 'Roll back');
    const dialog = await screen.findByRole('dialog', { name: 'Roll back Helix SSO?' });
    expect(dialog).toHaveTextContent('Helix SSO goes back to its kept previous version at the next start of the server.');
  });

  it('shows connectors waiting for a driver the customer supplies (CWBA-623)', async () => {
    const admin = createFixtureAdminSource();
    admin.connectorDrivers = {
      list: async () => [
        { id: 'vendor', name: 'Vendor DB', status: 'waiting', files: ['vendordb-*.jar'], found: [], missing: ['vendordb-*.jar'], restartToLoad: false },
      ],
      upload: async () => ({ accepted: true }),
      remove: async () => undefined,
      replace: async () => ({ accepted: true }),
      rollback: async () => undefined,
    };
    // CWBA-786: its own page under Data & pipelines, there only when the server has the driver store
    await openPluginsTab(admin, 'Connector drivers');
    const section = await screen.findByRole('region', { name: 'Connector drivers' });
    expect(await within(section).findByRole('group', { name: 'Vendor DB' })).toHaveTextContent('Driver needed');
  });

  it('tells a user who may not see plugins so', async () => {
    const admin = createFixtureAdminSource();
    admin.getInstalledPlugins = async () => {
      throw new ApiError(403, '/pentaho/api/plugin-manager/v1/installed', '403 Forbidden');
    };
    await openPluginsTab(admin);
    expect(await screen.findByRole('alert')).toHaveTextContent('You need the Manage Plugins permission to see and change plugins.');
  });

  it('is in German too', async () => {
    await applyLanguage('de_DE');
    await openPluginsTab(createFixtureAdminSource(), 'Installierte Plugins', 'Verwaltungsseiten');
    const table = await screen.findByRole('table', { name: 'Installierte Plugins' });
    expect(within(rowOf(table, 'Report prompt libraries')).getByText('Läuft')).toBeInTheDocument();
    expect(rowOf(table, 'Report prompt libraries')).toHaveTextContent('Gehört zu Helix');
    expect(within(rowOf(table, 'Studio Pipelines')).getByText('Neustart nötig')).toBeInTheDocument();
  });

  it('has every text in both languages', () => {
    expect(Object.keys(de.plugins).sort()).toEqual(Object.keys(en.plugins).sort());
    for (const k of ['status', 'change', 'preview', 'removeDialog', 'rollBackDialog', 'signIn', 'columns'] as const) {
      expect(Object.keys(de.plugins[k]).sort()).toEqual(Object.keys(en.plugins[k]).sort());
    }
  });

  it('reads the Plugin Manager API v1', async () => {
    const fetch = vi.spyOn(globalThis, 'fetch').mockResolvedValue(
      new Response(JSON.stringify(SAMPLE_INSTALLED_PLUGINS), { status: 200, headers: { 'Content-Type': 'application/json' } }),
    );
    const got = await httpAdminSource.getInstalledPlugins();
    expect(String(fetch.mock.calls[0]![0])).toMatch(/\/api\/plugin-manager\/v1\/installed$/);
    expect(got.plugins.map((p) => p.id)).toEqual(SAMPLE_INSTALLED_PLUGINS.plugins.map((p) => p.id));
  });

  it('sends the changes to the Plugin Manager API v1 with the ticket, and reads refusals', async () => {
    const fetch = vi.spyOn(globalThis, 'fetch').mockImplementation(async (input) => {
      const url = String(input);
      if (url.includes('/csrf/token')) return new Response(null, { status: 204, headers: { 'X-CSRF-HEADER': 'X-CSRF-TOKEN', 'X-CSRF-TOKEN': 'tok' } });
      if (url.endsWith('/rollback')) {
        return new Response(JSON.stringify({ refusals: [{ reason: 'SIGN_IN_SAFETY', message: 'check first' }] }), { status: 422, headers: { 'Content-Type': 'application/json' } });
      }
      return new Response('{}', { status: 200, headers: { 'Content-Type': 'application/json' } });
    });
    await httpAdminSource.pluginActions.remove('studio-reporting', true, 'ticket-1');
    const call = fetch.mock.calls.find((c) => String(c[0]).endsWith('/plugin-manager/v1/plugins/studio-reporting/remove'))!;
    expect(call[1]!.method).toBe('POST');
    expect(JSON.parse(String(call[1]!.body))).toEqual({ removeData: true, confirm: 'studio-reporting' });
    expect((call[1]!.headers as Record<string, string>)['X-Helix-Sign-In-Check']).toBe('ticket-1');
    const refused = await httpAdminSource.pluginActions.rollback('helix-sso').catch((e: unknown) => e);
    expect(refused).toBeInstanceOf(PluginRefusedError);
    expect((refused as PluginRefusedError).needsSignInCheck).toBe(true);
  });

  it('reads an in-use refusal (409) and keeps other conflicts as errors (CWBA-632)', async () => {
    vi.spyOn(globalThis, 'fetch').mockImplementation(async (input) => {
      const url = String(input);
      if (url.includes('/csrf/token')) return new Response(null, { status: 204, headers: { 'X-CSRF-HEADER': 'X-CSRF-TOKEN', 'X-CSRF-TOKEN': 'tok' } });
      if (url.endsWith('/connector-acme/remove')) {
        return new Response(JSON.stringify({ refusals: [{ reason: 'IN_USE', message: 'used by 1 connection: Sales' }], connections: ['Sales'] }), { status: 409, headers: { 'Content-Type': 'application/json' } });
      }
      return new Response('busy', { status: 409 });
    });
    const inUse = await httpAdminSource.pluginActions.remove('connector-acme', false).catch((e: unknown) => e);
    expect(inUse).toBeInstanceOf(PluginRefusedError);
    expect((inUse as PluginRefusedError).message).toBe('used by 1 connection: Sales');
    const other = await httpAdminSource.pluginActions.remove('sales', false).catch((e: unknown) => e);
    expect(other).not.toBeInstanceOf(PluginRefusedError);
    expect(other).toBeInstanceOf(Error);
  });
});
