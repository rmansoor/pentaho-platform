/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { readFileSync } from 'node:fs';
import { fileURLToPath } from 'node:url';
import { expect, type APIRequestContext, type Page } from '@playwright/test';
import { csrfHeaders, test } from './support';

/*
 * Connector plugins checked on a private server (live check of 2026-12-31, group D3): Apache Druid (CWBA-651), REST and
 * OpenAPI (CWBA-653), DuckDB with S3 and Iceberg (CWBA-790) and Kettle's built-in types inside the server (CWBA-998).
 * Each part needs its connector installed and a throwaway service the person running the tests starts; without them
 * it skips:
 *
 *   LC_DRUID=host:port                        Druid 28+ without TLS or sign-in (helix-connectors scripts/kit-db.sh druid,
 *                                             with the kit's kit_types table loaded)
 *   LC_REST_URL=http://localhost:port/api     e2e/fixtures/connectors/lc-rest-api.py <port> <token>
 *   LC_REST_TOKEN=<token>
 *   ICEBERG_KEY_ID, ICEBERG_SECRET,           helix-connectors scripts/iceberg-minio.sh start (.kit/iceberg.env); the
 *   ICEBERG_TABLE, ICEBERG_OTHER_TABLE        server started with -Dhelix.duckdb.s3Endpoints=aws,minio=<endpoint> and
 *                                             the package connector-duckdb-extensions-<platform> installed
 *   LC_PG=host:port/db, LC_PG_USER, LC_PG_PASSWORD   PostgreSQL 12+ without TLS (CWBA-998); the bulk-loader test
 *                                             also needs CREATE TABLE lc_d3_998_bulk (id int, name text, amount numeric(10,2))
 *
 * Everything made here is named "lc-D3-…" and removed afterwards.
 */

const DA = '/pentaho/plugin/data-access/api';
const DATASETS = `${DA}/v2/datasets`;
const CONNECTIONS = `${DA}/datasource/jdbc/connection`;
const SP = '/pentaho/plugin/studio-pipelines/api/v1';

async function installed(page: Page, id: string): Promise<boolean> {
  const got = await page.request.get('/pentaho/api/connectors/v1/installed', { headers: { Accept: 'application/json' } });
  return got.ok() && (((await got.json()) as { connectors?: { id: string }[] }).connectors?.some((c) => c.id === id) ?? false);
}

async function call(request: APIRequestContext, method: 'GET' | 'POST' | 'PUT' | 'DELETE', path: string, data?: unknown) {
  const headers: Record<string, string> = { Accept: 'application/json' };
  if (method !== 'GET') Object.assign(headers, await csrfHeaders(request, path), data === undefined ? {} : { 'Content-Type': 'application/json' });
  return request.fetch(path, { method, headers, data: data === undefined ? undefined : JSON.stringify(data) });
}

/** Deletes every dataset (drafts included) whose name starts with the prefix. */
async function deleteDatasets(request: APIRequestContext, prefix: string) {
  const list = (await (await call(request, 'GET', DATASETS)).json()) as { datasets: { id: string; name: string }[] };
  for (const d of list.datasets.filter((x) => x.name.startsWith(prefix))) {
    const got = await call(request, 'GET', `${DATASETS}/${encodeURIComponent(d.id)}`);
    if (got.status() === 404) continue;
    const target = `${DATASETS}/${encodeURIComponent(d.id)}?confirm=true`;
    const r = await request.delete(target, { headers: { Accept: 'application/json', 'If-Match': got.headers().etag ?? '', ...(await csrfHeaders(request, target)) } });
    expect(r.ok(), `delete dataset ${d.name}: ${r.status()}`).toBe(true);
  }
}

/** Deletes database connections (Data Sources) and connector connections whose name starts with the prefix. */
async function deleteConnections(request: APIRequestContext, prefix: string) {
  const db = await call(request, 'GET', CONNECTIONS);
  const names = db.ok() ? [((await db.json()) as { Item?: string | string[] }).Item ?? []].flat() : [];
  for (const name of names.filter((n) => n.startsWith(prefix))) {
    const r = await call(request, 'DELETE', `${CONNECTIONS}/${encodeURIComponent(name)}`);
    expect(r.ok(), `delete connection ${name}: ${r.status()}`).toBe(true);
  }
  const native = (await (await call(request, 'GET', `${DA}/v2/connector-connections`)).json()) as { id: string; name: string }[];
  for (const c of native.filter((x) => x.name.startsWith(prefix))) await call(request, 'DELETE', `${DA}/v2/connector-connections/${c.id}`);
}

