/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { expect, test, type Page } from '@playwright/test';
import { readFileSync } from 'node:fs';
import { adminPage } from './support';

/*
 * Live checks of the console against a real server. They read what is there, and write only
 * inside one folder they create (/home/<user>/helix-ci-check), which the last check moves to the
 * trash. User settings are only read.
 *
 * The tags are the feature IDs of the Helix Console design document (feature-report.ts).
 *
 * The tests run in order, but not in Playwright's serial mode: after a failure the rest still run, on a
 * new page with the same session, so one broken feature doesn't hide the others. Each test therefore
 * opens the page it needs. Only the upload needs an earlier test: it uses the file the download got.
 */

const REPORTS = '/public/Retail/Reports';
const CHECK_FOLDER = 'helix-ci-check';

let page: Page;
const warnings: string[] = [];
const failedRequests: string[] = [];
let downloaded: { path: string; name: string } | undefined;

/** Moves the single-page app to a console address (servers without ConsolePageFilter 404 deep links). */
async function go(to: string) {
  await page.evaluate((url) => {
    window.history.pushState({}, '', `/pentaho/console${url}`);
    window.dispatchEvent(new PopStateEvent('popstate'));
  }, to);
}

test.beforeAll(async ({ browser }) => {
  const context = await browser.newContext({ storageState: 'e2e/.auth/session.json', acceptDownloads: true });
  page = await context.newPage();
  page.on('console', (m) => {
    if (m.type() === 'warning' || m.type() === 'error') warnings.push(m.text());
  });
  page.on('response', (r) => {
    if (r.status() >= 400 && r.url().includes('/pentaho/')) failedRequests.push(`${r.status()} ${r.request().method()} ${r.url()}`);
  });
  const response = await page.goto('/pentaho/console/');
  if (!response || response.status() === 404) await page.goto('/pentaho/console/index.html');
  await expect(page.getByRole('navigation').first()).toBeVisible();
});

test('The console opens at Home, also from /index.html', { tag: ['@SHL-09'] }, async () => {
  await expect(page).toHaveURL(/\/pentaho\/console\/home$/);
  await expect(page.getByRole('heading', { name: 'Home' })).toBeVisible();
});

test('Areas outside the first download load when opened', { tag: ['@SHL-01'] }, async () => {
  const chunk = page.waitForResponse((r) => /\/assets\/SchedulesPage-[^/]+\.js$/.test(r.url()));
  await go('/schedules');
  expect((await chunk).status()).toBe(200);
  await expect(page.getByRole('heading', { name: 'Schedules' })).toBeVisible();
});

test.afterAll(async () => {
  console.log(`\nRequests that failed (${failedRequests.length}):\n${failedRequests.join('\n') || '  none'}`);
  await page.context().close();
});

test('Files lists a folder through the paged /children call, and the tree asks for folders only', { tag: ['@FIL-01', '@FIL-04'] }, async () => {
  const children = page.waitForResponse((r) => r.url().includes('/children?') && r.url().includes('offset=0'));
  const subfolders = page.waitForResponse((r) => r.url().includes('/tree?') && r.url().includes('FOLDERS'));
  await go(`/files?path=${encodeURIComponent(REPORTS)}`);

  const grid = page.getByRole('grid', { name: 'Files in Reports' });
  await expect(grid).toBeVisible();
  expect((await children).status()).toBe(200);
  expect((await subfolders).status()).toBe(200);
  const rows = grid.getByRole('row');
  expect(await rows.count()).toBeGreaterThan(1);
  // A folder this size fits in one page whether or not the server pages.
  await expect(page.getByRole('button', { name: 'Show more' })).toHaveCount(0);
  await expect(page.getByRole('button', { name: 'View', exact: true })).toBeVisible();
});

test('Refreshing a console page or opening it from a bookmark works (ConsolePageFilter)', { tag: ['@G-01'] }, async () => {
  const response = await page.goto(`/pentaho/console/files?path=${encodeURIComponent(REPORTS)}`);
  expect(response?.status(), 'deep link to /console/files').toBe(200);
  await expect(page.getByRole('grid', { name: 'Files in Reports' })).toBeVisible();
  await page.reload();
  await expect(page.getByRole('grid', { name: 'Files in Reports' })).toBeVisible();
});

