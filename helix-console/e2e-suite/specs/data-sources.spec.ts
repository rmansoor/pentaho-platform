import { writeFileSync, mkdtempSync, rmSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import type { Locator, Page } from '@playwright/test';
import { csrfHeaders } from '../../e2e/support';
import { expect, test } from '../support/fixtures';
import type { AdminApi } from '../support/admin-api';

/*
 * CWBA-978: data sources and Datasets on a real server.
 *
 * - Datasets from an uploaded CSV file: profile, calculated column, publish, certify, and the certification withdrawn
 *   by a change. The file's rows go to the Datasets connection (their own database), not the server's.
 * - JDBC connections and datasets on PostgreSQL: a throwaway container (harness/postgres.sh), given by E2E_PG_HOST,
 *   E2E_PG_PORT, E2E_PG_DB, E2E_PG_USER and E2E_PG_PASSWORD. Without them those tests skip.
 * The old suite's e2e/studio-data.spec.ts already covers the sample data sources and the HSQLDB connection dialog
 * (DS-01/03, CON-01..04); they are not repeated here.
 */

const API = '/pentaho/plugin/data-access/api/v2/datasets';
const PG = {
  host: process.env.E2E_PG_HOST, port: process.env.E2E_PG_PORT, db: process.env.E2E_PG_DB,
  user: process.env.E2E_PG_USER, password: process.env.E2E_PG_PASSWORD,
};
const hasPg = !!(PG.host && PG.port && PG.db && PG.user && PG.password);

const CSV = 'region,product,units,amount\nNorth,Lamp,3,30.50\nNorth,Chair,2,120.00\nSouth,Lamp,5,51.25\nSouth,Table,1,300.00\nWest,Chair,4,240.00\n';

/** Deletes a dataset (and its published data source) if it exists. */
async function deleteDataset(admin: AdminApi, id: string) {
  const got = await admin.request.get(`${API}/${encodeURIComponent(id)}`, { headers: { Accept: 'application/json' } });
  if (got.status() === 404) return;
  const etag = got.headers()['etag'] ?? '';
  const target = `${API}/${encodeURIComponent(id)}?confirm=true`;
  const r = await admin.request.delete(target, { headers: { Accept: 'application/json', 'If-Match': etag, ...(await csrfHeaders(admin.request, target)) } });
  expect(r.ok(), `delete dataset ${id}: ${r.status()}`).toBe(true);
}

async function definition(admin: AdminApi, id: string) {
  const r = await admin.request.get(`${API}/${encodeURIComponent(id)}`, { headers: { Accept: 'application/json' } });
  expect(r.ok(), `dataset ${id}: ${r.status()}`).toBe(true);
  return (await r.json()) as { source: { type: string; connection?: string }; columns: { name: string; label?: string; expression?: string }[] };
}

const datasetRow = (page: Page, name: string) => page.getByRole('list', { name: 'Datasets' }).getByRole('listitem').filter({ hasText: name });

/** Steps 2 to 4 of the dataset editor: Next, Next, Publish; waits for the loaded message. */
async function publish(page: Page) {
  await page.getByRole('button', { name: 'Next', exact: true }).click();
  await expect(page.getByRole('list', { name: 'Step 3 of 4' })).toBeVisible();
  await page.getByRole('button', { name: 'Next', exact: true }).click();
  await expect(page.getByRole('heading', { name: 'Ready to publish' })).toBeVisible();
  await page.getByRole('button', { name: 'Publish', exact: true }).click();
  const done = page.getByRole('main').getByRole('status').filter({ hasText: 'Published as' });
  await expect(done).toBeVisible({ timeout: 120_000 });
  return done;
}

/** The "What reports will see" table's rows, as cell texts. */
async function preview(page: Page): Promise<string[][]> {
  const table = page.getByRole('region', { name: 'What reports will see' }).getByRole('table');
  await expect(table).toBeVisible({ timeout: 60_000 });
  return table.getByRole('rowgroup').nth(1).getByRole('row').evaluateAll((rows) =>
    rows.map((r) => [...r.querySelectorAll('td,th')].map((c) => c.textContent?.trim() ?? '')));
}

const columnProfile = (page: Page, column: string) => page.getByRole('cell', { name: new RegExp(`^Distribution of ${column} `) });

test.describe('Datasets from a file', { tag: ['@CWBA-978'] }, () => {
  let dir: string;
  test.beforeAll(() => {
    dir = mkdtempSync(join(tmpdir(), 'e2e-978-'));
  });
  test.afterAll(() => rmSync(dir, { recursive: true, force: true }));

  test('a CSV upload is profiled, gets a calculated column, is published into the Datasets database, and is listed', async ({ adminPage: page, admin }) => {
    test.setTimeout(180_000);
    const name = 'e2e 978 csv';
    const id = 'e2e-978-csv';
    const file = join(dir, 'e2e-978-sales.csv');
    writeFileSync(file, CSV);
    await deleteDataset(admin, id);
    try {
      await page.goto('/pentaho/console/datasets/new');
      await page.getByRole('textbox', { name: 'Name', exact: true }).fill(name);
      await expect(page.getByRole('radio', { name: 'File', exact: true })).toBeChecked();
      await expect(page.getByRole('radio', { name: 'Upload a file' })).toBeChecked();
      const chooser = page.waitForEvent('filechooser');
      await page.getByRole('button', { name: 'CSV, Excel, Parquet or JSON file' }).click();
      await (await chooser).setFiles(file);
      await page.getByRole('button', { name: 'Preview data' }).click();

      // step 2: each column profiled from the file
      await expect(page.getByRole('list', { name: 'Step 2 of 4' })).toBeVisible({ timeout: 60_000 });
      await expect(columnProfile(page, 'region')).toContainText('0% empty · 3 distinct');
      await expect(columnProfile(page, 'units')).toContainText('5 distinct · 1 to 5');
      await expect(columnProfile(page, 'amount')).toContainText('30.5 to 300');
      await expect(page.getByRole('combobox', { name: 'Type of units' })).toHaveValue(/INTEGER|Whole number/i);

      await page.getByRole('button', { name: 'Add a calculated column' }).click();
      await page.getByRole('textbox', { name: 'Name of calculated column 1' }).fill('line_total');
      await page.getByRole('textbox', { name: /^Expression of / }).fill('[units] * [amount]');
      await expect(page.getByRole('region', { name: 'What reports will see' }).getByRole('columnheader', { name: 'line_total' })).toBeVisible({ timeout: 30_000 });
      for (const [, , units, amount, total] of await preview(page)) {
        expect(Number(total)).toBeCloseTo(Number(units) * Number(amount), 6);
      }

      const done = await publish(page);
      await expect(done).toContainText('Loaded 5 rows.');
      await done.getByRole('button', { name: 'Done' }).click();
      await expect(datasetRow(page, name)).toContainText('Published');

      const saved = await definition(admin, id);
      expect(saved.source.type).toBe('FILE');
      expect(saved.source.connection, 'a file is loaded into the Datasets database').toBe('Datasets');
      expect(saved.columns.find((c) => c.name === 'line_total')?.expression).toBe('[units] * [amount]');
    } finally {
      await deleteDataset(admin, id);
    }
  });

  test('a certified dataset loses its certification when its columns change', async ({ adminPage: page, admin }) => {
    test.setTimeout(180_000);
    const name = 'e2e 978 certified';
    const id = 'e2e-978-certified';
    const file = join(dir, 'e2e-978-certified.csv');
    writeFileSync(file, CSV);
    await deleteDataset(admin, id);
    try {
      await page.goto('/pentaho/console/datasets/new');
      await page.getByRole('textbox', { name: 'Name', exact: true }).fill(name);
      const chooser = page.waitForEvent('filechooser');
      await page.getByRole('button', { name: 'CSV, Excel, Parquet or JSON file' }).click();
      await (await chooser).setFiles(file);
      await page.getByRole('button', { name: 'Preview data' }).click();
      await expect(page.getByRole('list', { name: 'Step 2 of 4' })).toBeVisible({ timeout: 60_000 });
      await (await publish(page)).getByRole('button', { name: 'Done' }).click();

      const row = datasetRow(page, name);
      await row.getByRole('button', { name: `More actions for ${name}`, exact: true }).click();
      await page.getByRole('menuitem', { name: 'Certify…' }).click();
      const certify = page.getByRole('dialog', { name: `Certification of "${name}"` });
      await expect(certify).toContainText('Not certified.');
      await certify.getByRole('textbox', { name: 'Note' }).fill('Checked against the source file');
      await certify.getByRole('button', { name: 'Certify', exact: true }).click();
      await expect(page.getByText(`Certified "${name}"`)).toBeVisible();
      await expect(row.getByRole('button', { name: new RegExp(`^${name} `) })).toContainText('Certified');

      // a change to the columns withdraws it (opened fresh: see the next test for an edit started from the list)
      await page.goto(`/pentaho/console/datasets/${id}`);
      await page.getByRole('button', { name: 'Preview data' }).click();
      await page.getByRole('textbox', { name: 'Label for region' }).fill('Sales region');
      await (await publish(page)).getByRole('button', { name: 'Done' }).click();
      await expect(datasetRow(page, name).getByRole('button', { name: new RegExp(`^${name} `) })).not.toContainText('Certified');
      expect((await definition(admin, id)).columns.find((c) => c.name === 'region')?.label).toBe('Sales region');
    } finally {
      await deleteDataset(admin, id);
    }
  });

  test('Edit opened right after Certify, from the list, previews without a conflict', async ({ adminPage: page, admin }) => {
    test.setTimeout(180_000);
    const name = 'e2e 978 recert';
    const id = 'e2e-978-recert';
    const file = join(dir, 'e2e-978-recert.csv');
    writeFileSync(file, CSV);
    await deleteDataset(admin, id);
    try {
      await page.goto('/pentaho/console/datasets/new');
      await page.getByRole('textbox', { name: 'Name', exact: true }).fill(name);
      const chooser = page.waitForEvent('filechooser');
      await page.getByRole('button', { name: 'CSV, Excel, Parquet or JSON file' }).click();
      await (await chooser).setFiles(file);
      await page.getByRole('button', { name: 'Preview data' }).click();
      await expect(page.getByRole('list', { name: 'Step 2 of 4' })).toBeVisible({ timeout: 60_000 });
      await (await publish(page)).getByRole('button', { name: 'Done' }).click();

      const row = datasetRow(page, name);
      await row.getByRole('button', { name: `More actions for ${name}`, exact: true }).click();
      await page.getByRole('menuitem', { name: 'Certify…' }).click();
      const certify = page.getByRole('dialog', { name: `Certification of "${name}"` });
      await certify.getByRole('textbox', { name: 'Note' }).fill('Checked');
      await certify.getByRole('button', { name: 'Certify', exact: true }).click();
      await expect(page.getByText(`Certified "${name}"`)).toBeVisible();

      await row.getByRole('button', { name: `Edit ${name}`, exact: true }).click();
      await page.getByRole('button', { name: 'Preview data' }).click();
      await expect(page.getByRole('list', { name: 'Step 2 of 4' }).or(page.getByRole('alert'))).toBeVisible({ timeout: 60_000 });
      await expect(page.getByRole('alert').filter({ hasText: 'Someone else changed this dataset' })).toHaveCount(0);
      await expect(page.getByRole('list', { name: 'Step 2 of 4' })).toBeVisible();
    } finally {
      await deleteDataset(admin, id);
    }
  });
});

/** Fills the new-connection sheet for the test PostgreSQL. */
async function fillPg(sheet: Locator, name: string, password: string) {
  await sheet.getByLabel('Connection name').fill(name);
  await sheet.getByLabel('Database type').selectOption({ label: 'PostgreSQL' });
  await sheet.getByLabel('Server (host name)').fill(PG.host!);
  await sheet.getByLabel('Port').fill(PG.port!);
  await sheet.getByLabel('Database name').fill(PG.db!);
  await sheet.getByLabel('User name').fill(PG.user!);
  await sheet.getByLabel('Password').fill(password);
}

test.describe('PostgreSQL connections and datasets', { tag: ['@CWBA-978'] }, () => {
  test.skip(!hasPg, 'No test PostgreSQL: start one with e2e-suite/harness/postgres.sh up (see the README)');
  const connection = 'e2e 978 postgres';

  test.beforeEach(async ({ admin }) => {
    await admin.server.deleteConnection(connection);
  });
  test.afterEach(async ({ admin }) => {
    await admin.server.deleteConnection(connection);
  });

  test('Test connection refuses a wrong password and connects with the right one; the connection is saved', async ({ adminPage: page }) => {
    await page.goto('/pentaho/console/connections');
    await page.getByRole('button', { name: 'New database connection' }).click();
    const sheet = page.getByRole('dialog', { name: 'New database connection' });
    await fillPg(sheet, connection, `wrong-${Date.now()}`);
    await sheet.getByRole('button', { name: 'Test connection' }).click();
    await expect(sheet.getByRole('status')).toContainText('refused the user name or password', { timeout: 30_000 });
    await sheet.getByLabel('Password').fill(PG.password!);
    await sheet.getByRole('button', { name: 'Test connection' }).click();
    await expect(sheet.getByRole('status')).toContainText(`Connected to "${PG.db}".`, { timeout: 30_000 });
    await sheet.getByRole('button', { name: 'Create connection' }).click();
    await expect(page.getByText(`Created connection "${connection}"`)).toBeVisible();
  });

  test('a SQL query dataset on PostgreSQL returns what the database holds', async ({ adminPage: page, admin }) => {
    test.setTimeout(180_000);
    const name = 'e2e 978 sql';
    const id = 'e2e-978-sql';
    await deleteDataset(admin, id);
    try {
      await page.goto('/pentaho/console/connections');
      await page.getByRole('button', { name: 'New database connection' }).click();
      const sheet = page.getByRole('dialog', { name: 'New database connection' });
      await fillPg(sheet, connection, PG.password!);
      await sheet.getByRole('button', { name: 'Create connection' }).click();
      await expect(page.getByText(`Created connection "${connection}"`)).toBeVisible();

      await page.goto('/pentaho/console/datasets/new');
      await page.getByRole('textbox', { name: 'Name', exact: true }).fill(name);
      await page.getByRole('radio', { name: 'SQL query' }).check();
      await page.getByRole('combobox', { name: /connection/i }).selectOption({ label: connection });
      await page.getByRole('textbox', { name: /SQL|query/i }).fill('SELECT region, SUM(units) AS units FROM e2e_orders GROUP BY region ORDER BY region');
      await page.getByRole('button', { name: 'Preview data' }).click();
      await expect(page.getByRole('list', { name: 'Step 2 of 4' })).toBeVisible({ timeout: 60_000 });
      expect(await preview(page)).toEqual([['North', '5'], ['South', '6'], ['West', '6']]);
      const done = await publish(page);
      await expect(done).toContainText('Published as');
      expect((await definition(admin, id)).source.type).toMatch(/SQL/);
    } finally {
      await deleteDataset(admin, id);
    }
  });
});
