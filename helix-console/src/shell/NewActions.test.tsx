/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { describe, expect, it } from 'vitest';
import { screen, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { renderApp } from '../test/render-app';
import { createFixtureRepoSource } from '../api/mock/repo-fixture';
import { canUploadTo, hasRequired, pluginKind } from './new-actions';
import type { Permissions } from '../api/bootstrap';

const banner = () => screen.getAllByRole('banner')[0]!;
const ALL: Permissions = { canRead: true, canCreate: true, canEdit: true, canPublish: true, canAdminister: false, canSchedule: true, canExecuteSchedules: true, hasDataAccess: true };

async function newMenu(user: ReturnType<typeof userEvent.setup>) {
  await user.click(within(banner()).getByRole('button', { name: /^New/ }));
  return screen.getAllByRole('menuitem').map((m) => m.textContent);
}

describe('New menu and Create cards offer only what the user may do (CWBA-412)', () => {
  it('a user without Publish can upload into their home folder, not into a shared one', async () => {
    const user = userEvent.setup();
    const repo = createFixtureRepoSource({ user: 'pat', administrator: false, permissions: { canPublish: false } });
    await renderApp('/home', repo);
    await within(banner()).findByRole('button', { name: /^New/ });
    const create = await screen.findByRole('region', { name: 'Create' });
    expect(within(create).getByRole('button', { name: 'Upload files' })).toBeInTheDocument();
    expect(await newMenu(user)).toContain('Upload files');
  });

  it('… and not when browsing a shared folder', async () => {
    const user = userEvent.setup();
    await renderApp('/files?path=/public/Steel Wheels/Reports', createFixtureRepoSource({ user: 'pat', administrator: false, permissions: { canPublish: false } }));
    await screen.findByRole('grid', { name: 'Files in Reports' });
    expect(await newMenu(user)).not.toContain('Upload files');
  });

  it('hides Database connection from a user without data access, in both places', async () => {
    const user = userEvent.setup();
    await renderApp('/home', createFixtureRepoSource({ user: 'pat', administrator: false, permissions: { hasDataAccess: false } }));
    const create = await screen.findByRole('region', { name: 'Create' });
    expect(within(create).queryByRole('button', { name: 'Database connection' })).not.toBeInTheDocument();
    expect(await newMenu(user)).not.toContain('Database connection');
  });

  it('needs Create Content as well as data-source access for Database connection', async () => {
    await renderApp('/files?path=/home/pat', createFixtureRepoSource({ user: 'pat', administrator: false, permissions: { canCreate: false, canPublish: false } }));
    // The session is there (the list is empty before it loads, which would pass on its own).
    await within(screen.getAllByRole('navigation', { name: 'Areas' })[0]!).findByRole('button', { name: 'Account: pat' });
    // Nothing the user may create, and no plugin items in this fixture: no New button at all.
    expect(within(banner()).queryByRole('button', { name: /^New/ })).not.toBeInTheDocument();
  });

  it('groups the Create cards: make something, prepare data, files, with Dataset among them (CWBA-785, H2)', async () => {
    const user = userEvent.setup();
    const { router } = await renderApp('/home', createFixtureRepoSource({ user: 'pat', administrator: false }));
    const create = await screen.findByRole('region', { name: 'Create' });
    const groups = within(create).getAllByRole('group');
    expect(groups.map((g) => within(g).getByRole('heading').textContent)).toEqual(['Prepare data', 'Files']);
    expect(within(groups[0]!).getAllByRole('button').map((b) => b.textContent)).toEqual(['Dataset', 'Database connection']);
    expect(within(groups[1]!).getAllByRole('button').map((b) => b.textContent)).toEqual(['New folder', 'Upload files']);
    await user.click(within(groups[0]!).getByRole('button', { name: 'Dataset' }));
    expect(router.state.location.pathname).toMatch(/\/datasets\/new$/);
  });

  it('knows what each Studio tool makes from its address', () => {
    expect(pluginKind('/pentaho/api/repos/studio-reporting/reporting.new?type=report')).toMatchObject({ group: 'present', rank: 0 });
    expect(pluginKind('/pentaho/api/repos/analytics-studio/studio.new?type=analysis')).toMatchObject({ group: 'present', rank: 1 });
    expect(pluginKind('/pentaho/api/repos/studio-dashboards/dashboards.new?type=dashboard')).toMatchObject({ group: 'present', rank: 2 });
    expect(pluginKind('/pentaho/api/repos/studio-models/models.edit')).toMatchObject({ group: 'data', rank: 2 });
    expect(pluginKind('/pentaho/api/repos/studio-pipelines/pipelines.edit')).toMatchObject({ group: 'data', rank: 3 });
    expect(pluginKind('/pentaho/plugin/something/else')).toMatchObject({ group: 'present', rank: 3 });
  });

  it('shows no Create section to a user who can’t create anything', async () => {
    await renderApp('/home', createFixtureRepoSource({ user: 'viewer', administrator: false, permissions: { canCreate: false, canPublish: false, hasDataAccess: false } }));
    await within(screen.getAllByRole('navigation', { name: 'Areas' })[0]!).findByRole('button', { name: 'Account: viewer' });
    expect(screen.queryByRole('region', { name: 'Create' })).not.toBeInTheDocument();
  });

  it('follows the server’s upload rule', () => {
    expect(canUploadTo(ALL, 'pat', '/public/Reports')).toBe(true);
    const noPublish = { ...ALL, canPublish: false };
    expect(canUploadTo(noPublish, 'pat', '/public/Reports')).toBe(false);
    expect(canUploadTo(noPublish, 'pat', '/home/pat')).toBe(true);
    expect(canUploadTo(noPublish, 'pat', '/home/pat/Drafts')).toBe(true);
    expect(canUploadTo(noPublish, 'pat', '/home/patrick')).toBe(false);
    expect(canUploadTo({ ...noPublish, canAdminister: true }, 'pat', '/public')).toBe(true);
    expect(canUploadTo({ ...ALL, canCreate: false }, 'pat', '/home/pat')).toBe(false);
  });

  it('offers a plugin item only with the permissions it says it needs (CWBA-777)', () => {
    const noPublish = { ...ALL, canPublish: false };
    expect(hasRequired(ALL, ['canPublish'])).toBe(true);
    expect(hasRequired(noPublish, ['canPublish'])).toBe(false);
    expect(hasRequired(noPublish, ['canCreate', 'canPublish'])).toBe(false);
    expect(hasRequired(noPublish, undefined)).toBe(true);
    // a name this console doesn't know isn't held against the user; the plugin still checks
    expect(hasRequired(noPublish, ['canFly'])).toBe(true);
  });
});