test('Filter this folder narrows the table and clears with Escape', { tag: ['@FIL-06'] }, async () => {
  await go(`/files?path=${encodeURIComponent(REPORTS)}`);
  const grid = page.getByRole('grid', { name: 'Files in Reports' });
  await expect(grid).toBeVisible();
  const all = await grid.getByRole('row').count();
  const first = (await grid.getByRole('row').nth(1).getByRole('gridcell').first().textContent()) ?? '';
  const box = page.getByRole('searchbox', { name: 'Filter this folder' });
  await box.fill(first.trim().split(/\s+/)[0]!.toUpperCase());
  await expect(grid.getByRole('row').nth(1)).toContainText(first.trim());
  expect(await grid.getByRole('row').count()).toBeLessThanOrEqual(all);
  await box.fill('zz-no-such-file-zz');
  await expect(page.getByText(/Nothing in this folder matches/)).toBeVisible();
  await box.press('Escape');
  await expect(grid.getByRole('row')).toHaveCount(all);
});

test('Download exports the folder as a .zip with its manifest', { tag: ['@DWN-02'] }, async () => {
  // a single file downloads as itself (CWBA-371); a folder is the export another server imports
  await go(`/files?path=${encodeURIComponent(REPORTS)}`);
  const grid = page.getByRole('grid', { name: 'Files in Reports' });
  await expect(grid).toBeVisible();
  await page.getByRole('button', { name: 'More actions' }).click();
  const item = page.getByRole('menuitem', { name: 'Download this folder as .zip' });
  await expect(item).not.toHaveAttribute('aria-disabled', 'true');

  const download = page.waitForEvent('download');
  await item.click();
  const file = await download;
  const path = await file.path();
  const bytes = readFileSync(path);
  expect(file.suggestedFilename()).toMatch(/\.zip$/);
  expect(bytes.subarray(0, 2).toString()).toBe('PK');
  expect(bytes.includes(Buffer.from('exportManifest.xml'))).toBe(true);
  downloaded = { path, name: file.suggestedFilename() };
});

test('Upload imports that .zip into a new folder', { tag: ['@FIL-11', '@UPL-02'] }, async () => {
  test.skip(!downloaded, 'needs the download');
  const user = await page.evaluate(async () => (await fetch('/pentaho/api/session/userName')).text());
  const home = `/home/${user}`;
  await go(`/files?path=${encodeURIComponent(home)}`);
  await expect(page.getByRole('grid', { name: /^Files in / }).or(page.getByText('This folder is empty.'))).toBeVisible();

  await page.getByRole('button', { name: /^New/ }).click();
  await page.getByRole('menuitem', { name: 'New folder' }).click();
  const create = page.getByRole('dialog', { name: 'New folder' });
  await create.getByLabel('Name').fill(CHECK_FOLDER);
  await create.getByRole('button', { name: 'Create' }).click();
  await expect(page.getByText(`Created folder "${CHECK_FOLDER}"`)).toBeVisible();

  await go(`/files?path=${encodeURIComponent(`${home}/${CHECK_FOLDER}`)}`);
  await expect(page.getByText('This folder is empty.')).toBeVisible();
  await page.getByRole('button', { name: /^New/ }).click();
  await page.getByRole('menuitem', { name: 'Upload files' }).click();
  const upload = page.getByRole('dialog', { name: 'Upload files' });
  await upload.locator('input[type="file"]').setInputFiles({ name: downloaded!.name, mimeType: 'application/zip', buffer: readFileSync(downloaded!.path) });
  await expect(upload.getByRole('group', { name: 'When uploading a .zip downloaded from Helix' })).toBeVisible();
  await upload.getByRole('button', { name: 'Upload' }).click();
  await expect(page.getByText(`Uploaded "${downloaded!.name}"`)).toBeVisible({ timeout: 30_000 });
  await expect(page.getByRole('grid', { name: `Files in ${CHECK_FOLDER}` }).getByRole('row').nth(1)).toBeVisible();

  // CWBA-25: the export re-imports identically: the same files and folders, with the same titles and sizes.
  const original = await tree(REPORTS);
  const target = `${home}/${CHECK_FOLDER}`;
  const imported = await tree(target);
  // A folder's export carries the folder itself: what arrived is <check folder>/Reports.
  const root = imported.some((e) => e.path === '/Reports') ? await tree(`${target}/Reports`) : imported;
  expect(root).toEqual(original);
});

