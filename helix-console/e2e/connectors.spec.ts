/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { expect, type Locator, type Page } from '@playwright/test';
import { csrfHeaders, test } from './support';


/** With LC_EVIDENCE set (a folder), saves a screenshot as <folder>/<ticket>/<name>.png: the live check's evidence. */
async function evidence(page: Page, ticket: string, name: string) {
  if (!process.env.LC_EVIDENCE) return;
  await page.screenshot({ path: `${process.env.LC_EVIDENCE}/${ticket}/${name}.png`, fullPage: true });
}

/*
 * Database connections through connector plugins (epic CWBA-616), checked on a running server (live check of
 * 2026-12-31, group D). The databases are throwaway containers the person running the tests starts; a test whose
 * database isn't named in the environment is skipped:
 *
 *   LC_PG=host:port/db  LC_PG_USER=...  LC_PG_PASSWORD=...     PostgreSQL 12+          (CWBA-971, CWBA-1245)
 *   LC_CRDB=host:port/db  LC_CRDB_USER=root                     CockroachDB 26.2.10-12, insecure (CWBA-1244, 1245, 1256)
 *
 * Everything a test makes is named "lc-D-<ticket> ..." and removed afterwards, also when the test fails.
 */

const DA = '/pentaho/plugin/data-access/api';
const CONNECTIONS = `${DA}/datasource/jdbc/connection`;

interface Db { host: string; port: string; database: string; user: string; password: string }
const db = (prefix: string): Db | null => {
  const address = process.env[prefix];
  if (!address) return null;
  const m = /^([^:/]+):(\d+)\/(.+)$/.exec(address);
  if (!m) throw new Error(`${prefix} must look like host:port/database`);
  return { host: m[1]!, port: m[2]!, database: m[3]!, user: process.env[`${prefix}_USER`] ?? '', password: process.env[`${prefix}_PASSWORD`] ?? '' };
};
const PG = db('LC_PG');
const CRDB = db('LC_CRDB');

/** Opens New database connection, fills a connector form (Host, Port, Database, User, Password) and creates it. */
export async function createConnectorConnection(page: Page, name: string, type: string, d: Db) {
  await page.goto('/pentaho/console/connections');
  await page.getByRole('button', { name: 'New database connection' }).click();
  const sheet = page.getByRole('dialog', { name: 'New database connection' });
  await sheet.getByLabel('Connection name').fill(name);
  await sheet.getByLabel('Database type').selectOption({ label: type });
  await sheet.getByLabel('Host *').fill(d.host);
  await sheet.getByLabel('Port *').fill(d.port);
  await sheet.getByLabel('Database *').fill(d.database);
  await sheet.getByLabel('User *').fill(d.user);
  if (d.password) await sheet.getByLabel('Password').fill(d.password);
  // the test databases have no TLS; the PostgreSQL form asks for it by default
  await sheet.getByText('Advanced settings').click();
  await sheet.getByLabel('TLS', { exact: true }).selectOption('disable');
  await sheet.getByRole('button', { name: 'Test connection' }).click();
  await expect(sheet.getByRole('status')).toContainText('Connected', { timeout: 30_000 });
  await sheet.getByRole('button', { name: 'Create connection' }).click();
  await expect(page.getByText(`Created connection "${name}"`)).toBeVisible();
  return sheet;
}

/** Whether a connector plugin serving this connector id is installed: a fresh CI server has none. */
async function connectorInstalled(page: Page, id: string): Promise<boolean> {
  const got = await page.request.get('/pentaho/api/connectors/v1/installed', { headers: { Accept: 'application/json' } });
  if (!got.ok()) return false;
  return ((await got.json()) as { connectors?: { id: string }[] }).connectors?.some((c) => c.id === id) ?? false;
}

const connectionRow = (page: Page, name: string): Locator =>
  page.getByRole('list', { name: 'Databases and models' }).getByRole('listitem').filter({ hasText: name });

