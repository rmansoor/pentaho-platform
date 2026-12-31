/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { mkdtempSync, rmSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { expect, type Page } from '@playwright/test';
import { chooseFor, csrfHeaders, openFolder, pathId, test } from './support';

/* Upload dialog and Go to (product review items, live check of 2026-12-31, group D). Folders made here are named lc-D-<ticket>. */

/** With LC_EVIDENCE set (a folder), saves a screenshot as <folder>/<ticket>/<name>.png: the live check's evidence. */
async function evidence(page: Page, ticket: string, name: string) {
  if (!process.env.LC_EVIDENCE) return;
  await page.screenshot({ path: `${process.env.LC_EVIDENCE}/${ticket}/${name}.png`, fullPage: true });
}

test('Upload lists the file types Files keeps, marks a data file it can\'t store, and offers Make a dataset', { tag: ['@UPL-03', '@CWBA-1019'] }, async ({ page, server }) => {
  const folder = '/public/lc-D-1019';
  const dir = mkdtempSync(join(tmpdir(), 'lc-d-1019-'));
  const csv = join(dir, 'lc-d-1019 orders.csv');
  writeFileSync(csv, 'region,amount\nNorth,10\nSouth,20\n');
  const parquet = join(dir, 'lc-d-1019 orders.parquet');
  writeFileSync(parquet, 'PAR1 not really parquet');
  await server.deleteFile(folder);
  await server.createFolder(folder);
  try {
    await openFolder(page, '/public');
    await chooseFor(page, 'lc-D-1019', 'Upload…');
    const dialog = page.getByRole('dialog', { name: 'Upload files' });
    // the list of types the server stores, plugins' types included
    await dialog.getByText('Which files can be uploaded?').click();
    await expect(dialog).toContainText('.prpt');
    await expect(dialog).toContainText('Data files such as .csv, .xlsx or .parquet become datasets: use Make a dataset.');

    await dialog.locator('input[type="file"]').setInputFiles([csv, parquet]);
    // a type Files doesn't keep is marked before it is sent; both data files offer the dataset route
    const files = dialog.getByRole('list').filter({ hasText: 'lc-d-1019 orders.parquet' });
    await expect(files.getByRole('listitem').filter({ hasText: '.parquet' })).toContainText("Can't be stored in Files: its type isn't one Helix keeps here.");
    await expect(files.getByRole('listitem').filter({ hasText: '.csv' })).not.toContainText("Can't be stored");
    await expect(files.getByRole('button', { name: 'Make a dataset' })).toHaveCount(2);
    const make = files.getByRole('listitem').filter({ hasText: '.csv' }).getByRole('button', { name: 'Make a dataset' });
    await evidence(page, 'CWBA-1019', 'upload-dialog-csv-make-a-dataset');
    await make.first().click();
    // a new dataset with that file already chosen
    await expect(page).toHaveURL(/\/console\/datasets\/new/);
    await expect(page.getByRole('main')).toContainText('lc-d-1019 orders.csv');
    await evidence(page, 'CWBA-1019', 'new-dataset-with-the-file');
    expect(await server.list(folder), 'nothing was uploaded').toEqual([]);
  } finally {
    await server.deleteFile(folder);
    rmSync(dir, { recursive: true, force: true });
  }
});

test('Go to finds files and datasets by name across folders from 3 letters', { tag: ['@NAV-05', '@CWBA-1021'] }, async ({ page, server }) => {
  const folder = '/public/lc-D-1021/deeper';
  await server.deleteFile('/public/lc-D-1021');
  await server.createFolder('/public/lc-D-1021');
  await server.createFolder(folder);
  // a file two folders down, with a name nothing else has
  const target = `/pentaho/api/repo/files/${pathId(`${folder}/lc-d-1021-findme.xanalyzer`)}`;
  const report = '<?xml version="1.0" encoding="UTF-8"?><reportRecord><reportSpec catalog="none" cube="none" reportTypeEnum="PIVOT"/></reportRecord>';
  const saved = await page.request.put(target, { data: report, headers: { 'Content-Type': 'text/plain', ...(await csrfHeaders(page.request, target)) } });
  expect(saved.status()).toBe(200);
  try {
    await page.goto('/pentaho/console/home');
    await page.getByRole('button', { name: /^Go to/ }).click();
    const box = page.getByRole('combobox', { name: 'Search commands' });
    const list = page.getByRole('listbox', { name: 'Commands' });
    // two letters search nothing
    await box.fill('lc');
    await page.waitForTimeout(1_500);
    await expect(list.getByRole('option', { name: /findme/ })).toHaveCount(0);
    const started = Date.now();
    await box.fill('1021-findme');
    // each file shows with its folder
    await expect(list.getByRole('option', { name: /lc-d-1021-findme.*lc-D-1021 \/ deeper/ })).toBeVisible({ timeout: 10_000 });
    console.log(`Go to answered in ${Date.now() - started} ms (pause in typing included)`);
    await evidence(page, 'CWBA-1021', 'go-to-finds-file-two-folders-down');

    // datasets too, for a user with data source access (the administrator here)
    const datasets = (await (await page.request.get('/pentaho/plugin/data-access/api/v2/datasets', { headers: { Accept: 'application/json' } })).json()) as { datasets: { name: string }[] };
    if (datasets.datasets.length > 0) {
      const name = datasets.datasets[0]!.name;
      await box.fill(name.slice(0, Math.max(3, Math.min(8, name.length))));
      await expect(list).toContainText('Datasets');
      await expect(list.getByRole('option', { name, exact: true }).first()).toBeVisible({ timeout: 10_000 });
      await evidence(page, 'CWBA-1021', 'go-to-finds-dataset');
    }
  } finally {
    await page.keyboard.press('Escape');
    await server.deleteFile('/public/lc-D-1021');
  }
});
