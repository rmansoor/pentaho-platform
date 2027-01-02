/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { describe, expect, it, vi } from 'vitest';
import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { renderApp } from '../../test/render-app';
import { BASEPATH } from '../../app/router';
import { createFixtureRepoSource } from '../../api/mock/repo-fixture';
import { createFixtureSchedulerSource } from '../../api/mock/scheduler-fixture';
import { createFixtureDataSourceSource } from '../../api/mock/datasource-fixture';
import { describeConnection } from '../../api/datasources';
import { extensionsOf, modelPage } from '../../api/plugin-extensions';
import { createFixturePluginMenuSource, MODELS_EXTENSION_OVERLAY, SSO_EXTENSION_OVERLAY } from '../../api/mock/plugin-menu-fixture';
import { createFixtureAdminSource } from '../../api/mock/admin-fixture';
import { createFixtureDatasetSource } from '../../api/mock/dataset-fixture';

const open = () => renderApp('/datasources', createFixtureRepoSource(), createFixtureSchedulerSource(), createFixtureDataSourceSource());
const items = () => within(screen.getByRole('list', { name: 'Databases and models' })).getAllByRole('listitem');
const names = () => items().map((li) => li.querySelector('.font-semibold')?.textContent);

describe('Connections and models: databases and models', () => {
  it('lists connections, analysis schemas and metadata models, grouped by type', async () => {
    await open();
    await screen.findByRole('list', { name: 'Databases and models' });

    // a metadata model is shown without its .xmi (CWBA-785, C1)
    expect(names()).toEqual(['AgileBI', 'SampleData', 'SampleData', 'SteelWheels', 'steel-wheels']);
    expect(within(items()[1]!).getByText('Database connection · Hypersonic · localhost:9001/SampleData (JNDI)')).toBeInTheDocument();
  });

  it('gives each row a labelled Edit and a menu with Export and Delete (CWBA-785, C1)', async () => {
    const user = userEvent.setup();
    await open();
    await screen.findByRole('list', { name: 'Databases and models' });

    // a connection: Edit as text, and only Delete in the menu (connections have no export)
    expect(within(items()[0]!).getByRole('button', { name: 'Edit AgileBI' })).toHaveTextContent('Edit');
    await user.click(within(items()[0]!).getByRole('button', { name: 'More actions for AgileBI' }));
    expect(screen.getAllByRole('menuitem').map((m) => m.textContent)).toEqual(['Delete']);
    await user.keyboard('{Escape}');

    // a model: Export and Delete
    await user.click(within(items()[3]!).getByRole('button', { name: 'More actions for SteelWheels' }));
    expect(screen.getAllByRole('menuitem').map((m) => m.textContent)).toEqual(['Export', 'Delete']);
    const click = vi.spyOn(HTMLAnchorElement.prototype, 'click').mockImplementation(function (this: HTMLAnchorElement) {
      expect(this.getAttribute('href')).toBe('#SteelWheels.mondrian.xml');
      expect(this.hasAttribute('download')).toBe(true);
    });
    await user.click(screen.getByRole('menuitem', { name: 'Export' }));
    expect(click).toHaveBeenCalledTimes(1);
    click.mockRestore();
  });

  it('filters by type with counts, and by search', async () => {
    const user = userEvent.setup();
    await open();
    await screen.findByRole('list', { name: 'Databases and models' });

    await user.click(screen.getByRole('button', { name: 'Analysis · 2' }));
    expect(names()).toEqual(['SampleData', 'SteelWheels']);
    await user.click(screen.getByRole('button', { name: 'All' }));
    await user.type(screen.getByRole('searchbox', { name: 'Search data sources' }), 'steel');
    expect(names()).toEqual(['SteelWheels', 'steel-wheels']);
  });

  it('deletes after a warning about what depends on it', async () => {
    const user = userEvent.setup();
    await open();
    await screen.findByRole('list', { name: 'Databases and models' });

    await user.click(within(items()[0]!).getByRole('button', { name: 'More actions for AgileBI' }));
    await user.click(screen.getByRole('menuitem', { name: 'Delete' }));
    const dialog = screen.getByRole('dialog', { name: 'Delete "AgileBI"?' });
    expect(dialog).toHaveTextContent('will stop working');
    await user.click(within(dialog).getByRole('button', { name: 'Delete' }));

    expect(await screen.findByText('Deleted database connection "AgileBI"')).toBeInTheDocument();
    await waitFor(() => expect(names()).not.toContain('AgileBI'));
  });
});

