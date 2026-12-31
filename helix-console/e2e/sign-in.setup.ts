/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { expect, test as setup } from '@playwright/test';

/** Signs in once through the server's own login page and keeps the session for the tests. */
setup('sign in once', { tag: ['@LOG-01'] }, async ({ page }) => {
  const user = process.env.HELIX_USER;
  const password = process.env.HELIX_PASSWORD;
  if (!user || !password) throw new Error('Set HELIX_USER and HELIX_PASSWORD.');

  // ?local=1: the password form also on a server with single sign-on on (the break-glass page), such as :8090
  await page.goto('/pentaho/Login?local=1');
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

/**
 * A user without administrator rights, for the tests of what such a user may and may not do (HELIX_PLAIN_USER and
 * HELIX_PLAIN_PASSWORD, for example suzy on :8090). Without them those tests skip. Signs in once, never retried.
 */
setup('sign in once as a user without administrator rights', { tag: ['@LOG-01'] }, async ({ browser }) => {
  const user = process.env.HELIX_PLAIN_USER;
  const password = process.env.HELIX_PLAIN_PASSWORD;
  setup.skip(!user || !password, 'Set HELIX_PLAIN_USER and HELIX_PLAIN_PASSWORD.');
  const context = await browser.newContext({ storageState: { cookies: [], origins: [] } });
  const page = await context.newPage();
  await page.goto('/pentaho/Login?local=1');
  await page.locator('input[name="j_username"]').fill(user!);
  await page.locator('input[name="j_password"]').fill(password!);
  await page.keyboard.press('Enter');
  await page.waitForURL((url) => !url.pathname.endsWith('/Login') || url.search.includes('login_error'), { timeout: 30_000 });
  if (/login_error/.test(page.url()) || page.url().endsWith('/Login')) throw new Error(`Sign-in of ${user} was refused. Not retrying.`);
  await context.storageState({ path: 'e2e/.auth/plain-user.json' });
  await context.close();
});
