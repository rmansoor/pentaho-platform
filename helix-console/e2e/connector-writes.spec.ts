/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { execFileSync } from 'node:child_process';
import { fileURLToPath } from 'node:url';
import { expect, type APIRequestContext, type Page } from '@playwright/test';
import { csrfHeaders, signIn, test } from './support';

/*
 * A dataset writes its rows to a table through a connector connection (CWBA-628), checked on a running server (live
 * check of 2026-12-31, group D3). Needs the MongoDB connector installed and a throwaway MongoDB the person running the
 * tests starts in a container:
 *
 *   LC_MONGO=host:port/database  LC_MONGO_USER=...  LC_MONGO_PASSWORD=...  LC_MONGO_CONTAINER=<docker container name>
 *
 * The container's mongosh makes the target collection and reads the written documents back. Without these the tests
 * skip. Everything made here is named "lc-D3-628 ..." (collections lc_d3_628_*) and removed afterwards.
 */

const DA = '/pentaho/plugin/data-access/api/v2';
const CSV = fileURLToPath(new URL('./fixtures/connectors/lc-d3-628-orders.csv', import.meta.url));
const MONGO = (() => {
  const m = /^([^:/]+):(\d+)\/(.+)$/.exec(process.env.LC_MONGO ?? '');
  const { LC_MONGO_USER: user, LC_MONGO_PASSWORD: password, LC_MONGO_CONTAINER: container } = process.env;
  return m && user && password && container ? { host: m[1]!, port: m[2]!, database: m[3]!, user, password, container } : null;
})();
const CONNECTION = 'lc-D3-628 mongo';

/** Runs a mongosh script in the test MongoDB's container and gives what it prints. */
function mongosh(script: string): string {
  const m = MONGO!;
  return execFileSync('docker', ['exec', m.container, 'mongosh', '--quiet', '-u', m.user, '-p', m.password, '--authenticationDatabase', 'admin', m.database, '--eval', script], { encoding: 'utf8' });
}

async function call(request: APIRequestContext, method: 'GET' | 'POST' | 'PUT' | 'DELETE', path: string, data?: unknown) {
  const headers: Record<string, string> = { Accept: 'application/json' };
  if (method !== 'GET') Object.assign(headers, await csrfHeaders(request, path), data === undefined ? {} : { 'Content-Type': 'application/json' });
  return request.fetch(path, { method, headers, data: data === undefined ? undefined : JSON.stringify(data) });
}

async function deleteConnection(request: APIRequestContext, name: string) {
  const list = (await (await call(request, 'GET', `${DA}/connector-connections`)).json()) as { id: string; name: string }[];
  for (const c of list.filter((x) => x.name === name)) await call(request, 'DELETE', `${DA}/connector-connections/${c.id}`);
}

/** Deletes every dataset whose name starts with the prefix (drafts included). */
async function deleteDatasets(request: APIRequestContext, prefix: string) {
  const list = (await (await call(request, 'GET', `${DA}/datasets`)).json()) as { datasets: { id: string; name: string }[] };
  for (const d of list.datasets.filter((x) => x.name.startsWith(prefix))) {
    const got = await call(request, 'GET', `${DA}/datasets/${encodeURIComponent(d.id)}`);
    if (got.status() === 404) continue;
    const target = `${DA}/datasets/${encodeURIComponent(d.id)}?confirm=true`;
    const r = await request.delete(target, { headers: { Accept: 'application/json', 'If-Match': got.headers().etag ?? '', ...(await csrfHeaders(request, target)) } });
    expect(r.ok(), `delete dataset ${d.name}: ${r.status()}`).toBe(true);
  }
}

/** The connector connection to the test MongoDB, made through the console's form and shared for Read (and Write). */
async function createMongoConnection(page: Page, share: { user: string; write: boolean }) {
  const m = MONGO!;
  await page.goto('/pentaho/console/connections');
  await page.getByRole('button', { name: 'New connector connection' }).click();
  const d = page.getByRole('dialog', { name: 'New connector connection' });
  await d.getByRole('textbox', { name: 'Name' }).fill(CONNECTION);
  await d.getByRole('combobox', { name: 'Connector' }).selectOption({ label: 'MongoDB' });
  await d.getByRole('textbox', { name: 'Hosts *' }).fill(m.host);
  await d.getByRole('textbox', { name: 'Port', exact: true }).fill(m.port);
  await d.getByRole('textbox', { name: 'Database', exact: true }).fill(m.database);
  await d.getByRole('textbox', { name: 'User', exact: true }).fill(m.user);
  await d.getByRole('textbox', { name: 'Password', exact: true }).fill(m.password);
  await d.getByRole('checkbox', { name: 'TLS' }).uncheck();
  await d.getByRole('button', { name: 'Add a role or user' }).click();
  await d.getByRole('combobox', { name: 'Role or user for share 1' }).selectOption('User');
  await d.getByRole('textbox', { name: 'Name of share 1' }).fill(share.user);
  if (share.write) await d.getByRole('checkbox', { name: /^Write for / }).check();
  await d.getByRole('button', { name: 'Test' }).click();
  await expect(d.getByRole('status')).toContainText('Connected.', { timeout: 30_000 });
  await d.getByRole('button', { name: 'Save' }).click();
  await expect(page.getByText(`Saved connector connection "${CONNECTION}"`)).toBeVisible();
}

