/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { readFileSync } from 'node:fs';
import { expect, type APIRequestContext } from '@playwright/test';
import { csrfHeaders, test } from './support';

/*
 * Tray page: a job entry that runs a transformation opens that run's diagram, with a way back (CWDI-249; live check
 * 2026-12-31, round 3, group T3).
 *
 * - Needs Studio Pipelines and helix-tray connected to a Tray with an online worker; skips otherwise (CI's server has
 *   neither).
 * - The job runs a transformation of 8 rows at 2 s each, so it is still running when the panel opens. The test waits
 *   for the run to end before its folder is removed.
 *
 * Everything made here is in a /public/e2e-... folder named "lc-T3-249", and removed afterwards.
 */

const SP = '/pentaho/plugin/studio-pipelines/api/v1';
const json = { Accept: 'application/json', 'Content-Type': 'application/json' };
const fixture = (name: string) => readFileSync(new URL(`./fixtures/tray/${name}`, import.meta.url), 'utf8');

async function send(request: APIRequestContext, method: 'POST' | 'PUT', path: string, data: unknown) {
  return request.fetch(path, { method, headers: { ...json, ...(await csrfHeaders(request, path)) }, data: JSON.stringify(data) });
}

test('a job entry that ran a transformation opens that run\'s diagram, and the path leads back', { tag: ['@TRY-03', '@CWDI-249'] }, async ({ page, newFolder }) => {
  test.setTimeout(150_000);
  const steps = await page.request.get(`${SP}/catalog/steps`, { headers: { Accept: 'application/json' } });
  test.skip(!steps.ok(), 'Needs the Studio Pipelines designer plugin.');
  const workers = await page.request.get('/pentaho/plugin/helix-tray/api/workers', { headers: { Accept: 'application/json' } });
  const online = workers.ok() ? ((await workers.json()) as { workers: { state: string }[] }).workers.filter((w) => w.state === 'ONLINE') : [];
  test.skip(online.length === 0, 'Needs helix-tray connected to a Tray with an online worker.');

  const folder = await newFolder('lc-T3-249');
  for (const [name, file] of [['lc-T3-249-child.ktr', '249-child.ktr'], ['lc-T3-249-parent.kjb', '249-parent.kjb']]) {
    const saved = await send(page.request, 'PUT', `${SP}/files/content`, { path: `${folder}/${name}`, xml: fixture(file!), revision: null, overwrite: true });
    expect(saved.ok(), `save ${name}: ${await saved.text()}`).toBe(true);
  }
  const started = await send(page.request, 'POST', `${SP}/runs`, { on: 'worker', logLevel: 'Basic', path: `${folder}/lc-T3-249-parent.kjb` });
  expect(started.status(), await started.text()).toBe(202);
  const run = (await started.json()) as { id: string };
  try {
    await expect
      .poll(async () => ((await (await page.request.get(`${SP}/runs/${run.id}`, { headers: { Accept: 'application/json' } })).json()) as { state: string }).state,
        { timeout: 90_000, intervals: [2_000] })
      .toBe('running');

    await page.goto('/pentaho/content/helix-tray/resources/web/index.html');
    // The Runs table's row says "via Tray"; the Queue's row for the same job has a "Stop on worker" button.
    await page.getByRole('row').filter({ hasText: 'lc-T3-249-parent' }).filter({ hasText: 'via Tray' }).first().click();
    const panel = page.getByRole('dialog', { name: 'Run of lc-T3-249-parent' });
    await expect(panel.locator('.react-flow__node').filter({ hasText: 'Run child' })).toBeVisible({ timeout: 30_000 });

    await panel.locator('.react-flow__node').filter({ hasText: 'Run child' }).click();
    // The child run's diagram and steps, under a path that names the job.
    await expect(panel.locator('.react-flow__node').filter({ hasText: 'Wait a bit' })).toBeVisible({ timeout: 30_000 });
    await expect(panel.getByRole('table', { name: 'Steps' }).getByRole('rowheader', { name: 'Generate' })).toBeVisible();
    await panel.getByRole('navigation', { name: 'Where you are in this job' }).getByRole('button', { name: 'lc-T3-249-parent', exact: true }).click();
    await expect(panel.locator('.react-flow__node').filter({ hasText: 'Run child' })).toBeVisible();
    await expect(panel.locator('.react-flow__node').filter({ hasText: 'Wait a bit' })).toHaveCount(0);
  } finally {
    // Let the short child finish so the folder can go; a run still going after that is left to end by itself.
    await expect
      .poll(async () => ((await (await page.request.get(`${SP}/runs/${run.id}`, { headers: { Accept: 'application/json' } })).json()) as { state: string }).state,
        { timeout: 60_000, intervals: [3_000] })
      .not.toMatch(/^(waiting|preparing|running)$/)
      .catch(() => undefined);
  }
});