/** New database connection: name and type, then the form's own fields. */
async function openConnectionForm(page: Page, name: string, type: string) {
  await page.goto('/pentaho/console/connections');
  await page.getByRole('button', { name: 'New database connection' }).click();
  const sheet = page.getByRole('dialog', { name: 'New database connection' });
  await sheet.getByLabel('Connection name').fill(name);
  await sheet.getByLabel('Database type').selectOption({ label: type });
  return sheet;
}

/** A SQL dataset's step 2 (columns and preview) for the query. */
async function sqlDataset(page: Page, name: string, connection: string, sql: string) {
  await page.goto('/pentaho/console/datasets/new');
  await page.getByRole('textbox', { name: 'Name', exact: true }).fill(name);
  await page.getByRole('radio', { name: 'SQL query' }).check();
  await page.getByRole('combobox', { name: 'Connection' }).selectOption({ label: connection });
  await page.getByRole('textbox', { name: 'Query' }).fill(sql);
  await page.getByRole('button', { name: 'Preview data' }).click();
}

/** The rows of the columns step's preview table, as text. */
const previewRows = (page: Page) => page.getByRole('region', { name: 'What reports will see' }).getByRole('row');
const columnType = (page: Page, column: string) => page.getByRole('combobox', { name: `Type of ${column}` });

// ---------------------------------------------------------------------------------------------------------------------

const DRUID = /^([^:/]+):(\d+)$/.exec(process.env.LC_DRUID ?? '');

