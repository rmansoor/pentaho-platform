import type { Page } from '@playwright/test';
import { account, fileRow, openAdmin, openFolder, pathId } from '../../e2e/support';
import { ACCOUNTS, expect, test } from '../support/fixtures';
import { CONTENT, FOLDER } from './content';

/*
 * CWBA-1030, start B (engine plugins, rule 11): Helix core with no engine plugin installed. Sign-in, the console, Files,
 * Datasets, Schedules, Users and Roles, and the plugin list work as on any server.
 */

const heading = (page: Page, name: string) => page.getByRole('heading', { level: 1, name });

test.describe('core only', { tag: ['@CWBA-1030', '@core-only'] }, () => {
  test('the server says no engine is installed', async ({ adminApi }) => {
    const bootstrap = await (await adminApi.request.get('/pentaho/api/helix/bootstrap', { headers: { Accept: 'application/json' } })).json();
    expect(bootstrap.engines.map((e: { id: string; runtime: boolean }) => `${e.id}:${e.runtime}`).sort())
      .toEqual(['analysis:false', 'pipelines:false', 'reporting:false']);
  });

  test('each account signs in and gets the console', async ({ adminPage, userPage, noRightsPage }) => {
    for (const [page, { user }] of [[adminPage, ACCOUNTS.admin], [userPage, ACCOUNTS.analyst], [noRightsPage, ACCOUNTS.norights]] as const) {
      await page.goto('/pentaho/console/home');
      await expect(account(page, user)).toBeVisible();
    }
  });

  test('Files lists folders and files, and a plain file can be saved and read back', async ({ userPage, userApi }) => {
    await openFolder(userPage, '/public');
    await expect(fileRow(userPage, 'core-only')).toBeVisible();
    await openFolder(userPage, FOLDER);
    for (const c of CONTENT) await expect(fileRow(userPage, c.title)).toBeVisible();

    const note = `/home/${ACCOUNTS.analyst.user}/core-only-note.txt`;
    const saved = await userApi.write('put', `/pentaho/api/repo/files/${pathId(note)}`, { headers: { 'Content-Type': 'text/plain' }, data: 'core only' });
    expect(saved.status()).toBe(200);
    expect(await (await userApi.request.get(`/pentaho/api/repo/files/${pathId(note)}`)).text()).toBe('core only');
  });

  test('Datasets opens', async ({ adminPage, userPage }) => {
    for (const page of [adminPage, userPage]) {
      await page.goto('/pentaho/console/datasets');
      await expect(heading(page, 'Datasets')).toBeVisible();
    }
  });

  test('Schedules opens and lists the schedules', async ({ adminPage }) => {
    await adminPage.goto('/pentaho/console/schedules');
    await expect(heading(adminPage, 'Schedules')).toBeVisible();
    await expect(adminPage.getByRole('table', { name: 'Schedules' })).toBeVisible();
  });

  test('Users, Roles and Installed plugins open for the administrator', async ({ adminPage }) => {
    await openAdmin(adminPage, 'Users');
    await expect(adminPage.getByText(ACCOUNTS.analyst.user).first()).toBeVisible();
    await openAdmin(adminPage, 'Roles');
    await expect(adminPage.getByText('Power User').first()).toBeVisible();
    await openAdmin(adminPage, 'Installed plugins');
    const plugins = adminPage.getByRole('table', { name: 'Installed plugins' });
    await expect(plugins.getByRole('row').filter({ hasText: 'Running' }).first()).toBeVisible();
    await expect(plugins.getByText('Failed', { exact: true }), 'no plugin failed to load').toHaveCount(0);
  });
});
