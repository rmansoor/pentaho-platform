/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { account, fileRow, openFolder, REPORT } from '../../e2e/support';
import { ACCOUNTS, expect, test } from '../support/fixtures';
import { SEED_FOLDER } from '../support/accounts';

/*
 * CWBA-973: the harness itself works, so that a red story test means the story and not the setup: every account is
 * signed in as itself with the rights it should have, and the seeded data is there.
 */

const rail = (page: import('@playwright/test').Page) => page.getByRole('navigation', { name: 'Areas' }).first();

test.describe('harness', { tag: ['@CWBA-973', '@smoke'] }, () => {
  test('each account is signed in as itself', async ({ adminPage, userPage, noRightsPage }) => {
    for (const [page, { user }] of [[adminPage, ACCOUNTS.admin], [userPage, ACCOUNTS.analyst], [noRightsPage, ACCOUNTS.norights]] as const) {
      await page.goto('/pentaho/console/home');
      await expect(account(page, user)).toBeVisible();
    }
  });

  test('only the administrator has Administration', async ({ adminPage, userPage, noRightsPage }) => {
    await adminPage.goto('/pentaho/console/home');
    await expect(rail(adminPage).getByRole('link', { name: 'Administration' })).toBeVisible();
    for (const page of [userPage, noRightsPage]) {
      await page.goto('/pentaho/console/home');
      await expect(rail(page).getByRole('link', { name: 'Home' })).toBeVisible();
      await expect(rail(page).getByRole('link', { name: 'Administration' })).toHaveCount(0);
    }
  });

  test('the server knows who is an administrator', async ({ adminApi, userApi, noRightsApi }) => {
    // an administrator-only read (the role map) and the console's own question
    const roleMap = '/pentaho/api/userroledao/logicalRoleMap';
    const json = { headers: { Accept: 'application/json' } };
    expect((await adminApi.request.get(roleMap, json)).status()).toBe(200);
    expect(await (await adminApi.request.get('/pentaho/api/mantle/isAdministrator')).text()).toBe('true');
    for (const api of [userApi, noRightsApi]) {
      expect((await api.request.get(roleMap, json)).status()).toBe(403);
      expect(await (await api.request.get('/pentaho/api/mantle/isAdministrator')).text()).toBe('false');
    }
  });

  test('the seeded folder holds the sample report', async ({ admin, userPage }) => {
    expect(await admin.server.list(SEED_FOLDER)).toContain(REPORT.file);
    await openFolder(userPage, SEED_FOLDER);
    await expect(fileRow(userPage, REPORT.title)).toBeVisible();
  });
});
