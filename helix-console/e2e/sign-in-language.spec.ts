/* SPDX-FileCopyrightText: 2027 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { expect, test, type Browser } from '@playwright/test';
import { LANGUAGES, languageOf } from '../src/i18n/languages';

/*
 * CWBA-1457: the sign-in page speaks the browser's language when Helix has it, else English, and has a language
 * switch that this browser keeps. Signed out (no session), so nothing is saved on the server.
 */

/** A signed-out browser whose requests ask for `acceptLanguage` (Chrome would send its own locale's otherwise). */
async function browserAsking(browser: Browser, acceptLanguage: string) {
  const context = await browser.newContext({ storageState: { cookies: [], origins: [] } });
  await context.route('**/pentaho/**', (route) => route.continue({ headers: { ...route.request().headers(), 'accept-language': acceptLanguage } }));
  return context;
}

async function signInPage(browser: Browser, acceptLanguage: string) {
  const context = await browserAsking(browser, acceptLanguage);
  const page = await context.newPage();
  // ?local=1: the password form, also on a server with single sign-on
  await page.goto('/pentaho/Login?local=1');
  return { context, page };
}

test.describe('sign-in page language (CWBA-1457)', { tag: ['@LOG-01'] }, () => {
  test('a browser set to French gets the sign-in page in French', async ({ browser }) => {
    const { context, page } = await signInPage(browser, 'fr-FR,fr;q=0.9,en;q=0.5');
    await expect(page.locator('html')).toHaveAttribute('lang', 'fr');
    await expect(page.locator('#lang')).toHaveValue('fr');
    await expect(page.locator('label[for="j_username"]')).toHaveText("Nom d’utilisateur");
    await context.close();
  });

  test('a browser set to Japanese gets Japanese once it is listed, English until then', async ({ browser }) => {
    const { context, page } = await signInPage(browser, 'ja-JP,ja;q=0.9');
    const expected = languageOf('ja') ?? 'en';
    await expect(page.locator('html')).toHaveAttribute('lang', expected);
    await expect(page.locator('#lang')).toHaveValue(expected);
    if (expected === 'en') await expect(page.locator('label[for="j_username"]')).toHaveText('User name');
    else await expect(page.locator('label[for="j_username"]')).not.toHaveText('User name');
    await context.close();
  });

  test('an unlisted first language falls to the next one the browser asks for', async ({ browser }) => {
    const { context, page } = await signInPage(browser, 'sv-SE,sv;q=0.9,fr;q=0.8,en;q=0.5');
    await expect(page.locator('html')).toHaveAttribute('lang', 'fr');
    await context.close();
  });

  test('the switch changes the language and this browser keeps it', async ({ browser }) => {
    const { context, page } = await signInPage(browser, 'fr-FR,fr;q=0.9');
    await page.locator('#lang').selectOption('de');
    await expect(page.locator('html')).toHaveAttribute('lang', 'de');
    await expect(page).toHaveURL(/local=1/);
    await expect(page.locator('label[for="j_username"]')).toHaveText('Benutzername');
    // the same browser later: German, though it asks for French
    await page.goto('/pentaho/Login');
    await expect(page.locator('html')).toHaveAttribute('lang', 'de');
    await expect(page.locator('#lang')).toHaveValue('de');
    const cookie = (await context.cookies()).find((c) => c.name === 'helix_lang');
    expect(cookie?.value).toBe('de');
    expect(cookie?.httpOnly).toBe(true);
    await context.close();
  });

  test('a language that is not listed is ignored', async ({ browser }) => {
    const context = await browserAsking(browser, 'fr');
    const page = await context.newPage();
    await page.goto('/pentaho/Login?lang=%3Cscript%3E');
    await expect(page.locator('html')).toHaveAttribute('lang', 'fr');
    expect((await context.cookies()).find((c) => c.name === 'helix_lang')).toBeUndefined();
    await context.close();
  });
});

test('the sign-in page names every listed language in the switch @LOG-01', async ({ browser }) => {
  const { context, page } = await signInPage(browser, 'en');
  await expect(page.locator('#lang option')).toHaveCount(LANGUAGES.length);
  await expect(page.locator('label[for="j_username"]')).toHaveText('User name');
  await context.close();
});
