/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { expect, test as setup } from '@playwright/test';
import { account } from '../e2e/support';
import { ACCOUNTS, password } from './support/accounts';

/*
 * Signs each account in once, through the server's own login page, and keeps the session for the tests (CWBA-973).
 * Never retried: repeated refused sign-ins lock the account.
 */
for (const { role, user, storageState } of Object.values(ACCOUNTS)) {
  setup(`sign in as ${role}`, { tag: ['@CWBA-973', '@smoke'] }, async ({ page }) => {
    // ?local=1: the password form also on a server with single sign-on on (the break-glass page)
    await page.goto('/pentaho/Login?local=1');
    await page.locator('input[name="j_username"]').fill(user);
    await page.locator('input[name="j_password"]').fill(password(role));
    await page.keyboard.press('Enter');
    await page.waitForURL((url) => !url.pathname.endsWith('/Login') || url.search.includes('login_error'), { timeout: 30_000 });
    if (/login_error/.test(page.url()) || page.url().endsWith('/Login')) {
      throw new Error(`The sign-in of ${role} was refused (${page.url()}). Not retrying.`);
    }
    await page.goto('/pentaho/console/home');
    await expect(account(page, user)).toBeVisible();
    await page.context().storageState({ path: storageState });
  });
}
