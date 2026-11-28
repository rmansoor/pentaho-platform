import { describe, expect, it } from 'vitest';
import { screen, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { renderApp } from '../test/render-app';
import { createFixtureRepoSource } from '../api/mock/repo-fixture';
import { createFixtureSchedulerSource } from '../api/mock/scheduler-fixture';
import { createFixtureDataSourceSource } from '../api/mock/datasource-fixture';
import { createFixtureAdminSource } from '../api/mock/admin-fixture';
import { createFixtureDatasetSource } from '../api/mock/dataset-fixture';
import { createFixturePluginMenuSource, SAMPLE_OVERLAYS } from '../api/mock/plugin-menu-fixture';

const open = (overlays = SAMPLE_OVERLAYS) =>
  renderApp(
    '/home',
    createFixtureRepoSource(),
    createFixtureSchedulerSource(),
    createFixtureDataSourceSource(),
    createFixtureAdminSource(),
    createFixtureDatasetSource(),
    createFixturePluginMenuSource(overlays),
  );

describe('The New menu', () => {
  it('adds what deployed plugins declare after its own entries, and opens them in the content frame', async () => {
    const user = userEvent.setup();
    const { router } = await open();
    await user.click(screen.getByRole('button', { name: 'New' }));
    const menu = await screen.findByRole('menu');
    await within(menu).findByRole('menuitem', { name: 'CDE Dashboard' });
    expect(within(menu).getAllByRole('menuitem').map((i) => i.textContent)).toEqual([
      'New folder',
      'Upload files',
      'Database connection',
      'CDE Dashboard',
      'Studio Analysis',
      'Studio Dashboard',
      'Studio Report',
    ]);
    expect(within(menu).getAllByRole('separator')).toHaveLength(1);

    await user.click(within(menu).getByRole('menuitem', { name: 'Studio Report' }));
    expect(router.state.location.pathname).toMatch(/\/content$/);
    expect(await screen.findByRole('heading', { name: 'Studio Report' })).toBeInTheDocument();
    expect(screen.getByTitle('Studio Report')).toHaveAttribute('src', '/pentaho/api/repos/analytics-studio/studio.new?type=report');
  });

  it('keeps only its own entries when no plugin adds any', async () => {
    const user = userEvent.setup();
    await open([]);
    await user.click(screen.getByRole('button', { name: 'New' }));
    const menu = await screen.findByRole('menu');
    expect(within(menu).getAllByRole('menuitem')).toHaveLength(3);
    expect(within(menu).queryByRole('separator')).not.toBeInTheDocument();
  });
});