describe('Model designer (CWBA-314, CWBA-360)', () => {
  const D = '/pentaho/content/studio-models/resources/web/index.html#/';
  const WITH_WIZARD = [
    { kind: 'jdbc' as const, id: 'SampleData', detail: 'Hypersonic' },
    { kind: 'analysis' as const, id: 'SampleData' },
    { kind: 'analysis' as const, id: 'SteelWheels' },
    { kind: 'metadata' as const, id: 'steel-wheels.xmi' },
    { kind: 'dsw' as const, id: 'Sample_CSV.xmi' },
  ];
  /** The console's own address for a plugin page: also what Ctrl/Cmd-click opens (CWBA-387). */
  const inConsole = (url: string, title: string) => `${BASEPATH === '/' ? '' : BASEPATH}/content?url=${encodeURIComponent(url)}&title=${encodeURIComponent(title)}`;
  const editLink = (i: number) => within(items()[i]!).queryByRole('link', { name: /Edit the model/ });

  it('offers Edit on analysis, metadata and wizard data sources, opening each in Studio Models', async () => {
    await renderApp('/datasources', createFixtureRepoSource(), createFixtureSchedulerSource(), createFixtureDataSourceSource(WITH_WIZARD));
    await screen.findByRole('list', { name: 'Databases and models' });
    expect(await within(items()[2]!).findByRole('link', { name: 'Edit the model SteelWheels' })).toHaveAttribute('href', inConsole(`${D}analysis/SteelWheels`, 'SteelWheels'));
    expect(within(items()[3]!).getByRole('link', { name: 'Edit the model steel-wheels' })).toHaveAttribute('href', inConsole(`${D}metadata/steel-wheels.xmi`, 'steel-wheels'));
    // a wizard data source opens its metadata domain
    expect(within(items()[4]!).getByRole('link', { name: 'Edit the model Sample_CSV' })).toHaveAttribute('href', inConsole(`${D}metadata/Sample_CSV.xmi`, 'Sample_CSV'));
    expect(within(items()[4]!).getByText('Wizard model')).toBeInTheDocument();
    // not connections
    expect(editLink(0)).not.toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'New model' })).toHaveAttribute('href', inConsole(D, 'Models'));
  });

  it('opens the model designer in a tab: the rail and Home stay', async () => {
    const user = userEvent.setup();
    await renderApp('/datasources', createFixtureRepoSource(), createFixtureSchedulerSource(), createFixtureDataSourceSource(WITH_WIZARD));
    for (const [link, title, page] of [
      ['New model', 'Models', D],
      ['Edit the model SteelWheels', 'SteelWheels', `${D}analysis/SteelWheels`],
      ['Edit the model steel-wheels', 'steel-wheels', `${D}metadata/steel-wheels.xmi`],
    ] as const) {
      await user.click(await screen.findByRole('link', { name: link }));
      expect(await screen.findByRole('tab', { name: title, selected: true })).toBeInTheDocument();
      // the content page is downloaded when first opened (CWBA-1520)
      await waitFor(() => expect(document.querySelector(`iframe[title="${title}"]`)).toHaveAttribute('src', page));
      await user.click(screen.getByRole('link', { name: 'Connections and models' }));
      await screen.findByRole('list', { name: 'Databases and models' });
    }
    expect(screen.getByRole('link', { name: 'Home' })).toBeInTheDocument();
  });

  it('asks for the list again on the way back, so a new model is there', async () => {
    const user = userEvent.setup();
    const source = createFixtureDataSourceSource(WITH_WIZARD);
    const list = vi.spyOn(source, 'list');
    await renderApp('/datasources', createFixtureRepoSource(), createFixtureSchedulerSource(), source);
    await user.click(await screen.findByRole('link', { name: 'New model' }));
    const asked = list.mock.calls.length;
    await user.click(screen.getByRole('link', { name: 'Connections and models' }));
    await screen.findByRole('list', { name: 'Databases and models' });
    expect(list.mock.calls.length).toBeGreaterThan(asked);
  });

  it('offers Edit only on the models this user may change', async () => {
    const mine = { analysis: new Set(['SteelWheels']), metadata: new Set<string>() };
    await renderApp('/datasources', createFixtureRepoSource(), createFixtureSchedulerSource(), createFixtureDataSourceSource(WITH_WIZARD, true, mine));
    await screen.findByRole('list', { name: 'Databases and models' });
    await within(items()[2]!).findByRole('link', { name: 'Edit the model SteelWheels' });
    expect(editLink(1)).not.toBeInTheDocument();
    expect(editLink(3)).not.toBeInTheDocument();
    expect(editLink(4)).not.toBeInTheDocument();
    // the other actions are still there
    expect(within(items()[3]!).getByRole('button', { name: 'More actions for steel-wheels' })).toBeInTheDocument();
  });

  it('shows no designer actions when the plugin is missing or the user may not design models', async () => {
    await renderApp('/datasources', createFixtureRepoSource(), createFixtureSchedulerSource(), createFixtureDataSourceSource(undefined, false));
    await screen.findByRole('list', { name: 'Databases and models' });
    expect(screen.queryByRole('link', { name: /Edit the model/ })).not.toBeInTheDocument();
    expect(screen.queryByRole('link', { name: 'New model' })).not.toBeInTheDocument();
  });

  it('shows no designer actions when no installed plugin declares a model editor (CWBA-590)', async () => {
    await renderApp('/datasources', createFixtureRepoSource(), createFixtureSchedulerSource(), createFixtureDataSourceSource(), createFixtureAdminSource(),
      createFixtureDatasetSource(), createFixturePluginMenuSource([SSO_EXTENSION_OVERLAY]));
    await screen.findByRole('list', { name: 'Databases and models' });
    expect(screen.queryByRole('link', { name: /Edit the model/ })).not.toBeInTheDocument();
    expect(screen.queryByRole('link', { name: 'New model' })).not.toBeInTheDocument();
  });

  it('names a model with spaces safely in the link', () => {
    const editor = extensionsOf(MODELS_EXTENSION_OVERLAY).modelEditor!;
    expect(modelPage(editor.analysis!, 'Sales 2026/Q1')).toBe(`${D}analysis/Sales%202026%2FQ1`);
    expect(modelPage(editor.metadata!, 'my domain.xmi')).toBe(`${D}metadata/my%20domain.xmi`);
  });
});