test.describe('Apache Druid connector (CWBA-651)', () => {
  test.skip(!DRUID, 'set LC_DRUID=host:port (a Druid with the kit_types table)');
  test.setTimeout(120_000);
  const name = 'lc-D3-651 druid';

  test.beforeEach(async ({ page }) => {
    test.skip(!(await installed(page, 'druid')), "the Druid connector isn't installed on this server");
    await deleteDatasets(page.request, 'lc-D3-651');
    await deleteConnections(page.request, 'lc-D3-651');
  });
  test.afterEach(async ({ page }) => {
    await deleteDatasets(page.request, 'lc-D3-651');
    await deleteConnections(page.request, 'lc-D3-651');
  });

  test('connects without TLS to localhost, browses kit_types with its types, and SQL filters and limits read through it', { tag: ['@CON-12', '@CWBA-651'] }, async ({ page }) => {
    const sheet = await openConnectionForm(page, name, 'Apache Druid');
    await sheet.getByLabel('Host *').fill(DRUID![1]!);
    await sheet.getByLabel('Port *').fill(DRUID![2]!);
    await sheet.getByText('Advanced settings').click();
    await sheet.getByRole('checkbox', { name: 'TLS (https)' }).uncheck();
    await sheet.getByRole('button', { name: 'Test connection' }).click();
    await expect(sheet.getByRole('status')).toContainText('Connected', { timeout: 60_000 });
    await sheet.getByRole('button', { name: 'Create connection' }).click();
    await expect(page.getByText(`Created connection "${name}"`)).toBeVisible();

    await page.goto('/pentaho/console/datasets/new');
    await page.getByRole('textbox', { name: 'Name', exact: true }).fill('lc-D3-651 kit');
    await page.getByRole('radio', { name: 'Database tables' }).check();
    await page.getByRole('combobox', { name: 'Connection' }).selectOption({ label: name });
    await page.getByRole('checkbox', { name: 'druid.kit_types' }).check({ timeout: 60_000 });
    await page.getByRole('button', { name: 'Preview data' }).click();
    await expect(page.getByRole('list', { name: 'Step 2 of 4' })).toBeVisible({ timeout: 60_000 });
    await expect(columnType(page, '__time')).toHaveValue(/.+/);
    expect(await columnType(page, '__time').locator('option:checked').textContent()).toBe('Date and time');
    expect(await columnType(page, 'id').locator('option:checked').textContent()).toBe('Whole number');
    expect(await columnType(page, 'name').locator('option:checked').textContent()).toBe('Text');
    expect(await columnType(page, 'ratio').locator('option:checked').textContent()).toBe('Decimal');
    // (its "What reports will see" preview fails on Druid: CWBA-1406; the profile reads all three rows)
    await expect(page.getByRole('cell', { name: /^Distribution of id 0% empty · 3 distinct/ })).toBeVisible({ timeout: 60_000 });

    await sqlDataset(page, 'lc-D3-651 filter', name, "SELECT id, name FROM kit_types WHERE __time = TIMESTAMP '2026-12-22 10:15:30'");
    await expect(page.getByRole('list', { name: 'Step 2 of 4' })).toBeVisible({ timeout: 60_000 });
    await expect(page.getByRole('cell', { name: /^Distribution of id 0% empty · 1 distinct · 1 to 1/ })).toBeVisible({ timeout: 60_000 });

    await sqlDataset(page, 'lc-D3-651 limit', name, 'SELECT id, name FROM kit_types ORDER BY __time LIMIT 1');
    await expect(page.getByRole('list', { name: 'Step 2 of 4' })).toBeVisible({ timeout: 60_000 });
    await expect(page.getByRole('cell', { name: /^Distribution of id 0% empty · 1 distinct · 2 to 2/ })).toBeVisible({ timeout: 60_000 });
  });

  test('times are shown as Druid keeps them, in UTC', { tag: ['@CON-12', '@CWBA-651'] }, async ({ page }) => {
    test.fail(true, 'CWBA-1444: __time is shown in the server JVM\'s time zone, not the connection\'s (UTC)');
    const sheet = await openConnectionForm(page, name, 'Apache Druid');
    await sheet.getByLabel('Host *').fill(DRUID![1]!);
    await sheet.getByLabel('Port *').fill(DRUID![2]!);
    await sheet.getByText('Advanced settings').click();
    await sheet.getByRole('checkbox', { name: 'TLS (https)' }).uncheck();
    await sheet.getByRole('button', { name: 'Create connection' }).click();
    await expect(page.getByText(`Created connection "${name}"`)).toBeVisible();
    await sqlDataset(page, 'lc-D3-651 time', name, 'SELECT __time, id FROM kit_types WHERE id = 1');
    await expect(page.getByRole('list', { name: 'Step 2 of 4' })).toBeVisible({ timeout: 60_000 });
    await expect(page.getByRole('cell', { name: /Distribution of __time .*2026-12-22T10:15:30/ })).toBeVisible({ timeout: 10_000 });
  });

  test('a password is never sent without TLS to another host, and a silent host times out', { tag: ['@CON-12', '@CWBA-651'] }, async ({ page }) => {
    const sheet = await openConnectionForm(page, name, 'Apache Druid');
    await sheet.getByLabel('Host *').fill('druid.example.com');
    await sheet.getByLabel('User').fill('kit');
    await sheet.getByLabel('Password').fill('not-a-real-one');
    await sheet.getByText('Advanced settings').click();
    await sheet.getByRole('checkbox', { name: 'TLS (https)' }).uncheck();
    const started = Date.now();
    await sheet.getByRole('button', { name: 'Test connection' }).click();
    // refused before any call: the driver says "with TLS off the password would travel in plain text" (SQLState 28000),
    // which the console words as a refused sign-in (see CWBA-1407)
    await expect(sheet.getByRole('status')).toContainText("Couldn't connect", { timeout: 15_000 });
    expect(Date.now() - started).toBeLessThan(5_000);

    await sheet.getByLabel('Host *').fill(process.env.LC_SILENT_HOST ?? '10.255.255.1');
    await sheet.getByLabel('User').fill('');
    await sheet.getByLabel('Password').fill('');
    const silent = Date.now();
    await sheet.getByRole('button', { name: 'Test connection' }).click();
    await expect(sheet.getByRole('status')).toContainText("didn't answer in time", { timeout: 30_000 });
    expect(Date.now() - silent).toBeLessThan(25_000);
  });
});

// ---------------------------------------------------------------------------------------------------------------------

