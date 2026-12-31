/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { expect, test as setup } from '@playwright/test';
import { showPasswordForm } from './support';

/** Signs in once through the server's own login page and keeps the session for the tests. */
setup('sign in once', { tag: ['@LOG-01'] }, async ({ page }) => {
  const user = process.env.HELIX_USER;
  const password = process.env.HELIX_PASSWORD;
  if (!user || !password) throw new Error('Set HELIX_USER and HELIX_PASSWORD.');

  await page.goto('/pentaho/Login');
  await showPasswordForm(page);
  await page.locator('input[name="j_username"]').fill(user);
  await page.locator('input[name="j_password"]').fill(password);
  await page.keyboard.press('Enter');
  // Wait until the server has answered: it leaves the login page, or comes back to it with an error.
  await page.waitForURL((url) => !url.pathname.endsWith('/Login') || url.search.includes('login_error'), { timeout: 30_000 });

  // A refused sign-in comes back to the login page. Stop: retrying could lock the account.
  if (/login_error/.test(page.url()) || page.url().endsWith('/Login')) {
    throw new Error(`Sign-in was refused (${page.url()}). Not retrying.`);
  }
  await expect(page).not.toHaveURL(/Login/);
  await page.context().storageState({ path: 'e2e/.auth/session.json' });
});
