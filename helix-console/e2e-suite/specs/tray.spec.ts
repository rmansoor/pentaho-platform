/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { randomBytes } from 'node:crypto';
import { readFileSync } from 'node:fs';
import type { FrameLocator, Page } from '@playwright/test';
import { openAdmin, pathId } from '../../e2e/support';
import type { AdminApi } from '../support/admin-api';
import { expect, test as base } from '../support/fixtures';

/*
 * CWBA-985: Tray and its workers, on a real server. Transformations and jobs run only on workers (pentaho.xml
 * pipelines/server-runs=false); the server hands them to Tray, Tray sends each to a worker, and Administration > Tray
 * (the helix-tray plugin) shows the workers, the queue and the runs, with each run's diagram, step counts and log.
 *
 * The worker is the one that comes with the server (CWDI-330), approved by the bundled setup. harness/server.sh moves
 * its ports (Tray 8966, worker 8967) and harness/tray-connect.sh points the helix-tray plugin at it. Runs need the
 * pipeline run service of Studio Pipelines, and the page the helix-tray plugin: both are installed locally (see the
 * README). Without them, on GitHub, these tests skip with the reason.
 *
 * Not here: Tray with workers on other machines and their approval (.github/ci-bundled-tray.sh covers the bundled
 * worker's approval and restart; kettle-tray has its own tests), fair sharing between owners and allowed source
 * folders (Tray settings that need a Tray restart), and a worker lost in the middle of a run.
 */

const FOLDER = '/public/e2e-t985';
const KTR = readFileSync(new URL('../fixtures/e2e-customers.ktr', import.meta.url), 'utf8');
/** The same transformation, stopped with an error by an Abort step after its first row. */
const FAILING = KTR.replace(
  '<type>SelectValues</type>',
  '<type>Abort</type><row_threshold>0</row_threshold><message>E2E: stopped on purpose</message><always_log_rows>Y</always_log_rows><abort_option>ABORT_WITH_ERROR</abort_option>',
);
const unique = (prefix: string) => `${prefix}-${randomBytes(3).toString('hex')}`;

async function needsTray(admin: AdminApi) {
  const installed = await admin.request.get('/pentaho/api/plugin-manager/v1/installed', { headers: { Accept: 'application/json' } });
  expect(installed.ok(), `installed plugins: ${installed.status()}`).toBe(true);
  const ids = ((await installed.json()) as { plugins: Array<{ id: string }> }).plugins.map((p) => p.id);
  test.skip(!ids.includes('helix-tray'), 'the helix-tray plugin (Administration > Tray) is not installed on this server');
  test.skip(!ids.includes('studio-pipelines'), 'Studio Pipelines (the pipeline run service) is not installed on this server');
  const config = await admin.request.get('/pentaho/plugin/helix-tray/api/config', { headers: { Accept: 'application/json' } });
  const usable = config.ok() && ((await config.json()) as { usable?: boolean }).usable === true;
  test.skip(!usable, 'helix-tray is not connected to a Tray (harness/tray-connect.sh)');
}

const test = base.extend<{ folder: string }>({
  folder: async ({ admin }, use) => {
    await needsTray(admin);
    await admin.server.deleteFile(FOLDER);
    await admin.server.createFolder(FOLDER);
    await use(FOLDER);
    await admin.server.deleteFile(FOLDER);
  },
});

async function upload(admin: AdminApi, path: string, text: string) {
  const r = await admin.write('put', `/pentaho/api/repo/files/${pathId(path)}`, { headers: { 'Content-Type': 'application/octet-stream' }, data: text });
  expect(r.ok(), `upload ${path}: ${r.status()}`).toBe(true);
}

/** Administration > Tray: the plugin's page, in its frame. */
async function trayPage(page: Page): Promise<FrameLocator> {
  await openAdmin(page, 'Tray');
  const frame = page.getByRole('region', { name: 'Tray' }).frameLocator('iframe');
  await expect(frame.getByRole('heading', { name: 'Execution environment' })).toBeVisible({ timeout: 30_000 });
  return frame;
}

/** Files > the folder > the file's menu > Run in background > Run. */
async function runInBackground(page: Page, folder: string, name: string) {
  await page.goto(`/pentaho/console/files?path=${encodeURIComponent(folder)}`);
  await page.getByRole('button', { name: new RegExp(`^Actions for ${name}`) }).click();
  await page.getByRole('menuitem', { name: 'Run in background' }).click();
  const dialog = page.getByRole('dialog', { name: 'Run in background' });
  await dialog.getByRole('button', { name: 'Run' }).click();
  await expect(page.getByText(`Running "${name}" in the background`)).toBeVisible({ timeout: 30_000 });
}

/** The run's row on the Tray page, once Tray lists it (Refresh until then). */
async function runRow(frame: FrameLocator, name: string) {
  const row = frame.getByRole('table', { name: 'Runs' }).getByRole('row').filter({ has: frame.getByRole('button', { name: `Open ${name}` }) });
  await expect(async () => {
    await frame.getByRole('button', { name: 'Refresh' }).first().click();
    await expect(row).toHaveCount(1, { timeout: 3_000 });
    await expect(row.getByRole('cell').first()).not.toHaveText(/Waiting|Running/, { timeout: 3_000 });
  }).toPass({ timeout: 90_000, intervals: [1_000, 2_000, 3_000] });
  return row;
}