test.describe('New database connection', () => {
  test('lists each database once; PostgreSQL offers the built-in driver as a choice', { tag: ['@CON-07', '@CWBA-1037'] }, async ({ page }) => {
    await page.goto('/pentaho/console/connections');
    await page.getByRole('button', { name: 'New database connection' }).click();
    const sheet = page.getByRole('dialog', { name: 'New database connection' });
    const type = sheet.getByLabel('Database type');
    test.skip(!(await connectorInstalled(page, 'postgresql')), "the PostgreSQL connector isn't installed on this server");
    // the connector types arrive after the built-in ones
    await expect(type.locator('optgroup[label="Connector plugins"] option').first()).toBeAttached();
    const labels = (await type.locator('option').allTextContents()).map((l) => l.replace(/ \(driver needed\)$/, '').trim());
    const once = (name: string) => labels.filter((l) => l === name).length;
    expect(once('PostgreSQL'), labels.join(', ')).toBe(1);
    // Snowflake is listed once when its connector is installed, and not at all without it
    expect(once('Snowflake')).toBeLessThanOrEqual(1);
    expect(new Set(labels).size, 'no name twice').toBe(labels.length);
    // AlloyDB and CockroachDB stay apart from PostgreSQL
    if (labels.includes('CockroachDB')) expect(labels).not.toContain('PostgreSQL (CockroachDB)');

    await type.selectOption({ label: 'PostgreSQL' });
    const builtIn = sheet.getByRole('checkbox', { name: /Use the server's built-in driver/ });
    await expect(builtIn).not.toBeChecked();
    await expect(sheet.getByLabel('Host *'), 'the connector form').toBeVisible();
    await evidence(page, 'CWBA-1037', 'postgresql-once-connector-default');
    await builtIn.check();
    await expect(sheet.getByLabel('Server (host name)'), 'the built-in form').toBeVisible();
  });
});

test.describe('Testing a saved connection (CWBA-971)', () => {
  test.skip(!PG, 'set LC_PG, LC_PG_USER and LC_PG_PASSWORD');
  const name = 'lc-D-971 saved postgres';

  test('Test uses the stored password; PUT …/connection/test with another connection saves nothing (400); a saved connection tests by name', { tag: ['@CON-03', '@CWBA-971', '@CWBA-1441'] }, async ({ page, server, request }) => {
    await server.deleteConnection(name);
    try {
      await createConnectorConnection(page, name, 'PostgreSQL', PG!);
      await page.reload();
      await connectionRow(page, name).getByRole('button', { name: `Edit ${name}` }).click();
      const edit = page.getByRole('dialog', { name: `Edit "${name}"` });
      await expect(edit.getByLabel('Password')).toHaveValue('');
      await edit.getByRole('button', { name: 'Test connection' }).click();
      await expect(edit.getByRole('status'), 'the stored password is used').toContainText('Connected', { timeout: 30_000 });
      await evidence(page, 'CWBA-971', 'saved-connection-test-uses-stored-password');
      await page.keyboard.press('Escape');

      // The report's address: PUT …/jdbc/connection/test saves the connection named test; it is not a test. A body of
      // another connection (the saved one, or a new name) is refused with 400 and nothing is saved (CWBA-1441).
      const saved = await request.get(`${CONNECTIONS}/${encodeURIComponent(name)}`, { headers: { Accept: 'application/json' } });
      expect(saved.ok()).toBe(true);
      const target = `${CONNECTIONS}/test`;
      const probe = 'lc-1441 probe not saved';
      for (const body of [await saved.json(), { ...(await saved.json()), name: probe, password: 'x' }]) {
        const answer = await request.put(target, { data: body, headers: { ...(await csrfHeaders(request, target)), Accept: 'application/json' } });
        expect(answer.status()).toBe(400);
        expect(answer.headers()['content-type'] ?? '').not.toContain('text/html');
        expect(await answer.text()).toContain('/plugin/data-access/api/v2/connections/test');
      }
      const list = await (await request.get(CONNECTIONS, { headers: { Accept: 'application/json' } })).text();
      expect(list).not.toContain('"test"');
      expect(list).not.toContain(probe);

      // CWBA-1441: a saved connection tests by name, with its stored password, and nothing changes
      const byName = `${DA}/v2/connections/${encodeURIComponent(name)}/test`;
      const tested = await request.post(byName, { headers: { ...(await csrfHeaders(request, byName)), Accept: 'application/json' } });
      expect(tested.status()).toBe(200);
      expect(await tested.json()).toEqual({ connected: true });
    } finally {
      await server.deleteConnection(name);
    }
  });
});

const DATASETS = `${DA}/v2/datasets`;

/** Deletes every dataset (drafts included) with this name. */
async function deleteDatasetsNamed(page: Page, name: string) {
  const request = page.request;
  const list = (await (await request.get(DATASETS, { headers: { Accept: 'application/json' } })).json()) as { datasets: { id: string; name: string }[] };
  for (const { id } of list.datasets.filter((d) => d.name === name)) {
    const got = await request.get(`${DATASETS}/${encodeURIComponent(id)}`, { headers: { Accept: 'application/json' } });
    if (got.status() === 404) continue;
    const target = `${DATASETS}/${encodeURIComponent(id)}?confirm=true`;
    const r = await request.delete(target, { headers: { Accept: 'application/json', 'If-Match': got.headers()['etag'] ?? '', ...(await csrfHeaders(request, target)) } });
    expect(r.ok(), `delete dataset ${name}: ${r.status()}`).toBe(true);
  }
}

/** Step 1 of New dataset: name, source kind and connection. */
async function newDataset(page: Page, name: string, kind: 'SQL query' | 'Database tables', connection: string) {
  await page.goto('/pentaho/console/datasets/new');
  await page.getByRole('textbox', { name: 'Name', exact: true }).fill(name);
  await page.getByRole('radio', { name: kind }).check();
  await page.getByRole('combobox', { name: 'Connection' }).selectOption({ label: connection });
}

const preview = (page: Page) => page.getByRole('region', { name: 'What reports will see' });

/** Saves a connector connection through the legacy connection API (the same call the console's form makes). */
async function putConnection(page: Page, body: Record<string, unknown>) {
  const target = `${CONNECTIONS}/${encodeURIComponent(String(body.name))}`;
  const r = await page.request.put(target, { data: body, headers: { ...(await csrfHeaders(page.request, target)), 'Content-Type': 'application/json' } });
  expect(r.ok(), `save connection ${String(body.name)}: ${r.status()}`).toBe(true);
}
const connectorConnection = (name: string, shortName: string, label: string, d: Db, attributes: Record<string, string> = {}) => ({
  name, databaseType: { name: label, shortName }, accessType: 'NATIVE', hostname: d.host, databasePort: d.port, databaseName: d.database,
  username: d.user, password: d.password, attributes: { sslmode: 'disable', ...attributes }, extraOptions: {}, connectionPoolingProperties: {},
});

test.describe('CockroachDB through the PostgreSQL connector', () => {
  test.skip(!CRDB, 'set LC_CRDB (a CockroachDB 26.2.10-26.2.12, insecure) and LC_CRDB_USER');
  const name = 'lc-D-1244 crdb';

  test.beforeEach(async ({ page, server }) => {
    await server.deleteConnection(name);
    await putConnection(page, connectorConnection(name, 'CONNECTOR_COCKROACHDB', 'CockroachDB', CRDB!));
  });
  test.afterEach(async ({ page, server }) => {
    for (const d of ['lc-D-1244 tables', 'lc-D-1245 sql']) await deleteDatasetsNamed(page, d);
    await server.deleteConnection(name);
  });

  test('Database tables lists tables and columns, and a table samples with no driver option set', { tag: ['@DS-10', '@CWBA-1244', '@CWBA-1256'] }, async ({ page }) => {
    test.setTimeout(120_000);
    await newDataset(page, 'lc-D-1244 tables', 'Database tables', name);
    // CWBA-1244: pgjdbc 42.7.15 writes OPERATOR(pg_catalog.~~), which CockroachDB 26.2.10-12 can't parse
    await page.getByRole('searchbox', { name: 'Filter tables' }).fill('lcd_orders');
    await page.getByRole('checkbox', { name: /lcd_orders/ }).first().check();
    await page.getByRole('button', { name: 'Preview data' }).click();
    // CWBA-1256: the sample reads column metadata while its cursor is open ("multiple active portals")
    await expect(page.getByRole('list', { name: 'Step 2 of 4' })).toBeVisible({ timeout: 60_000 });
    await expect(page.getByRole('cell', { name: /^Distribution of region / })).toContainText('4 distinct');
    await expect(page.getByText(/multiple active portals|syntax error/)).toHaveCount(0);
    await evidence(page, 'CWBA-1256', 'crdb-table-sample');
  });

  test('a SQL dataset ending in ORDER BY, a semicolon and a comment previews as reports will see it', { tag: ['@DS-11', '@CWBA-1245'] }, async ({ page }) => {
    test.setTimeout(120_000);
    await newDataset(page, 'lc-D-1245 sql', 'SQL query', name);
    await page.getByRole('textbox', { name: 'Query' }).fill('SELECT region, count(*) AS orders, round(avg(amount), 2) AS avg_amount\nFROM lcd_orders\nGROUP BY region ORDER BY avg_amount DESC; -- dearest first');
    await page.getByRole('button', { name: 'Preview data' }).click();
    await expect(page.getByRole('list', { name: 'Step 2 of 4' })).toBeVisible({ timeout: 60_000 });
    await expect(preview(page)).toContainText('Updated in', { timeout: 30_000 });
    await expect(preview(page)).toContainText('East');
    await expect(preview(page)).not.toContainText('syntax error');
    await page.getByRole('button', { name: 'Next', exact: true }).click();
    await expect(preview(page)).toContainText('Overall total', { timeout: 30_000 });
    await expect(preview(page)).toContainText('82.88');
    await evidence(page, 'CWBA-1245', 'crdb-order-by-semicolon-comment-preview');
  });
});

test.describe('PostgreSQL', () => {
  test.skip(!PG, 'set LC_PG, LC_PG_USER and LC_PG_PASSWORD');
  const name = 'lc-D-1245 pg';
  test.afterEach(async ({ page, server }) => {
    await deleteDatasetsNamed(page, 'lc-D-1245 pg sql');
    await server.deleteConnection(name);
  });

  test('a SQL dataset ending in a semicolon previews as reports will see it', { tag: ['@DS-11', '@CWBA-1245'] }, async ({ page, server }) => {
    await server.deleteConnection(name);
    await putConnection(page, connectorConnection(name, 'CONNECTOR_POSTGRESQL', 'PostgreSQL', PG!));
    await newDataset(page, 'lc-D-1245 pg sql', 'SQL query', name);
    await page.getByRole('textbox', { name: 'Query' }).fill('SELECT product, sum(amount) AS total FROM lcd_orders GROUP BY product ORDER BY total DESC;');
    await page.getByRole('button', { name: 'Preview data' }).click();
    await expect(preview(page)).toContainText('Widget', { timeout: 60_000 });
    await expect(preview(page)).not.toContainText('syntax error');
  });
});

test.describe('Connections made before connectors (CWBA-999, CWBA-1054)', () => {
  const name = 'lc-D-1054 monetdb';
  test.afterEach(async ({ page, server }) => {
    await deleteDatasetsNamed(page, 'lc-D-1054 no driver');
    await server.deleteConnection(name);
  });

  test('a connection whose driver is missing keeps its settings, and Datasets says the driver is missing', { tag: ['@DS-12', '@CWBA-1054', '@CWBA-999'] }, async ({ page, server }) => {
    // MonetDB has no connector and its driver left the server in Helix 1.1
    await server.deleteConnection(name);
    await putConnection(page, {
      name, databaseType: { name: 'MonetDB', shortName: 'MONETDB' }, accessType: 'NATIVE', hostname: '127.0.0.1', databasePort: '1',
      databaseName: 'lc', username: 'lc', password: 'not-used', attributes: {}, extraOptions: {}, connectionPoolingProperties: {},
    });
    const saved = await page.request.get(`${CONNECTIONS}/${encodeURIComponent(name)}`, { headers: { Accept: 'application/json' } });
    expect(((await saved.json()) as { databaseName: string }).databaseName, 'settings kept').toBe('lc');

    await newDataset(page, 'lc-D-1054 no driver', 'SQL query', name);
    await page.getByRole('textbox', { name: 'Query' }).fill('SELECT 1 AS one');
    await page.getByRole('button', { name: 'Preview data' }).click();
    const message = page.getByText(/driver isn't installed/).first();
    await expect(message).toBeVisible({ timeout: 30_000 });
    await expect(message).toContainText(name);
    await expect(page.getByText(/No connection named|names no connection/)).toHaveCount(0);
    await evidence(page, 'CWBA-1054', 'dataset-says-driver-missing');
  });

  test('Connections lists the connections the upgrade couldn\'t move, and why', { tag: ['@CON-08', '@CWBA-999'] }, async ({ page }) => {
    const report = await page.request.get('/pentaho/api/connectors/v1/upgrade-report', { headers: { Accept: 'application/json' } });
    expect(report.ok()).toBe(true);
    const { connections } = (await report.json()) as { connections: { name: string; type: string; result: string }[] };
    await page.goto('/pentaho/console/connections');
    if (connections.length === 0) {
      await expect(page.getByRole('heading', { name: 'Connections made before connectors' })).toHaveCount(0);
      return;
    }
    await expect(page.getByRole('heading', { name: 'Connections made before connectors' })).toBeVisible();
    await evidence(page, 'CWBA-999', 'connections-made-before-connectors');
    for (const c of connections.filter((x) => x.result === 'no-connector')) {
      await expect(page.getByText(`no connector replaces ${c.type} yet`).first()).toBeVisible();
    }
  });
});

test.describe('File databases in the server\'s own folder (CWBA-1342, CWBA-1005)', () => {
  for (const [type, ticket, file] of [['SQLite', 'CWBA-1005', 'lc-d-1005/lc.db'], ['DuckDB', 'CWBA-1342', 'lc-d-1342/lc.duckdb']] as const) {
    test(`${type}: a connection works with no folder setting, a path out of the folder is refused, and a SQL dataset reads it`, { tag: ['@CON-09', `@${ticket}`, '@CWBA-1342'] }, async ({ page, server }) => {
      test.skip(!(await connectorInstalled(page, type.toLowerCase())), `the ${type} connector isn't installed on this server`);
      // the live check of 2026-12-31 found that a SQL dataset on SQLite fails (sqlite-jdbc refuses setReadOnly on an open connection)
      test.fail(type === 'SQLite', 'SQLite SQL datasets fail: "Cannot change read-only flag after establishing a connection" (CWBA-1405)');
      test.setTimeout(120_000);
      const name = `lc-D-${ticket.slice(5)} ${type.toLowerCase()}`;
      await server.deleteConnection(name);
      try {
        await page.goto('/pentaho/console/connections');
        await page.getByRole('button', { name: 'New database connection' }).click();
        const sheet = page.getByRole('dialog', { name: 'New database connection' });
        await sheet.getByLabel('Connection name').fill(name);
        await sheet.getByLabel('Database type').selectOption({ label: type });
        // the help names the server's folder, not an environment variable
        await expect(sheet).toContainText(`A path inside the server's ${type} folder`);
        await expect(sheet).not.toContainText('HELIX_');
        const status = sheet.getByRole('status');
        await sheet.getByLabel('Database file *').fill(`../${file.replace('/', '-')}`);
        await sheet.getByRole('button', { name: 'Test connection' }).click();
        await expect(status).toContainText("Couldn't connect", { timeout: 30_000 });
        await expect(status).not.toContainText('/pentaho-solutions');
        await evidence(page, ticket, `${type.toLowerCase()}-outside-folder-refused`);
        await sheet.getByLabel('Database file *').fill(file);
        await sheet.getByRole('button', { name: 'Test connection' }).click();
        await expect(status).toContainText('Connected', { timeout: 30_000 });
        await sheet.getByRole('button', { name: 'Create connection' }).click();
        await expect(page.getByText(`Created connection "${name}"`)).toBeVisible();

        await newDataset(page, `${name} sql`, 'SQL query', name);
        await page.getByRole('textbox', { name: 'Query' }).fill("SELECT 42 AS answer, 'lc' AS label");
        await page.getByRole('button', { name: 'Preview data' }).click();
        await expect(page.getByRole('list', { name: 'Step 2 of 4' })).toBeVisible({ timeout: 30_000 });
        await evidence(page, ticket, `${type.toLowerCase()}-sql-dataset`);
        await expect(page.getByRole('cell', { name: /^Distribution of answer / })).toBeVisible();
      } finally {
        await deleteDatasetsNamed(page, `${name} sql`);
        await server.deleteConnection(name);
      }
    });
  }

  test('DuckDB: What reports will see previews a DuckDB dataset', { tag: ['@CON-09', '@CWBA-1342'] }, async ({ page, server }) => {
    test.skip(!(await connectorInstalled(page, 'duckdb')), "the DuckDB connector isn't installed on this server");
    test.fail(true, 'the report query is written SELECT DISTINCT TOP 51, which DuckDB refuses (CWBA-1406)');
    const name = 'lc-D-1342 duckdb report';
    await server.deleteConnection(name);
    try {
      await putConnection(page, {
        name, databaseType: { name: 'DuckDB', shortName: 'CONNECTOR_DUCKDB' }, accessType: 'NATIVE', hostname: 'localhost', databasePort: '0', databaseName: '',
        username: '', password: '', attributes: { file: 'lc-d-1342/lc.duckdb', access_mode: 'automatic' }, extraOptions: {}, connectionPoolingProperties: {},
      });
      await newDataset(page, `${name} sql`, 'SQL query', name);
      await page.getByRole('textbox', { name: 'Query' }).fill('SELECT 42 AS answer');
      await page.getByRole('button', { name: 'Preview data' }).click();
      await expect(preview(page)).toContainText('42', { timeout: 30_000 });
      await expect(preview(page)).not.toContainText('preview query failed');
    } finally {
      await deleteDatasetsNamed(page, `${name} sql`);
      await server.deleteConnection(name);
    }
  });
});

test.describe('Connector forms', () => {
  // CWBA-1061: the descriptor's server-choice field (helix.duckdb.s3Endpoints) should be a list of the server's names
  test('DuckDB\'s S3 endpoint is a choice from the names the administrator lists', { tag: ['@CON-10', '@CWBA-1061'] }, async ({ page }) => {
    test.fail(true, 'CWBA-1061 live check: the New database connection form shows a free text box (CWBA-1404)');
    const installed = await page.request.get('/pentaho/api/connectors/v1/installed', { headers: { Accept: 'application/json' } });
    type Property = { name: string; type: string; values: string[] };
    const duckdb = ((await installed.json()) as { connectors: { id: string; properties: Property[] }[] }).connectors.find((c) => c.id === 'duckdb');
    test.skip(!duckdb, 'the DuckDB connector isn\'t installed');
    const endpoint = duckdb!.properties.find((p) => p.name === 's3_endpoint')!;
    expect(endpoint.type).toBe('server-choice');
    await page.goto('/pentaho/console/connections');
    await page.getByRole('button', { name: 'New database connection' }).click();
    const sheet = page.getByRole('dialog', { name: 'New database connection' });
    await sheet.getByLabel('Database type').selectOption({ label: 'DuckDB' });
    await sheet.getByText('Advanced settings').click();
    await sheet.getByLabel('S3 endpoint').scrollIntoViewIfNeeded();
    await evidence(page, 'CWBA-1061', 's3-endpoint-field');
    const field = sheet.getByRole('combobox', { name: 'S3 endpoint' });
    await expect(field).toBeVisible({ timeout: 5_000 });
    for (const v of endpoint.values) await expect(field.locator('option', { hasText: v })).toHaveCount(1);
  });
});

test.describe('OpenSearch (CWBA-1265)', () => {
  /*
   * LC_OS=host:port of an OpenSearch behind a front that requires Basic sign-in and logs each request (the live check
   * used scripts/auth-proxy.py), LC_OS_USER / LC_OS_PASSWORD (with non-ASCII letters), and LC_OS_LOG: the front's log
   * (one JSON line per request: {auth: "none" | "basic", ok}). The index lcd_orders holds 6 documents.
   */
  const OS = process.env.LC_OS ? db('LC_OS') ?? null : null;
  test.skip(!process.env.LC_OS || !process.env.LC_OS_LOG, 'set LC_OS=host:port/-, LC_OS_USER, LC_OS_PASSWORD and LC_OS_LOG');
  const name = 'lc-D-1265 opensearch';

  test('every request carries the credentials, also with a non-ASCII password over plain http', { tag: ['@CON-11', '@CWBA-1265'] }, async ({ page, server }) => {
    test.setTimeout(150_000);
    const { readFileSync, writeFileSync } = await import('node:fs');
    writeFileSync(process.env.LC_OS_LOG!, '');
    await server.deleteConnection(name);
    try {
      await page.goto('/pentaho/console/connections');
      await page.getByRole('button', { name: 'New database connection' }).click();
      const sheet = page.getByRole('dialog', { name: 'New database connection' });
      await sheet.getByLabel('Connection name').fill(name);
      await sheet.getByLabel('Database type').selectOption({ label: 'OpenSearch' });
      await sheet.getByLabel('Host *').fill(OS!.host);
      await sheet.getByLabel('Port *').fill(OS!.port);
      await sheet.getByLabel('User', { exact: true }).fill(OS!.user);
      await sheet.getByLabel('Password').fill(OS!.password);
      await sheet.getByText('Advanced settings').click();
      await sheet.getByRole('checkbox', { name: 'TLS (https)' }).uncheck();
      await sheet.getByRole('button', { name: 'Test connection' }).click();
      await expect(sheet.getByRole('status')).toContainText('Connected', { timeout: 30_000 });
      await sheet.getByRole('button', { name: 'Create connection' }).click();
      await expect(page.getByText(`Created connection "${name}"`)).toBeVisible();

      for (let run = 0; run < 3; run++) {
        await newDataset(page, `${name} sql`, 'SQL query', name);
        await page.getByRole('textbox', { name: 'Query' }).fill('SELECT order_id, region, amount, note FROM lcd_orders');
        await page.getByRole('button', { name: 'Preview data' }).click();
        await expect(preview(page)).toContainText('Zürich Ünïcode', { timeout: 60_000 });
        if (run === 2) await evidence(page, 'CWBA-1265', 'opensearch-preview-non-ascii');
      }
      const requests = readFileSync(process.env.LC_OS_LOG!, 'utf8').trim().split('\n').filter(Boolean).map((l) => JSON.parse(l) as { auth: string; ok: boolean });
      expect(requests.length).toBeGreaterThan(3);
      expect(requests.filter((r) => r.auth === 'none'), 'requests without credentials').toEqual([]);
      expect(requests.filter((r) => !r.ok), 'refused sign-ins').toEqual([]);
    } finally {
      await deleteDatasetsNamed(page, `${name} sql`);
      await server.deleteConnection(name);
    }
  });
});