/** Uploads the orders file as a new dataset and goes to the Publish step. */
async function uploadToPublishStep(page: Page, name: string) {
  await page.goto('/pentaho/console/datasets/new');
  await page.getByRole('textbox', { name: 'Name', exact: true }).fill(name);
  const [chooser] = await Promise.all([page.waitForEvent('filechooser'), page.getByRole('button', { name: 'CSV, Excel, Parquet or JSON file' }).click()]);
  await chooser.setFiles(CSV);
  await page.getByRole('button', { name: 'Preview data' }).click();
  await expect(page.getByRole('list', { name: 'Step 2 of 4' })).toBeVisible({ timeout: 30_000 });
  await page.getByRole('button', { name: 'Next' }).click();
  await expect(page.getByRole('list', { name: 'Step 3 of 4' })).toBeVisible();
  await page.getByRole('button', { name: 'Next' }).click();
  await expect(page.getByRole('list', { name: 'Step 4 of 4' })).toBeVisible();
  const region = page.getByRole('region', { name: 'Write the rows to a connector table' });
  await region.getByRole('checkbox', { name: 'Write the rows to a connector table' }).check();
  return region;
}

test.describe('Write dataset rows to a connector table (CWBA-628)', () => {
  test.skip(!MONGO, 'set LC_MONGO, LC_MONGO_USER, LC_MONGO_PASSWORD and LC_MONGO_CONTAINER (a throwaway MongoDB)');
  test.setTimeout(150_000);

  test.beforeEach(async ({ page }) => {
    const installed = await page.request.get('/pentaho/api/connectors/v1/installed', { headers: { Accept: 'application/json' } });
    const ids = installed.ok() ? ((await installed.json()) as { connectors?: { id: string }[] }).connectors?.map((c) => c.id) ?? [] : [];
    test.skip(!ids.includes('mongodb'), "the MongoDB connector isn't installed on this server");
    await deleteDatasets(page.request, 'lc-D3-628');
    await deleteConnection(page.request, CONNECTION);
    mongosh('db.getCollectionNames().filter(n => n.startsWith("lc_d3_628")).forEach(n => db.getCollection(n).drop())');
  });

  test.afterEach(async ({ page }) => {
    await deleteDatasets(page.request, 'lc-D3-628');
    await deleteConnection(page.request, CONNECTION);
    mongosh('db.getCollectionNames().filter(n => n.startsWith("lc_d3_628")).forEach(n => db.getCollection(n).drop())');
  });

  test('a published dataset writes its rows to a MongoDB collection, every type kept, and the write is in its history', { tag: ['@DS-13', '@CWBA-628'] }, async ({ page }) => {
    mongosh('db.createCollection("lc_d3_628_orders")');
    await createMongoConnection(page, { user: 'admin', write: true });
    const region = await uploadToPublishStep(page, 'lc-D3-628 orders');
    await region.getByRole('combobox', { name: 'Connector connection' }).selectOption({ label: CONNECTION });
    await region.getByRole('textbox', { name: 'Table' }).fill('lc_d3_628_orders');
    // MongoDB's REPLACE isn't one transaction, so the connector doesn't offer it
    await expect(region.getByRole('radio', { name: /^Replace the table's rows/ })).toBeDisabled();
    await expect(region.getByRole('checkbox', { name: 'Write after each load, scheduled loads included' })).toBeChecked();
    await page.getByRole('button', { name: 'Publish' }).click();
    await expect(page.getByText('Loaded 3 rows.')).toBeVisible({ timeout: 60_000 });

    await page.goto('/pentaho/console/datasets');
    await page.getByRole('button', { name: 'More actions for lc-D3-628 orders' }).click();
    await page.getByRole('menuitem', { name: /Refresh data/ }).click();
    const history = page.getByRole('dialog').getByRole('list', { name: 'History' });
    await expect(history.getByRole('listitem').first()).toContainText(/Written to the connector table.*3 rows/, { timeout: 30_000 });
    await expect(page.getByRole('dialog').getByRole('button', { name: `Write to ${CONNECTION}: lc_d3_628_orders now` })).toBeVisible();

    const docs = mongosh('EJSON.stringify(db.lc_d3_628_orders.find({}, {_id: 0}).sort({id: 1}).toArray())');
    const rows = JSON.parse(docs) as Record<string, Record<string, string> | string | number | boolean>[];
    expect(rows).toHaveLength(3);
    expect(rows[0]).toEqual({
      id: 1, name: 'Zoë', amount: { $numberDecimal: '12.50' }, ok: true, day: { $date: '2026-12-22T00:00:00Z' }, at: { $date: '2026-12-22T10:15:30Z' },
    });
    expect(rows.map((r) => r.ok)).toEqual([true, false, true]);
    // each value keeps its type: a whole number as a 64-bit integer, a decimal as Decimal128, dates as dates
    const types = mongosh('EJSON.stringify(db.lc_d3_628_orders.aggregate([{$limit: 1}, {$project: {_id: 0, id: {$type: "$id"}, name: {$type: "$name"}, amount: {$type: "$amount"}, ok: {$type: "$ok"}, day: {$type: "$day"}, at: {$type: "$at"}}}]).toArray())');
    expect(JSON.parse(types)).toEqual([{ id: 'long', name: 'string', amount: 'decimal', ok: 'bool', day: 'date', at: 'date' }]);
  });

  test('writing to a collection that doesn\'t exist yet creates it', { tag: ['@DS-13', '@CWBA-628'] }, async ({ page }) => {
    test.fail(true, 'CWBA-1443: the write fails "There is no collection …" although the form says the connector creates a new table');
    await createMongoConnection(page, { user: 'admin', write: true });
    const region = await uploadToPublishStep(page, 'lc-D3-628 new');
    await region.getByRole('combobox', { name: 'Connector connection' }).selectOption({ label: CONNECTION });
    await region.getByRole('textbox', { name: 'Table' }).fill('lc_d3_628_new');
    await page.getByRole('button', { name: 'Publish' }).click();
    await expect(page.getByText('Loaded 3 rows.')).toBeVisible({ timeout: 60_000 });
    await expect.poll(() => mongosh('db.lc_d3_628_new.countDocuments()').trim(), { timeout: 20_000 }).toBe('3');
  });

  test('someone with only Read on the connection isn\'t offered it as a target, and setting it anyway is refused', { tag: ['@DS-13', '@CWBA-628'] }, async ({ page, browser, server, newUser }) => {
    test.setTimeout(240_000);
    await server.createRole('lc-D3-628-makers', ['org.pentaho.repository.read', 'org.pentaho.repository.create', 'org.pentaho.platform.dataaccess.datasource.security.manage']);
    try {
      const ann = await newUser('lc-D3-628-ann', ['lc-D3-628-makers']);
      await createMongoConnection(page, { user: ann, write: false });
      const context = await browser.newContext({ storageState: { cookies: [], origins: [] } });
      const own = await context.newPage();
      await signIn(own, ann);
      const region = await uploadToPublishStep(own, 'lc-D3-628 ann');
      // only connections the person may write to are offered
      await expect(region.getByRole('combobox', { name: 'Connector connection' }).locator('option')).toHaveText(['Choose a connection']);
      await region.getByRole('checkbox', { name: 'Write the rows to a connector table' }).uncheck();
      await own.getByRole('button', { name: 'Save as draft' }).click();
      await expect(own.getByText('Loaded 3 rows.')).toBeVisible({ timeout: 60_000 });

      // the API refuses the target too
      const list = (await (await call(own.request, 'GET', `${DA}/datasets`)).json()) as { datasets: { id: string; name: string }[] };
      const id = list.datasets.find((d) => d.name === 'lc-D3-628 ann')!.id;
      const got = await call(own.request, 'GET', `${DA}/datasets/${id}`);
      const definition = (await got.json()) as Record<string, unknown>;
      const put = await own.request.fetch(`${DA}/datasets/${id}`, {
        method: 'PUT',
        headers: { Accept: 'application/json', 'Content-Type': 'application/json', ...(got.headers().etag ? { 'If-Match': got.headers().etag! } : {}), ...(await csrfHeaders(own.request, `${DA}/datasets/${id}`)) },
        data: JSON.stringify({ ...definition, connectorOutput: { nativeConnection: CONNECTION, nativeTable: { name: 'lc_d3_628_ann' }, mode: 'APPEND', afterLoad: true } }),
      });
      // one answer whether the connection doesn't exist or isn't shared for Write; the server audits the refusal
      // (pentaho.log: "user=… connection=… op=check-write result=refused not-shared")
      expect(put.status(), await put.text()).toBe(403);
      expect(await put.text()).toContain('There is no connector connection by that name shared with you');
      await context.close();
    } finally {
      await deleteDatasets(page.request, 'lc-D3-628');
      await server.deleteRole('lc-D3-628-makers');
    }
  });
});
