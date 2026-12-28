/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { randomBytes } from 'node:crypto';
import type { Browser, BrowserContext, Page, PlaywrightWorkerArgs } from '@playwright/test';
import { account, sendLogin } from '../../e2e/support';
import { expect, test } from '../support/fixtures';

/*
 * CWBA-974: what happens to a signed-in person when their session ends (the server's session timeout), without
 * waiting the 30 minutes: the session is ended on the server while the browser keeps its cookie, which is what a time-out
 * looks like to the console. The single sign-on half (Keycloak, role map, allowed domains, access tokens, bearer
 * tokens) is in e2e-sso, run by the sso job of helix-e2e.yml. Local sign-in, wrong password, bookmarks and sign-out
 * are in the console e2e (LOG-02, LOG-03, ACC-05) and are not repeated here.
 *
 * Every refused password counts towards the server's lock-out (10 per address): this file refuses one.
 */

const sessionDialog = (page: Page) => page.getByRole('dialog', { name: 'Your session has ended' });

/** A user of this test only, signed in on a browser of their own. */
async function signedInUser(browser: Browser, admin: import('../support/admin-api').AdminApi, name: string) {
  const user = `e2e-${name}`;
  const pw = `E2e-${randomBytes(12).toString('base64url')}-1`;
  await admin.makeUser(user, pw, ['Power User']);
  const context = await browser.newContext({ storageState: { cookies: [], origins: [] } });
  const page = await context.newPage();
  await page.goto('/pentaho/Login?local=1'); // the password form, also with single sign-on on
  await sendLogin(page, user, pw);
  await page.goto('/pentaho/console/home');
  await expect(account(page, user)).toBeVisible();
  return { user, pw, context, page };
}

/** Ends the browser's session on the server and leaves its cookie in place, as a time-out does. */
async function endSessionOnServer(context: BrowserContext, playwright: PlaywrightWorkerArgs['playwright'], baseURL: string) {
  const elsewhere = await playwright.request.newContext({ baseURL, storageState: { cookies: await context.cookies(), origins: [] } });
  await elsewhere.get('/pentaho/Logout', { maxRedirects: 0 });
  await elsewhere.dispose();
  // the old cookie no longer opens anything
  const check = await playwright.request.newContext({ baseURL, storageState: { cookies: await context.cookies(), origins: [] } });
  const answer = await check.get('/pentaho/api/session/userName', { maxRedirects: 0 });
  expect(answer.status(), 'the ended session still answers as signed in').not.toBe(200);
  await check.dispose();
}

test.describe('session end', { tag: ['@CWBA-974'] }, () => {
  test('when the session ends, the console asks to sign in again and carries on where the person was', async ({ browser, admin, playwright, baseURL }) => {
    const { user, pw, context, page } = await signedInUser(browser, admin, 's974-timeout');
    try {
      await page.goto(`/pentaho/console/files?path=${encodeURIComponent('/public')}`);
      await expect(page.getByRole('heading', { level: 1, name: 'public' })).toBeVisible();
      await endSessionOnServer(context, playwright, baseURL!);

      // the next call to the server finds the session gone (Refresh asks the server again; pages already loaded
      // would come from the console's cache)
      await page.getByRole('button', { name: 'Refresh' }).click();
      const dialog = sessionDialog(page);
      await expect(dialog).toBeVisible();
      await expect(dialog.getByLabel('User name')).toHaveValue(user);
      await dialog.getByLabel('Password').fill(pw);
      await dialog.getByRole('button', { name: 'Sign in', exact: true }).click();
      await expect(dialog).toBeHidden();
      // the same person, still in the console, on the page they were on
      await expect(page).toHaveURL(/\/pentaho\/console\/files/);
      await expect(page.getByRole('grid', { name: 'Files in public' })).toBeVisible();
      await expect(account(page, user)).toBeVisible();
      expect(await (await page.request.get('/pentaho/api/session/userName')).text()).toBe(user);
    } finally {
      await context.close();
      await admin.server.deleteUser(user);
    }
  });

  test('a wrong password in the session dialog is refused with a message and keeps the dialog open', async ({ browser, admin, playwright, baseURL }) => {
    const { user, context, page } = await signedInUser(browser, admin, 's974-wrong');
    try {
      await page.goto(`/pentaho/console/files?path=${encodeURIComponent('/public')}`);
      await expect(page.getByRole('heading', { level: 1, name: 'public' })).toBeVisible();
      await endSessionOnServer(context, playwright, baseURL!);
      await page.getByRole('button', { name: 'Refresh' }).click();
      const dialog = sessionDialog(page);
      await expect(dialog).toBeVisible();
      await dialog.getByLabel('Password').fill('not-the-password');
      await dialog.getByRole('button', { name: 'Sign in', exact: true }).click();
      await expect(dialog.getByRole('alert')).toHaveText("That user name and password didn't work. Try again.");
      await expect(dialog).toBeVisible();
      // "Not now" leaves the console signed out, and the page says so instead of showing stale content
      await dialog.getByRole('button', { name: 'Not now' }).click();
      await expect(dialog).toBeHidden();
      expect((await page.request.get('/pentaho/api/session/userName', { maxRedirects: 0 })).status()).not.toBe(200);
    } finally {
      await context.close();
      await admin.server.deleteUser(user);
    }
  });
});
