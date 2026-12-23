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
const items = () => within(screen.getByRole('list', { name: 'Data sources' })).getAllByRole('listitem');
const names = () => items().map((li) => li.querySelector('.font-semibold')?.textContent);

describe('Data sources', () => {
  it('lists connections, analysis schemas and metadata models, grouped by type', async () => {
    await open();
    await screen.findByRole('list', { name: 'Data sources' });

    expect(names()).toEqual(['AgileBI', 'SampleData', 'SampleData', 'SteelWheels', 'steel-wheels.xmi']);
    expect(within(items()[1]!).getByText('Database connection · Hypersonic · localhost:9001/SampleData (JNDI)')).toBeInTheDocument();
    expect(within(items()[3]!).getByRole('link', { name: 'Export SteelWheels' })).toHaveAttribute('download');
    // Connections have no export.
    expect(within(items()[0]!).queryByRole('link')).not.toBeInTheDocument();
  });

  it('filters by type with counts, and by search', async () => {
    const user = userEvent.setup();
    await open();
    await screen.findByRole('list', { name: 'Data sources' });

    await user.click(screen.getByRole('button', { name: 'Analysis · 2' }));
    expect(names()).toEqual(['SampleData', 'SteelWheels']);
    await user.click(screen.getByRole('button', { name: 'All' }));
    await user.type(screen.getByRole('searchbox', { name: 'Search data sources' }), 'steel');
    expect(names()).toEqual(['SteelWheels', 'steel-wheels.xmi']);
  });

  it('deletes after a warning about what depends on it', async () => {
    const user = userEvent.setup();
    await open();
    await screen.findByRole('list', { name: 'Data sources' });

    await user.click(screen.getByRole('button', { name: 'Delete AgileBI' }));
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
    await screen.findByRole('list', { name: 'Data sources' });
    expect(await within(items()[2]!).findByRole('link', { name: 'Edit the model SteelWheels' })).toHaveAttribute('href', inConsole(`${D}analysis/SteelWheels`, 'SteelWheels'));
    expect(within(items()[3]!).getByRole('link', { name: 'Edit the model steel-wheels.xmi' })).toHaveAttribute('href', inConsole(`${D}metadata/steel-wheels.xmi`, 'steel-wheels.xmi'));
    // a wizard data source opens its metadata domain
    expect(within(items()[4]!).getByRole('link', { name: 'Edit the model Sample_CSV.xmi' })).toHaveAttribute('href', inConsole(`${D}metadata/Sample_CSV.xmi`, 'Sample_CSV.xmi'));
    // not connections
    expect(editLink(0)).not.toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'New analysis model' })).toHaveAttribute('href', inConsole(D, 'Models'));
  });

  it('opens the model designer in a tab: the rail and Home stay', async () => {
    const user = userEvent.setup();
    await renderApp('/datasources', createFixtureRepoSource(), createFixtureSchedulerSource(), createFixtureDataSourceSource(WITH_WIZARD));
    for (const [link, title, page] of [
      ['New analysis model', 'Models', D],
      ['Edit the model SteelWheels', 'SteelWheels', `${D}analysis/SteelWheels`],
      ['Edit the model steel-wheels.xmi', 'steel-wheels.xmi', `${D}metadata/steel-wheels.xmi`],
    ] as const) {
      await user.click(await screen.findByRole('link', { name: link }));
      expect(await screen.findByRole('tab', { name: title, selected: true })).toBeInTheDocument();
      expect(document.querySelector(`iframe[title="${title}"]`)).toHaveAttribute('src', page);
      await user.click(screen.getByRole('link', { name: 'Data sources' }));
      await screen.findByRole('list', { name: 'Data sources' });
    }
    expect(screen.getByRole('link', { name: 'Home' })).toBeInTheDocument();
  });

  it('asks for the list again on the way back, so a new model is there', async () => {
    const user = userEvent.setup();
    const source = createFixtureDataSourceSource(WITH_WIZARD);
    const list = vi.spyOn(source, 'list');
    await renderApp('/datasources', createFixtureRepoSource(), createFixtureSchedulerSource(), source);
    await user.click(await screen.findByRole('link', { name: 'New analysis model' }));
    const asked = list.mock.calls.length;
    await user.click(screen.getByRole('link', { name: 'Data sources' }));
    await screen.findByRole('list', { name: 'Data sources' });
    expect(list.mock.calls.length).toBeGreaterThan(asked);
  });

  it('offers Edit only on the models this user may change', async () => {
    const mine = { analysis: new Set(['SteelWheels']), metadata: new Set<string>() };
    await renderApp('/datasources', createFixtureRepoSource(), createFixtureSchedulerSource(), createFixtureDataSourceSource(WITH_WIZARD, true, mine));
    await screen.findByRole('list', { name: 'Data sources' });
    await within(items()[2]!).findByRole('link', { name: 'Edit the model SteelWheels' });
    expect(editLink(1)).not.toBeInTheDocument();
    expect(editLink(3)).not.toBeInTheDocument();
    expect(editLink(4)).not.toBeInTheDocument();
    // the other actions are still there
    expect(within(items()[3]!).getByRole('button', { name: 'Delete steel-wheels.xmi' })).toBeInTheDocument();
  });

  it('shows no designer actions when the plugin is missing or the user may not design models', async () => {
    await renderApp('/datasources', createFixtureRepoSource(), createFixtureSchedulerSource(), createFixtureDataSourceSource(undefined, false));
    await screen.findByRole('list', { name: 'Data sources' });
    expect(screen.queryByRole('link', { name: /Edit the model/ })).not.toBeInTheDocument();
    expect(screen.queryByRole('link', { name: 'New analysis model' })).not.toBeInTheDocument();
  });

  it('shows no designer actions when no installed plugin declares a model editor (CWBA-590)', async () => {
    await renderApp('/datasources', createFixtureRepoSource(), createFixtureSchedulerSource(), createFixtureDataSourceSource(), createFixtureAdminSource(),
      createFixtureDatasetSource(), createFixturePluginMenuSource([SSO_EXTENSION_OVERLAY]));
    await screen.findByRole('list', { name: 'Data sources' });
    expect(screen.queryByRole('link', { name: /Edit the model/ })).not.toBeInTheDocument();
    expect(screen.queryByRole('link', { name: 'New analysis model' })).not.toBeInTheDocument();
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