/** Everything under a folder, as [relative path, folder, title, size], sorted: what an identical re-import must match. */
async function tree(path: string) {
  const entries = await page.evaluate(async (p) => {
    const id = encodeURIComponent(p.replace(/\//g, ':'));
    const json = await (await fetch(`/pentaho/api/repo/files/${id}/tree?depth=-1&showHidden=true&filter=*`, { headers: { Accept: 'application/json' } })).json();
    const out: { path: string; folder: boolean; title: string; size: number }[] = [];
    type Node = { file: { path: string; folder: string | boolean; title?: string; fileSize?: string | number }; children?: Node | Node[] };
    const walk = (n: Node) => {
      for (const c of n.children === undefined ? [] : Array.isArray(n.children) ? n.children : [n.children]) {
        out.push({ path: c.file.path.slice(p.length), folder: String(c.file.folder) === 'true', title: c.file.title ?? '', size: Number(c.file.fileSize ?? 0) });
        walk(c);
      }
    };
    walk(json);
    return out;
  }, path);
  return entries.sort((a, b) => a.path.localeCompare(b.path));
}

test('Administration > PDI status reads the Carte servlet', { tag: ['@SYS-09'] }, async () => {
  const status = page.waitForResponse((r) => r.url().includes('/kettle/status?xml=Y'));
  await go('/admin');
  // CWBA-786: a page in the side list; a dot after the name when the server needs attention
  await adminPage(page, /^Pipeline runs(\s|$)/).click();
  const response = await status;
  expect(response.status(), 'GET /kettle/status?xml=Y').toBe(200);
  await expect(page.getByText('Pipelines on this server')).toBeVisible();
  await expect(page.getByText('Memory', { exact: true })).toBeVisible();
});

test('Opening a report loads the plugins without unsupported-bridge warnings', { tag: ['@FIL-16', '@TAB-03'] }, async () => {
  await go(`/files?path=${encodeURIComponent(REPORTS)}`);
  const grid = page.getByRole('grid', { name: 'Files in Reports' });
  const report = grid.getByRole('row').filter({ hasText: /Products|Review|Scorecard|Sheet/ }).first();
  await report.dblclick();
  await expect(page.locator('iframe').first()).toBeVisible({ timeout: 30_000 });
  // Give the report viewer and data-access time to call into the bridge.
  await page.waitForTimeout(8_000);

  const listeners = await page.evaluate(() => {
    const w = window as unknown as Record<string, unknown>;
    return ['addGlassPaneListener', 'removeGlassPaneListenerById', 'mantle_notifyGlasspaneListeners', 'mantle_loadOverlay'].filter(
      (n) => typeof w[n] === 'function',
    );
  });
  expect(listeners).toHaveLength(4);
  const unsupported = warnings.filter((w) => /is not supported by the Helix console/.test(w));
  expect(unsupported, unsupported.join('\n')).toEqual([]);
});

test('Clean-up: move the check folder to the trash', { tag: ['@FIL-13'] }, async () => {
  const user = await page.evaluate(async () => (await fetch('/pentaho/api/session/userName')).text());
  await go(`/files?path=${encodeURIComponent(`/home/${user}`)}`);
  const grid = page.getByRole('grid', { name: /^Files in / });
  const row = grid.getByRole('row').filter({ hasText: CHECK_FOLDER });
  await expect(grid.or(page.getByText('This folder is empty.'))).toBeVisible();
  test.skip((await row.count()) === 0, 'needs the folder the upload made');
  await row.click();
  await page.getByRole('button', { name: 'More actions' }).click();
  await page.getByRole('menuitem', { name: /^Send to trash|^In den Papierkorb/ }).click();
  await expect(page.getByText(`Moved "${CHECK_FOLDER}" to trash`)).toBeVisible();
});