describe('describeConnection', () => {
  it('summarises the live connection JSON', () => {
    expect(
      describeConnection({
        name: 'SampleData',
        accessType: 'JNDI',
        hostname: 'localhost',
        databasePort: '9001',
        databaseName: 'SampleData',
        databaseType: { name: 'Hypersonic', shortName: 'HYPERSONIC' },
      }),
    ).toBe('Hypersonic · localhost:9001/SampleData (JNDI)');
    expect(describeConnection({ name: 'x', accessType: 'NATIVE', databaseType: { shortName: 'POSTGRESQL' } })).toBe('POSTGRESQL');
  });
});

describe('Cloud storage and APIs on Connections and models (CWBA-785, C2)', () => {
  const withShared = () => {
    const ds = createFixtureDatasetSource();
    ds.vfs.push({
      id: 'c1', name: 'Sales bucket', type: 's3', settings: { region: 'eu-west-1' }, secrets: { secretKey: true }, container: 'acme-private',
      prefix: 'exports', shares: [{ kind: 'role', name: 'Report Author', access: ['SCHEDULED_OUTPUT'] }], secretValues: { secretKey: 'shh' },
    });
    ds.apiConnectionsSaved.push({ name: 'shop', baseUrl: 'https://shop.internal.example/api', headers: { Authorization: 'Bearer s3cr3t' } });
    return ds;
  };
  const at = (path: string, ds = withShared(), administrator = false) =>
    renderApp(path, createFixtureRepoSource({ user: 'pat', administrator }), createFixtureSchedulerSource(), createFixtureDataSourceSource(), createFixtureAdminSource(), ds);

  it('lists the cloud storage shared with the user and what each allows, with no address or bucket', async () => {
    const user = userEvent.setup();
    const { router } = await at('/connections');
    await user.click(await screen.findByRole('tab', { name: 'Cloud storage' }));
    expect(router.state.location.search).toEqual({ tab: 'cloud' });
    const list = await screen.findByRole('list', { name: 'Cloud storage' });
    expect(within(list).getByText('Sales bucket')).toBeInTheDocument();
    expect(within(list).getByText('S3 · Read (datasets) · Scheduled output')).toBeInTheDocument();
    expect(document.body).not.toHaveTextContent(/acme-private|exports|eu-west-1/);
    // only administrators manage them
    expect(screen.queryByRole('link', { name: 'Manage in Administration' })).not.toBeInTheDocument();
  });

  it('lists the API connections by name only', async () => {
    await at('/connections?tab=apis');
    const list = await screen.findByRole('list', { name: 'APIs' });
    expect(within(list).getByText('shop')).toBeInTheDocument();
    expect(document.body).not.toHaveTextContent(/internal\.example|Bearer/);
  });

  it('says when nothing is shared', async () => {
    await at('/connections?tab=cloud', createFixtureDatasetSource());
    expect(await screen.findByText('No cloud storage is shared with you.')).toBeInTheDocument();
  });

  it('offers administrators the way to manage them, and back', async () => {
    const user = userEvent.setup();
    const { router } = await at('/connections?tab=apis', withShared(), true);
    await user.click(await screen.findByRole('link', { name: 'Manage in Administration' }));
    await waitFor(() => expect(router.state.location.pathname).toMatch(/\/admin$/));
    expect(router.state.location.search).toEqual({ tab: 'connections' });
    await user.click(await screen.findByRole('link', { name: 'See them as users do' }));
    await waitFor(() => expect(router.state.location.pathname).toMatch(/\/connections$/));
    expect(await screen.findByRole('tab', { name: 'Cloud storage', selected: true })).toBeInTheDocument();
  });

  it('keeps the old Data sources address working, tab included', async () => {
    const { router } = await at('/datasources?tab=apis');
    await waitFor(() => expect(router.state.location.pathname).toMatch(/\/connections$/));
    expect(router.state.location.search).toEqual({ tab: 'apis' });
    expect(await screen.findByRole('tab', { name: 'APIs', selected: true })).toBeInTheDocument();
  });
});
