/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { expect, test } from '@playwright/test';

/*
 * Performance budget (CWBA-11, quality/README.md): the console is ready within 1.5 s of signing in, on the reference
 * machine, which is the runner of the console-e2e job, with the server on the same machine.
 *
 * "Ready" is Home with its data loaded: its heading and no "Loading…". Measured from pressing Enter on the server's
 * sign-in page. The sign-in project has already signed in once, so the server is warm; the budget is the median of
 * three sign-ins, so one slow garbage collection doesn't decide it.
 */
const BUDGET_MS = 1500;
const RUNS = 3;

test('The console is ready within 1.5 s of signing in', { tag: ['@PERF-01'] }, async ({ browser }, info) => {
  const user = process.env.HELIX_USER;
  const password = process.env.HELIX_PASSWORD;
  if (!user || !password) throw new Error('Set HELIX_USER and HELIX_PASSWORD.');
  const times: number[] = [];
  for (let run = 0; run < RUNS; run++) {
    // a new browser profile: nothing cached, no session
    const context = await browser.newContext({ storageState: { cookies: [], origins: [] } });
    const page = await context.newPage();
    await page.goto('/pentaho/Login');
    await page.locator('input[name="j_username"]').fill(user);
    await page.locator('input[name="j_password"]').fill(password);
    const start = Date.now();
    await page.keyboard.press('Enter');
    await page.waitForURL((url) => !url.pathname.endsWith('/Login') || url.search.includes('login_error'), { timeout: 30_000 });
    // a refused sign-in: stop, retrying could lock the account
    if (/login_error/.test(page.url()) || page.url().endsWith('/Login')) throw new Error(`Sign-in was refused (${page.url()}). Not retrying.`);
    await expect(page.getByRole('heading', { level: 1, name: 'Home' })).toBeVisible({ timeout: 30_000 });
    await expect(page.getByText('Loading…', { exact: true })).toHaveCount(0, { timeout: 30_000 });
    times.push(Date.now() - start);
    await context.close();
  }
  const median = [...times].sort((a, b) => a - b)[Math.floor(RUNS / 2)]!;
  info.annotations.push({ type: 'ready after sign-in (ms)', description: `${times.join(', ')}; median ${median}` });
  console.log(`Console ready after sign-in: ${times.join(' ms, ')} ms; median ${median} ms (budget ${BUDGET_MS} ms)`);
  expect(median, `Ready after sign-in, median of ${RUNS}`).toBeLessThanOrEqual(BUDGET_MS);
});
