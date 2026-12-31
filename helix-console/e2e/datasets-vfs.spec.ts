/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { existsSync, mkdtempSync, rmSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { expect, type APIRequestContext, type Page } from '@playwright/test';
import { csrfHeaders, pathId, test } from './support';


/** With LC_EVIDENCE set (a folder), saves a screenshot as <folder>/<ticket>/<name>.png: the live check's evidence. */
async function evidence(page: Page, ticket: string, name: string) {
  if (!process.env.LC_EVIDENCE) return;
  await page.screenshot({ path: `${process.env.LC_EVIDENCE}/${ticket}/${name}.png`, fullPage: true });
}

/*
 * VFS connections and the datasets that read them, on a running server (live check of 2026-12-31, group D).
 * The S3 store is a throwaway MinIO the person running the tests starts, with sales/lc-d-sales.csv (5 rows, columns
 * order_id, region, amount) in its bucket:
 *
 *   LC_S3_ENDPOINT=http://127.0.0.1:29000  LC_S3_BUCKET=lc-d-bucket  LC_S3_ACCESS_KEY=...  LC_S3_SECRET_KEY=...
 *
 * Tests about what a user without administrator rights sees need e2e/.auth/plain-user.json (sign-in.setup.ts,
 * HELIX_PLAIN_USER). Everything made here is named "lc-D-<ticket> ..." and removed afterwards.
 */

const VFS = '/pentaho/plugin/helix-cloud-storage/api/v1/connections';
const DATASETS = '/pentaho/plugin/data-access/api/v2/datasets';
const FILES = '/pentaho/plugin/data-access/api/v2/connections/files';
const FORMER = '/pentaho/plugin/data-access/api/v2/settings/former-cloud-connections';
const PLAIN = 'e2e/.auth/plain-user.json';

const S3 = { endpoint: process.env.LC_S3_ENDPOINT, bucket: process.env.LC_S3_BUCKET, key: process.env.LC_S3_ACCESS_KEY, secret: process.env.LC_S3_SECRET_KEY };
const hasS3 = !!(S3.endpoint && S3.bucket && S3.key && S3.secret);

type Connection = { id: string; name: string };

async function vfsConnections(request: APIRequestContext): Promise<Connection[]> {
  const r = await request.get(VFS, { headers: { Accept: 'application/json' } });
  expect(r.ok(), `list VFS connections: ${r.status()}`).toBe(true);
  return (await r.json()) as Connection[];
}

async function deleteVfs(request: APIRequestContext, name: string) {
  for (const c of (await vfsConnections(request)).filter((x) => x.name === name)) {
    const target = `${VFS}/${encodeURIComponent(c.id)}?confirm=true`;
    const r = await request.delete(target, { headers: { Accept: 'application/json', ...(await csrfHeaders(request, target)) } });
    expect(r.ok(), `delete VFS connection ${name}: ${r.status()}`).toBe(true);
  }
}

/** A MinIO connection shared with nobody (administrators only). */
async function createVfs(request: APIRequestContext, name: string) {
  const r = await request.post(VFS, {
    headers: { Accept: 'application/json', 'Content-Type': 'application/json', ...(await csrfHeaders(request, VFS)) },
    data: {
      name, type: 's3', container: S3.bucket, shares: [],
      settings: { auth: 'keys', preset: 'minio', accessKey: S3.key, endpoint: S3.endpoint, pathStyleAccess: 'true', region: 'us-east-1' },
      secrets: { secretKey: S3.secret },
    },
  });
  expect(r.ok(), `create VFS connection ${name}: ${r.status()}`).toBe(true);
}

/** Deletes every dataset with this name (drafts included). */
export async function deleteDatasetsNamed(request: APIRequestContext, name: string) {
  const list = await request.get(DATASETS, { headers: { Accept: 'application/json' } });
  expect(list.ok()).toBe(true);
  const body = (await list.json()) as { datasets?: { id: string; name: string }[] } | { id: string; name: string }[];
  const all = Array.isArray(body) ? body : body.datasets ?? [];
  for (const { id } of all.filter((d) => d.name === name)) {
    const got = await request.get(`${DATASETS}/${encodeURIComponent(id)}`, { headers: { Accept: 'application/json' } });
    if (got.status() === 404) continue;
    const target = `${DATASETS}/${encodeURIComponent(id)}?confirm=true`;
    const r = await request.delete(target, { headers: { Accept: 'application/json', 'If-Match': got.headers()['etag'] ?? '', ...(await csrfHeaders(request, target)) } });
    expect(r.ok(), `delete dataset ${name}: ${r.status()}`).toBe(true);
  }
}

/** Publishes a dataset from the connection's sales folder (*.csv). */
async function cloudDataset(page: Page, connection: string, dataset: string) {
  await page.goto('/pentaho/console/datasets/new');
  await page.getByRole('textbox', { name: 'Name', exact: true }).fill(dataset);
  await page.getByRole('radio', { name: 'Cloud storage' }).check();
  await page.getByRole('combobox', { name: 'Storage connection' }).selectOption({ label: `${connection} (s3)` });
  await page.getByRole('textbox', { name: 'Folder', exact: true }).fill('sales');
  await page.getByRole('textbox', { name: 'File names' }).fill('*.csv');
  await expect(page.getByText(/1 file matches; it is read: .*lc-d-sales\.csv/)).toBeVisible({ timeout: 30_000 });
  await page.getByRole('button', { name: 'Preview data' }).click();
  await expect(page.getByRole('list', { name: 'Step 2 of 4' })).toBeVisible({ timeout: 60_000 });
  await page.getByRole('button', { name: 'Next', exact: true }).click();
  await page.getByRole('button', { name: 'Next', exact: true }).click();
  await page.getByRole('button', { name: 'Publish', exact: true }).click();
  await expect(page.getByRole('main').getByRole('status').filter({ hasText: 'Published as' })).toContainText('Loaded 5 rows.', { timeout: 120_000 });
}

test.describe('VFS connections in use', () => {
  test.skip(!hasS3, 'set LC_S3_ENDPOINT, LC_S3_BUCKET, LC_S3_ACCESS_KEY and LC_S3_SECRET_KEY');

  test('deleting a connection a dataset reads from shows the refusal and names the dataset', { tag: ['@VFS-04', '@CWBA-1004'] }, async ({ page }) => {
    test.setTimeout(180_000);
    const name = 'lc-D-1004 in use';
    const request = page.request;
    await deleteDatasetsNamed(request, name);
    await deleteVfs(request, name);
    await createVfs(request, name);
    try {
      await cloudDataset(page, name, name);
      await page.goto('/pentaho/console/admin?tab=connections');
      await page.getByRole('list', { name: 'VFS connections' }).getByRole('listitem', { name }).getByRole('button', { name: `Delete ${name}` }).click();
      const confirm = page.getByRole('dialog', { name: `Delete ${name}?` });
      await confirm.getByRole('button', { name: 'Delete', exact: true }).click();
      // the server's refusal reaches the dialog: it stays open and names the dataset
      await expect(confirm).toContainText('1 dataset reads from it and will fail to fetch:');
      await expect(confirm.getByRole('list', { name: 'Datasets that use it' })).toContainText(name);
      await expect(confirm.getByRole('button', { name: 'Delete anyway' })).toBeVisible();
      await evidence(page, 'CWBA-1004', 'in-use-refusal-names-dataset');
      await confirm.getByRole('button', { name: 'Cancel' }).click();
      expect((await vfsConnections(request)).map((c) => c.name)).toContain(name);
    } finally {
      await deleteDatasetsNamed(request, name);
      await deleteVfs(request, name);
    }
  });

  test('a user gets the same answer for a connection that isn\'t there and one not shared with them', { tag: ['@VFS-05', '@CWBA-422'] }, async ({ page, playwright, baseURL }) => {
    test.skip(!existsSync(PLAIN), 'no session of a user without administrator rights (HELIX_PLAIN_USER)');
    const name = 'lc-D-422 not shared';
    const request = page.request;
    await deleteVfs(request, name);
    await createVfs(request, name);
    const user = await playwright.request.newContext({ baseURL, storageState: PLAIN });
    try {
      const ask = async (connection: string) => {
        const r = await user.get(`${FILES}/${encodeURIComponent(connection)}?folder=sales`, { headers: { Accept: 'application/json' } });
        return { status: r.status(), message: ((await r.json()) as { message: string }).message.replace(connection, '<name>') };
      };
      const notShared = await ask(name);
      const missing = await ask('lc-D-422 never made');
      expect(notShared.status).toBe(403);
      expect(notShared).toEqual(missing);
    } finally {
      await user.dispose();
      await deleteVfs(request, name);
    }
  });
});

test.describe('Former cloud connections', () => {
  test('the former address answers 308 with a relative Location that keeps the query', { tag: ['@VFS-06', '@CWBA-422'] }, async ({ page }) => {
    const request = page.request;
    const r = await request.get('/pentaho/plugin/data-access/api/v2/settings/cloud-connections?lc=1', { maxRedirects: 0 });
    expect(r.status()).toBe(308);
    expect(r.headers()['location']).toBe(`${VFS}?lc=1`);
  });

  test('Administration › Connections shows the former file, and only administrators may read or remove it', { tag: ['@VFS-07', '@CWBA-542'] }, async ({ page, playwright, baseURL }) => {
    const request = page.request;
    const state = (await (await request.get(FORMER, { headers: { Accept: 'application/json' } })).json()) as { present: boolean; connections: { name: string }[] };
    await page.goto('/pentaho/console/admin?tab=connections');
    const title = page.getByRole('heading', { name: 'Former cloud connections file' });
    if (!state.present) {
      await expect(title).toHaveCount(0);
    } else {
      await expect(title).toBeVisible();
      await expect(page.getByText(/^Last changed /)).toBeVisible();
      for (const c of state.connections) await expect(page.getByText(c.name).first()).toBeVisible();
      // the confirmation says what is lost and that it is permanent; Cancel removes nothing
      await page.getByRole('button', { name: 'Remove the former file…' }).click();
      const confirm = page.getByRole('dialog', { name: 'Remove the former cloud connections file?' });
      await expect(confirm).toContainText('Going back to the previous version will no longer bring back');
      await expect(confirm).toContainText('The file is deleted permanently, not moved to the trash.');
      await evidence(page, 'CWBA-542', 'remove-confirmation');
      await confirm.getByRole('button', { name: 'Cancel' }).click();
      expect(((await (await request.get(FORMER, { headers: { Accept: 'application/json' } })).json()) as { present: boolean }).present).toBe(true);
    }
    if (existsSync(PLAIN)) {
      const user = await playwright.request.newContext({ baseURL, storageState: PLAIN });
      expect((await user.get(FORMER, { headers: { Accept: 'application/json' } })).status()).toBe(403);
      await user.dispose();
    }
  });
});

test.describe('Safe edit of a file dataset (CWBA-1003)', () => {
  const name = 'lc-D-1003 safe';
  const folder = '/public/lc-D-1003';
  const CSV = 'region,product,units,amount\nNorth,Lamp,3,30.50\nNorth,Chair,2,120.00\nSouth,Lamp,5,51.25\nSouth,Table,1,300.00\nWest,Chair,4,240.00\n';

  test('dropping a column a report uses asks first, Cancel publishes nothing, Publish anyway stores it as excluded', { tag: ['@DS-13', '@CWBA-1003'] }, async ({ page, server }) => {
    test.setTimeout(240_000);
    const request = page.request;
    const dir = mkdtempSync(join(tmpdir(), 'lc-d-1003-'));
    const file = join(dir, 'lc-d-1003-safe.csv');
    writeFileSync(file, CSV);
    await deleteDatasetsNamed(request, name);
    await server.deleteFile(folder);
    const definition = async (id: string) =>
      (await (await request.get(`${DATASETS}/${encodeURIComponent(id)}`, { headers: { Accept: 'application/json' } })).json()) as { columns: { name: string }[]; excludedColumns?: unknown[] };
    try {
      // 1. publish a dataset from an uploaded CSV
      await page.goto('/pentaho/console/datasets/new');
      await page.getByRole('textbox', { name: 'Name', exact: true }).fill(name);
      const chooser = page.waitForEvent('filechooser');
      await page.getByRole('button', { name: 'CSV, Excel, Parquet or JSON file' }).click();
      await (await chooser).setFiles(file);
      await page.getByRole('button', { name: 'Preview data' }).click();
      await expect(page.getByRole('list', { name: 'Step 2 of 4' })).toBeVisible({ timeout: 60_000 });
      await page.getByRole('button', { name: 'Next', exact: true }).click();
      await page.getByRole('button', { name: 'Next', exact: true }).click();
      await page.getByRole('button', { name: 'Publish', exact: true }).click();
      await expect(page.getByRole('main').getByRole('status').filter({ hasText: 'Published as' })).toBeVisible({ timeout: 120_000 });
      const list = (await (await request.get(DATASETS, { headers: { Accept: 'application/json' } })).json()) as { datasets: { id: string; name: string }[] };
      const id = list.datasets.find((d) => d.name === name)!.id;

      // 2. an Analyzer report that shows its amount measure, listed by Lineage
      await server.createFolder(folder);
      const report = `<?xml version="1.0" encoding="UTF-8"?>
<reportRecord><reportSpec catalog="${name}" cube="${name}" reportTypeEnum="PIVOT"><measures><measure formula="[Measures].[amount]" id="[Measures].[amount]"/></measures>
<rows><attribute formula="[region].[region]"/></rows></reportSpec></reportRecord>`;
      const target = `/pentaho/api/repo/files/${pathId(`${folder}/amount by region.xanalyzer`)}`;
      const saved = await request.put(target, { data: report, headers: { 'Content-Type': 'text/plain', ...(await csrfHeaders(request, target)) } });
      expect(saved.status(), 'save the report').toBe(200);
      const lineage = await request.get(`${DATASETS}/${id}/lineage?refresh=true`, { headers: { Accept: 'application/json' } });
      expect(JSON.stringify(await lineage.json())).toContain('amount by region');

      // 3. untick amount and publish: the editor checks the reports first
      await page.goto(`/pentaho/console/datasets/${id}`);
      await page.getByRole('button', { name: 'Preview data' }).click();
      await expect(page.getByRole('list', { name: 'Step 2 of 4' })).toBeVisible({ timeout: 60_000 });
      await page.getByRole('checkbox', { name: 'Keep amount' }).uncheck();
      await page.getByRole('button', { name: 'Next', exact: true }).click();
      await page.getByRole('button', { name: 'Next', exact: true }).click();
      await page.getByRole('button', { name: 'Publish', exact: true }).click();
      const breaks = page.getByRole('dialog', { name: 'Publishing this breaks 1 report' });
      await expect(breaks).toBeVisible({ timeout: 30_000 });
      await expect(breaks.getByRole('list', { name: 'Reports this breaks' })).toContainText('amount by region');
      await evidence(page, 'CWBA-1003', 'publishing-this-breaks-1-report');
      await breaks.getByRole('button', { name: 'Cancel' }).click();
      expect((await definition(id)).columns.map((c) => c.name), 'nothing is published after Cancel').toContain('amount');

      await page.getByRole('button', { name: 'Publish', exact: true }).click();
      await breaks.getByRole('button', { name: 'Publish anyway' }).click();
      await expect(page.getByRole('main').getByRole('status').filter({ hasText: 'Published as' })).toBeVisible({ timeout: 120_000 });
      const after = await definition(id);
      expect(JSON.stringify(after.excludedColumns)).toContain('amount');
      expect(after.columns.map((c) => c.name)).not.toContain('amount');
    } finally {
      await deleteDatasetsNamed(request, name);
      await server.deleteFile(folder);
      rmSync(dir, { recursive: true, force: true });
    }
  });
});

test.describe('Modeling assistant and the shared AI provider (CWBA-968, CWBA-1225)', () => {
  const name = 'lc-D-968 assistant';
  const ASSISTANT = '/pentaho/plugin/data-access/api/v2/settings/assistant';
  const PROVIDERS = '/pentaho/plugin/data-access/api/v2/settings/ai-providers';
  const CSV = 'region,units\nNorth,3\nSouth,5\n';

  /** Uploads a two-column CSV and goes to the Model step (nothing is published; the draft is removed afterwards). */
  async function toModelStep(page: Page) {
    const dir = mkdtempSync(join(tmpdir(), 'lc-d-968-'));
    const file = join(dir, 'lc-d-968.csv');
    writeFileSync(file, CSV);
    try {
      await page.goto('/pentaho/console/datasets/new');
      await page.getByRole('textbox', { name: 'Name', exact: true }).fill(name);
      const chooser = page.waitForEvent('filechooser');
      await page.getByRole('button', { name: 'CSV, Excel, Parquet or JSON file' }).click();
      await (await chooser).setFiles(file);
      await page.getByRole('button', { name: 'Preview data' }).click();
      await expect(page.getByRole('list', { name: 'Step 2 of 4' })).toBeVisible({ timeout: 60_000 });
      await page.getByRole('button', { name: 'Next', exact: true }).click();
      return page.getByRole('region', { name: 'Modeling assistant' });
    } finally {
      rmSync(dir, { recursive: true, force: true });
    }
  }

  test('Datasets uses the provider set under AI providers (no paid call)', { tag: ['@AI-03', '@CWBA-968'] }, async ({ page }) => {
    const shared = (await (await page.request.get(PROVIDERS, { headers: { Accept: 'application/json' } })).json()) as { provider: string; ready: boolean; providers: { id: string; label: string }[] };
    test.skip(!shared.ready, 'no AI provider is set up on this server (see the CWBA-1225 test)');
    const datasets = (await (await page.request.get(ASSISTANT, { headers: { Accept: 'application/json' } })).json()) as { provider: string; providerLabel: string; apiKeySet: boolean };
    const label = shared.providers.find((p) => p.id === shared.provider)!.label;
    expect(datasets.provider.toLowerCase().replace(/_/g, '-')).toBe(shared.provider);
    expect(label).toContain(datasets.providerLabel);
    await deleteDatasetsNamed(page.request, name);
    try {
      const assistant = await toModelStep(page);
      await expect(assistant).toContainText(`Descriptions come from ${datasets.providerLabel}`);
      await expect(assistant.getByRole('button', { name: 'Suggest' })).toBeEnabled();
      await evidence(page, 'CWBA-968', 'assistant-names-shared-provider');
    } finally {
      await deleteDatasetsNamed(page.request, name);
    }
  });

  test('without an AI provider the assistant says it uses the built-in rules and where to turn AI on', { tag: ['@AI-04', '@CWBA-1225'] }, async ({ page }) => {
    const shared = (await (await page.request.get(PROVIDERS, { headers: { Accept: 'application/json' } })).json()) as { ready: boolean };
    test.skip(shared.ready, 'an AI provider is set up on this server: rules-only mode can\'t be seen without removing it');
    await deleteDatasetsNamed(page.request, name);
    try {
      const assistant = await toModelStep(page);
      await expect(assistant).toContainText('Using the built-in rules');
      await expect(assistant).toContainText('Descriptions from an AI model are off.');
      await expect(assistant.getByRole('link', { name: 'Set up an AI provider' })).toBeVisible();
      await assistant.getByRole('button', { name: 'Suggest' }).click();
      await expect(assistant).toContainText(/built-in rules found nothing to add|Suggestions/);
      await expect(assistant).not.toContainText('Nothing to suggest: the model already covers these columns.');
    } finally {
      await deleteDatasetsNamed(page.request, name);
    }
  });
});