const REST = process.env.LC_REST_URL && process.env.LC_REST_TOKEN ? { url: process.env.LC_REST_URL, token: process.env.LC_REST_TOKEN } : null;
const CSV = fileURLToPath(new URL('./fixtures/connectors/lc-d3-653-new.csv', import.meta.url));

test.describe('REST and OpenAPI connector (CWBA-653)', () => {
  test.skip(!REST, 'set LC_REST_URL and LC_REST_TOKEN (e2e/fixtures/connectors/lc-rest-api.py)');
  test.setTimeout(150_000);
  const name = 'lc-D3-653 rest';
  const resources = JSON.stringify([
    {
      name: 'items', path: 'items', rows: '$.data', paging: { type: 'page', param: 'page', sizeParam: 'per_page', size: 2 },
      columns: [{ name: 'id', type: 'integer' }, { name: 'name', type: 'string' }, { name: 'price', type: 'decimal' }, { name: 'ok', type: 'boolean' }, { name: 'day', type: 'date' }],
      write: { path: 'items', batch: 1, replace: 'items', upsert: 'items/{key}' },
    },
    { name: 'colors', path: 'colors' },
  ]);
  const api = (path: string) => fetch(`${REST!.url}/${path}`, { headers: { Authorization: `Bearer ${REST!.token}` } }).then((r) => r.json());

  test.beforeEach(async ({ page }) => {
    test.skip(!(await installed(page, 'rest')), "the REST connector isn't installed on this server");
    await deleteDatasets(page.request, 'lc-D3-653');
    await deleteConnections(page.request, 'lc-D3-653');
  });
  test.afterEach(async ({ page }) => {
    await deleteDatasets(page.request, 'lc-D3-653');
    await deleteConnections(page.request, 'lc-D3-653');
  });

  test('a REST API\'s resource is a dataset source across pages, and a dataset writes its rows to it', { tag: ['@CON-13', '@CWBA-653'] }, async ({ page }) => {
    await page.goto('/pentaho/console/connections');
    await page.getByRole('button', { name: 'New connector connection' }).click();
    const d = page.getByRole('dialog', { name: 'New connector connection' });
    await d.getByRole('textbox', { name: 'Name' }).fill(name);
    await d.getByRole('combobox', { name: 'Connector' }).selectOption({ label: 'REST API' });
    await d.getByRole('textbox', { name: 'Base URL *' }).fill(REST!.url);
    await d.getByRole('textbox', { name: 'Resources' }).fill(resources);
    await d.getByRole('textbox', { name: 'Bearer token' }).fill(REST!.token);
    await d.getByRole('button', { name: 'Add a role or user' }).click();
    await d.getByRole('combobox', { name: 'Role or user for share 1' }).selectOption('User');
    await d.getByRole('textbox', { name: 'Name of share 1' }).fill('admin');
    await d.getByRole('checkbox', { name: /^Write for / }).check();
    await d.getByRole('button', { name: 'Test' }).click();
    await expect(d.getByRole('status')).toContainText('Connected.', { timeout: 30_000 });
    await d.getByRole('button', { name: 'Save' }).click();
    await expect(page.getByText(`Saved connector connection "${name}"`)).toBeVisible();

    // read: the rows of several pages (two per page), with the declared types
    await page.goto('/pentaho/console/datasets/new');
    await page.getByRole('textbox', { name: 'Name', exact: true }).fill('lc-D3-653 items');
    await page.getByRole('radio', { name: 'Connector connection' }).check();
    await page.getByRole('combobox', { name: 'Connection' }).selectOption({ label: name });
    await page.getByRole('combobox', { name: 'Table' }).selectOption({ label: 'items' });
    await page.getByRole('button', { name: 'Preview data' }).click();
    await expect(page.getByRole('list', { name: 'Step 2 of 4' })).toBeVisible({ timeout: 60_000 });
    expect(await columnType(page, 'price').locator('option:checked').textContent()).toBe('Decimal');
    expect(await columnType(page, 'ok').locator('option:checked').textContent()).toBe('Yes/no');
    expect(await columnType(page, 'day').locator('option:checked').textContent()).toBe('Date');
    for (const first of ['Zoë', 'Ann', 'Bo']) await expect(previewRows(page).filter({ hasText: first }).first()).toBeVisible();

    // write: a file dataset adds its two rows with POST; REPLACE isn't offered (not one transaction)
    for (const [table, dataset] of [['items', 'lc-D3-653 to items'], ['colors', 'lc-D3-653 to colors']] as const) {
      await page.goto('/pentaho/console/datasets/new');
      await page.getByRole('textbox', { name: 'Name', exact: true }).fill(dataset);
      const [chooser] = await Promise.all([page.waitForEvent('filechooser'), page.getByRole('button', { name: 'CSV, Excel, Parquet or JSON file' }).click()]);
      await chooser.setFiles(CSV);
      await page.getByRole('button', { name: 'Preview data' }).click();
      await expect(page.getByRole('list', { name: 'Step 2 of 4' })).toBeVisible({ timeout: 30_000 });
      await page.getByRole('button', { name: 'Next' }).click();
      await page.getByRole('button', { name: 'Next' }).click();
      const region = page.getByRole('region', { name: 'Write the rows to a connector table' });
      await region.getByRole('checkbox', { name: 'Write the rows to a connector table' }).check();
      await region.getByRole('combobox', { name: 'Connector connection' }).selectOption({ label: name });
      await region.getByRole('textbox', { name: 'Table' }).fill(table);
      await expect(region.getByRole('radio', { name: /^Replace the table's rows/ })).toBeDisabled();
      await page.getByRole('button', { name: 'Publish' }).click();
      await expect(page.getByText('Loaded 2 rows.')).toBeVisible({ timeout: 60_000 });
    }
    await expect.poll(async () => ((await api('items?per_page=100')) as { data: { name: string }[] }).data.map((r) => r.name)).toEqual(expect.arrayContaining(['Écho', 'Fay']));
    // a resource without write settings is refused when written to, and says why
    const list = (await (await call(page.request, 'GET', DATASETS)).json()) as { datasets: { name: string; warning?: { message: string } }[] };
    expect(list.datasets.find((x) => x.name === 'lc-D3-653 to colors')?.warning?.message).toContain("the resource colors can't be written (it has no write settings)");
  });
});

// ---------------------------------------------------------------------------------------------------------------------

const ICEBERG = ['ICEBERG_KEY_ID', 'ICEBERG_SECRET', 'ICEBERG_TABLE', 'ICEBERG_OTHER_TABLE'].every((k) => process.env[k]);

test.describe('DuckDB with S3 and Iceberg through the extension package (CWBA-790)', () => {
  test.skip(!ICEBERG, 'set the ICEBERG_* variables (helix-connectors scripts/iceberg-minio.sh env)');
  test.setTimeout(150_000);
  const E = process.env as Record<string, string>;

  test.beforeEach(async ({ page }) => {
    test.skip(!(await installed(page, 'duckdb')), "the DuckDB connector isn't installed on this server");
    await deleteDatasets(page.request, 'lc-D3-790');
    await deleteConnections(page.request, 'lc-D3-790');
  });
  test.afterEach(async ({ page }) => {
    await deleteDatasets(page.request, 'lc-D3-790');
    await deleteConnections(page.request, 'lc-D3-790');
  });

  async function duckdb(page: Page, name: string, endpoint: string) {
    const sheet = await openConnectionForm(page, name, 'DuckDB');
    await sheet.getByLabel('Database file *').fill('lc-d3-790/lc.duckdb');
    await sheet.getByText('Advanced settings').click();
    await sheet.getByLabel('Extensions').fill('httpfs,iceberg');
    await sheet.getByLabel('S3 prefixes').fill('s3://lake/iceberg/');
    await sheet.getByLabel('S3 endpoint').fill(endpoint);
    await sheet.getByLabel('S3 access key id').fill(E.ICEBERG_KEY_ID!);
    await sheet.getByLabel('S3 secret access key').fill(E.ICEBERG_SECRET!);
    await sheet.getByRole('button', { name: 'Test connection' }).click();
    return sheet;
  }

  test('iceberg_scan reads the table under the connection\'s S3 prefix and nothing outside it', { tag: ['@CON-14', '@CWBA-790'] }, async ({ page }) => {
    const nope = await duckdb(page, 'lc-D3-790 nope', 'not-listed');
    await expect(nope.getByRole('status'), 'an endpoint the administrator didn\'t list').toContainText("Couldn't connect", { timeout: 60_000 });

    const sheet = await duckdb(page, 'lc-D3-790 iceberg', 'minio');
    await expect(sheet.getByRole('status')).toContainText('Connected', { timeout: 60_000 });
    await sheet.getByRole('button', { name: 'Create connection' }).click();
    await expect(page.getByText('Created connection "lc-D3-790 iceberg"')).toBeVisible();

    await sqlDataset(page, 'lc-D3-790 scan', 'lc-D3-790 iceberg', `SELECT id, amount FROM iceberg_scan('${E.ICEBERG_TABLE}') ORDER BY id`);
    await expect(page.getByRole('list', { name: 'Step 2 of 4' })).toBeVisible({ timeout: 60_000 });
    // the "First rows" table (the profile and "What reports will see" fail on DuckDB: CWBA-1406)
    const first = page.getByRole('region', { name: 'First rows' }).getByRole('row');
    await expect(first).toHaveCount(4); // the header and three rows
    for (const [id, amount] of [['1', '10'], ['2', '20'], ['3', '30']]) await expect(first.filter({ hasText: new RegExp(`^${id}\\s*${amount}$`) })).toHaveCount(1);

    await sqlDataset(page, 'lc-D3-790 other', 'lc-D3-790 iceberg', `SELECT id, amount FROM iceberg_scan('${E.ICEBERG_OTHER_TABLE}') ORDER BY id`);
    await expect(page.getByRole('alert')).toContainText('Permission Error', { timeout: 60_000 });
    await expect(page.getByRole('list', { name: 'Step 2 of 4' })).toHaveCount(0);
  });
});

// ---------------------------------------------------------------------------------------------------------------------

const PG = (() => {
  const m = /^([^:/]+):(\d+)\/(.+)$/.exec(process.env.LC_PG ?? '');
  return m && process.env.LC_PG_USER ? { host: m[1]!, port: m[2]!, database: m[3]!, user: process.env.LC_PG_USER, password: process.env.LC_PG_PASSWORD ?? '' } : null;
})();
const xmlText = (s: string) => s.replaceAll('&', '&amp;').replaceAll('<', '&lt;').replaceAll('>', '&gt;');

/** A transformation with a connection defined in the file (not a server connection) of the given Kettle type. */
function inFileTransformation(type: 'POSTGRESQL' | 'MYSQL', connection: string, bulk = false) {
  const template = readFileSync(new URL('./fixtures/pipelines/998-in-file-connection.ktr', import.meta.url), 'utf8');
  const xml = template
    .replaceAll('lc-D3-998 in file', xmlText(connection))
    .replaceAll('@TYPE@', type).replaceAll('@HOST@', xmlText(PG!.host)).replaceAll('@PORT@', PG!.port).replaceAll('@DB@', xmlText(PG!.database))
    .replaceAll('@USER@', xmlText(PG!.user)).replaceAll('@PASSWORD@', xmlText(PG!.password));
  return bulk ? xml : xml.replace(/<step>\s*<name>Load<\/name>[\s\S]*?<\/step>/, '').replace(/<hop><from>Rows<\/from><to>Load<\/to><enabled>Y<\/enabled><\/hop>/, '');
}

test.describe('Kettle in the server: built-in types through connector plugins (CWBA-998)', () => {
  test.skip(!PG, 'set LC_PG, LC_PG_USER and LC_PG_PASSWORD (a throwaway PostgreSQL without TLS)');
  test.setTimeout(150_000);
  const folder = '/public/datasets/transformations';
  const saved: string[] = [];

  test.beforeEach(async ({ page }) => {
    test.skip(!(await installed(page, 'postgresql')), "the PostgreSQL connector isn't installed on this server");
    const steps = await page.request.get(`${SP}/catalog/steps`, { headers: { Accept: 'application/json' } });
    test.skip(!steps.ok(), 'Needs the Studio Pipelines plugin (to save the transformations and ask for their fields).');
    await deleteDatasets(page.request, 'lc-D3-998');
  });
  test.afterEach(async ({ page, server }) => {
    await deleteDatasets(page.request, 'lc-D3-998');
    for (const path of saved.splice(0)) await server.deleteFile(path);
  });
  // Saving a transformation also keeps its connection as a server connection. Each test uses its own connection name,
  // and they are removed only at the end: after a connection is deleted, saving one of the same name fails until a
  // restart (CWBA-1447).
  test.afterAll(async ({ playwright, baseURL }) => {
    const request = await playwright.request.newContext({ baseURL, storageState: 'e2e/.auth/session.json' });
    try {
      await deleteConnections(request, 'lc-D3-998');
    } finally {
      await request.dispose();
    }
  });
  const stamp = Date.now().toString(36);

  async function save(page: Page, file: string, xml: string) {
    await call(page.request, 'PUT', `/pentaho/api/repo/dirs/${encodeURIComponent(folder.replaceAll('/', ':'))}`);
    const path = `${folder}/${file}`;
    const r = await call(page.request, 'PUT', `${SP}/files/content`, { path, xml, revision: null, overwrite: true });
    expect(r.ok(), await r.text()).toBe(true);
    saved.push(path);
    return path;
  }

  async function pipelineDataset(page: Page, name: string, path: string, step: string) {
    await page.goto('/pentaho/console/datasets/new');
    await page.getByRole('textbox', { name: 'Name', exact: true }).fill(name);
    await page.getByRole('radio', { name: 'Pipeline (transformation)' }).check();
    await page.getByRole('textbox', { name: 'Transformation' }).fill(path);
    await page.getByRole('textbox', { name: 'Transformation' }).blur();
    await page.getByRole('combobox', { name: 'Step' }).selectOption({ label: step }, { timeout: 30_000 });
    await page.getByRole('button', { name: 'Preview data' }).click();
  }

  test('a PostgreSQL connection defined in a transformation reads through the connector, in Check and in a load', { tag: ['@CON-15', '@CWBA-998'] }, async ({ page }) => {
    const xml = inFileTransformation('POSTGRESQL', `lc-D3-998 pg ${stamp}`);
    const fields = await call(page.request, 'POST', `${SP}/design/fields`, { xml, step: 'Rows', which: 'output' });
    expect(fields.ok(), await fields.text()).toBe(true);
    expect(((await fields.json()) as { fields: { name: string }[] }).fields.map((f) => f.name)).toEqual(['id', 'name', 'amount']);
    const check = await (await call(page.request, 'POST', `${SP}/design/check`, { xml })).text();
    expect(check).toContain('Connection to database OK');

    const path = await save(page, 'lc-D3-998-pg.ktr', xml);
    await pipelineDataset(page, 'lc-D3-998 pg', path, 'Rows');
    await expect(page.getByRole('list', { name: 'Step 2 of 4' })).toBeVisible({ timeout: 60_000 });
    await expect(page.getByRole('region', { name: 'What reports will see' }).getByRole('row').filter({ hasText: 'Zoë' })).toBeVisible();
  });

  test('a MySQL connection without the mysql connector names the connector to install', { tag: ['@CON-15', '@CWBA-998'] }, async ({ page }) => {
    test.skip(await installed(page, 'mysql'), 'the mysql connector is installed here');
    const xml = inFileTransformation('MYSQL', `lc-D3-998 mysql ${stamp}`);
    const check = await (await call(page.request, 'POST', `${SP}/design/check`, { xml })).text();
    expect(check).toContain('which the connector mysql replaces on this server; install it (Administration > Plugins)');
    const path = await save(page, 'lc-D3-998-mysql.ktr', xml);
    await pipelineDataset(page, 'lc-D3-998 mysql', path, 'Rows');
    await expect(page.getByRole('alert')).toContainText('which the connector mysql replaces on this server; install it', { timeout: 60_000 });
  });

  test('the PostgreSQL bulk loader still loads through the connector', { tag: ['@CON-15', '@CWBA-998'] }, async ({ page }) => {
    test.fail(true, 'CWBA-1446: PGBulkLoader casts to the platform\'s org.postgresql.PGConnection: ClassCastException');
    const path = await save(page, 'lc-D3-998-bulk.ktr', inFileTransformation('POSTGRESQL', `lc-D3-998 bulk ${stamp}`, true));
    await pipelineDataset(page, 'lc-D3-998 bulk', path, 'Load');
    await expect(page.getByRole('list', { name: 'Step 2 of 4' })).toBeVisible({ timeout: 60_000 });
  });
});