test.describe('Tray and workers', { tag: ['@CWBA-985'] }, () => {
  test('the bundled worker is online and approved, and pipelines run only on workers', async ({ adminPage: page, admin }) => {
    await needsTray(admin);
    const frame = await trayPage(page);
    await expect(frame.getByRole('radio', { name: /^Only on workers/ })).toBeChecked();
    // Execution environment: Online is a term, its count the definition after it
    await expect(frame.locator('dt:text-is("Online") + dd')).not.toHaveText('0');
    const worker = frame.getByRole('table', { name: 'Workers' }).getByRole('row').filter({ hasText: 'helix-bundled-worker' });
    await expect(worker).toHaveCount(1);
    await expect(worker.getByRole('cell').first()).toHaveText('Online');
    await expect(worker).toContainText(/\d+ \/ \d+/); // slots
    // the bundled setup approved it: nothing is waiting for an administrator
    await expect(frame.getByRole('row').filter({ hasText: 'Pending' })).toHaveCount(0);
  });

  test('a transformation run from Files goes to the worker, and Tray shows its diagram, step counts and log', async ({ adminPage: page, admin, folder }) => {
    const name = unique('e2e-t985-ok');
    await upload(admin, `${folder}/${name}.ktr`, KTR);
    await runInBackground(page, folder, name);

    const frame = await trayPage(page);
    const row = await runRow(frame, name);
    await expect(row.getByRole('cell').nth(0)).toHaveText('Finished');
    await expect(row).toContainText('127.0.0.1:');
    await row.getByRole('button', { name: `Open ${name}` }).click();

    const run = frame.getByRole('dialog', { name: `Run of ${name}` });
    await expect(run).toContainText('Finished');
    await expect(run.getByRole('region', { name: 'Diagram' }).getByRole('button', { name: /^Choose Customers: .*Finished, 3 rows written/ })).toBeVisible();
    const steps = run.getByRole('table', { name: 'Steps' });
    await expect(steps.getByRole('row').filter({ has: frame.getByRole('rowheader', { name: /^Columns/ }) })).toContainText(/Finished\s*3\s*3/);
    const log = run.getByRole('log', { name: `Log text of ${name}` });
    await expect(log).toContainText(`Dispatching started for transformation [${name}]`);
    await expect(log).toContainText('Columns.0 - Finished processing (I=0, O=0, R=3, W=3');
    await run.getByRole('button', { name: 'Close' }).click();
    await expect(run).toHaveCount(0);
  });

  test.describe('a transformation that fails', () => {
    let name = '';
    test.beforeEach(async ({ adminPage: page, admin, folder }) => {
      name = unique('e2e-t985-fail');
      await upload(admin, `${folder}/${name}.ktr`, FAILING);
      await runInBackground(page, folder, name);
    });

    test('is shown as failed, with why, and its whole log has the step\'s message', async ({ adminPage: page }) => {
      const frame = await trayPage(page);
      const row = await runRow(frame, name);
      await expect(row.getByRole('cell').nth(0)).toHaveText('Failed');
      await row.getByRole('button', { name: `Open ${name}` }).click();
      const run = frame.getByRole('dialog', { name: `Run of ${name}` });
      await expect(run.getByRole('region', { name: 'Why it failed' })).toContainText('causing abort');
      const steps = run.getByRole('table', { name: 'Steps' });
      await expect(steps.getByRole('row').filter({ has: frame.getByRole('rowheader', { name: /^Columns/ }) }).getByRole('cell').first()).toHaveText('Failed');
      const log = run.getByRole('region', { name: 'Log' });
      await log.getByRole('button', { name: 'Show the whole log' }).click();
      await expect(log.getByRole('log')).toContainText('Columns.0 - ERROR');
      await expect(log.getByRole('log')).toContainText('E2E: stopped on purpose');
    });

    test("its log, shown for the failed step, has that step's lines", async ({ adminPage: page }) => {
      test.info().annotations.push({ type: 'bug', description: 'CWBA-1096' });
      test.fail(true, "CWBA-1096: the failed step's filter matches no line (they are tagged Columns.0)");
      const frame = await trayPage(page);
      const row = await runRow(frame, name);
      await row.getByRole('button', { name: `Open ${name}` }).click();
      const log = frame.getByRole('dialog', { name: `Run of ${name}` }).getByRole('region', { name: 'Log' });
      await expect(log).toContainText('Only the lines of Columns');
      await expect(log.getByRole('log')).toContainText('E2E: stopped on purpose', { timeout: 10_000 });
    });
  });

  test('only an administrator sees Tray: no page and no Tray API for the others', async ({ userPage, userApi, noRightsApi, admin }) => {
    await needsTray(admin);
    await userPage.goto('/pentaho/console/admin');
    await expect(userPage.getByRole('navigation', { name: 'Administration pages' }).getByRole('button', { name: 'Tray' })).toHaveCount(0);
    for (const api of [userApi, noRightsApi]) {
      for (const path of ['runs?limit=5', 'workers', 'environment', 'jobs']) {
        const r = await api.request.get(`/pentaho/plugin/helix-tray/api/${path}`, { headers: { Accept: 'application/json' } });
        expect(r.status(), `helix-tray ${path} without Administer Security`).toBeGreaterThanOrEqual(401);
        expect(r.status()).toBeLessThan(500);
      }
    }
  });
});
