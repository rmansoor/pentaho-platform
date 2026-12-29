/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { describe, expect, it, vi } from 'vitest';
import { cleanup, screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { renderApp, adminPageLink } from '../../test/render-app';
import { createFixtureRepoSource } from '../../api/mock/repo-fixture';
import { createFixtureSchedulerSource } from '../../api/mock/scheduler-fixture';
import { createFixtureDataSourceSource } from '../../api/mock/datasource-fixture';
import { createFixtureAdminSource } from '../../api/mock/admin-fixture';
import { createFixtureDatasetSource } from '../../api/mock/dataset-fixture';
import type { Permissions } from '../../api/bootstrap';
import { CARD_REQUIRES, PAGE_REQUIRES, missingPermissions } from './admin-permissions';

/** CWBA-1231: Administration's pages and cards that need more than Administer Security. */
function open(permissions: Partial<Permissions>) {
  const admin = createFixtureAdminSource();
  const datasets = createFixtureDatasetSource();
  const installed = vi.spyOn(admin, 'getInstalledPlugins');
  const staging = vi.spyOn(datasets, 'staging');
  const apiConnections = vi.spyOn(datasets, 'apiConnections');
  const render = renderApp(
    '/admin',
    createFixtureRepoSource({ permissions }),
    createFixtureSchedulerSource(),
    createFixtureDataSourceSource(),
    admin,
    datasets,
  );
  return { render, installed, staging, apiConnections };
}

describe('Administration: permissions a page needs (CWBA-1231)', () => {
  it('lists a page the user lacks Manage Plugins for with a lock, says so, and asks nothing', async () => {
    const user = userEvent.setup();
    const { render, installed } = open({ canManagePlugins: false });
    await render;
    const link = await adminPageLink(/^Installed plugins/);
    expect(link).toHaveAccessibleName(/needs a permission you don't have/);
    await user.click(link);
    expect(await screen.findByText(/This page needs the Manage Plugins permission\./)).toBeInTheDocument();
    expect(screen.getByText(/Administration › Permissions/)).toBeInTheDocument();
    expect(installed).not.toHaveBeenCalled();
  });

  it('opens the page as before when Manage Plugins is granted, or the server doesn’t say', async () => {
    for (const permissions of [{ canManagePlugins: true }, {}]) {
      const user = userEvent.setup();
      const { render, installed } = open(permissions);
      await render;
      const link = await adminPageLink(/^Installed plugins/);
      expect(link).not.toHaveAccessibleName(/needs a permission/);
      await user.click(link);
      await vi.waitFor(() => expect(installed).toHaveBeenCalled());
      expect(screen.queryByText(/needs the Manage Plugins permission/)).toBeNull();
      cleanup();
    }
  });

  it('shows the data-access cards locked, naming the permissions missing, without asking for them', async () => {
    const user = userEvent.setup();
    const { render, staging, apiConnections } = open({ hasDataAccess: false, canCreate: false });
    await render;
    await user.click(await adminPageLink(/^Data storage/));
    expect(await screen.findByRole('heading', { level: 2, name: 'Uploaded files' })).toBeInTheDocument();
    expect(await screen.findByText(/This needs the Manage Data Sources and Create Content permissions\./)).toBeInTheDocument();
    await user.click(await adminPageLink(/^Connections/));
    expect(await screen.findByText(/This needs the Manage Data Sources and Create Content permissions\./)).toBeInTheDocument();
    expect(screen.queryByText(/This page needs/)).toBeNull();
    expect(staging).not.toHaveBeenCalled();
    expect(apiConnections).not.toHaveBeenCalled();
  });
});

describe('admin-permissions table', () => {
  it('counts only permissions the server says are missing', () => {
    expect(missingPermissions({ hasDataAccess: false, canCreate: true }, CARD_REQUIRES.staging)).toEqual(['hasDataAccess']);
    expect(missingPermissions({}, PAGE_REQUIRES.plugins)).toEqual([]);
    expect(missingPermissions(undefined, PAGE_REQUIRES.plugins)).toEqual([]);
    expect(missingPermissions({ canManagePlugins: false }, undefined)).toEqual([]);
  });
});
