import type { Page } from '@playwright/test';
import { chooseFor, csrfHeaders, openFolder, REPORT } from '../../e2e/support';
import { ACCOUNTS } from '../support/accounts';
import type { AdminApi } from '../support/admin-api';
import { expect, test } from '../support/fixtures';

/*
 * CWBA-979: VFS connections (file storage) on a real server, against a throwaway S3-compatible store:
 * harness/minio.sh starts MinIO with bucket e2e holding sales/e2e-sales.csv, and prints E2E_S3_ENDPOINT, E2E_S3_BUCKET,
 * E2E_S3_ACCESS_KEY and E2E_S3_SECRET_KEY. Without them every test here skips.
 *
 * Browsing from the pipeline designer belongs with Studio Pipelines (no nightly coverage until that repository is
 * public). Azure Blob Storage and Google Cloud Storage are manual tests.
 */

const S3 = {
  endpoint: process.env.E2E_S3_ENDPOINT, bucket: process.env.E2E_S3_BUCKET,
  key: process.env.E2E_S3_ACCESS_KEY, secret: process.env.E2E_S3_SECRET_KEY,
};
const hasS3 = !!(S3.endpoint && S3.bucket && S3.key && S3.secret);

const CONNECTIONS = '/pentaho/plugin/helix-cloud-storage/api/v1/connections';
const DATASETS = '/pentaho/plugin/data-access/api/v2/datasets';
const FILES = '/pentaho/plugin/data-access/api/v2/connections/files';

type Access = 'READ' | 'WRITE' | 'SCHEDULED_OUTPUT';
type Share = { kind: 'role' | 'user'; name: string; access: Access[] };
type Connection = { id: string; name: string; shares: Share[]; secrets: Record<string, boolean>; settings: Record<string, string> };

async function connections(admin: AdminApi): Promise<Connection[]> {
  const r = await admin.request.get(CONNECTIONS, { headers: { Accept: 'application/json' } });
  expect(r.ok(), `list VFS connections: ${r.status()}`).toBe(true);
  return (await r.json()) as Connection[];
}

/** Deletes the VFS connections with this name, if any. */
async function deleteVfs(admin: AdminApi, name: string) {
  for (const c of (await connections(admin)).filter((x) => x.name === name)) {
    const target = `${CONNECTIONS}/${encodeURIComponent(c.id)}?confirm=true`;
    const r = await admin.request.delete(target, { headers: { Accept: 'application/json', ...(await csrfHeaders(admin.request, target)) } });
    expect(r.ok(), `delete VFS connection ${name}: ${r.status()}`).toBe(true);
  }
}

/** A VFS connection to the test store, made through the API, shared as given. */
async function createVfs(admin: AdminApi, name: string, shares: Share[]): Promise<Connection> {
  const r = await admin.write('post', CONNECTIONS, {
    headers: { Accept: 'application/json', 'Content-Type': 'application/json' },
    data: {
      name, type: 's3', container: S3.bucket, shares,
      settings: { auth: 'keys', preset: 'minio', accessKey: S3.key, endpoint: S3.endpoint, pathStyleAccess: 'true', region: 'us-east-1' },
      secrets: { secretKey: S3.secret },
    },
  });
  expect(r.ok(), `create VFS connection ${name}: ${r.status()}`).toBe(true);
  return (await r.json()) as Connection;
}

/** Changes who the connection is shared with; its secret stays as saved. */
async function share(admin: AdminApi, c: Connection, shares: Share[]) {
  const { id, name, settings } = c;
  const r = await admin.write('put', `${CONNECTIONS}/${encodeURIComponent(id)}`, {
    headers: { Accept: 'application/json', 'Content-Type': 'application/json' },
    data: { id, name, type: 's3', container: S3.bucket, settings, shares },
  });
  expect(r.ok(), `share ${name}: ${r.status()}`).toBe(true);
}

async function deleteDataset(admin: AdminApi, id: string) {
  const got = await admin.request.get(`${DATASETS}/${encodeURIComponent(id)}`, { headers: { Accept: 'application/json' } });
  if (got.status() === 404) return;
  const target = `${DATASETS}/${encodeURIComponent(id)}?confirm=true`;
  const r = await admin.request.delete(target, { headers: { Accept: 'application/json', 'If-Match': got.headers()['etag'] ?? '', ...(await csrfHeaders(admin.request, target)) } });
  expect(r.ok(), `delete dataset ${id}: ${r.status()}`).toBe(true);
}

/** The files the connection holds in a folder, as the dataset editor lists them. */
async function filesIn(admin: AdminApi, connection: string, folder: string, pattern: string): Promise<string[]> {
  const r = await admin.request.get(`${FILES}/${encodeURIComponent(connection)}?folder=${encodeURIComponent(folder)}&pattern=${encodeURIComponent(pattern)}`, { headers: { Accept: 'application/json' } });
  if (!r.ok()) return [];
  return ((await r.json()) as { files: { name: string }[] }).files.map((f) => f.name);
}

/** Steps 2 to 4 of the dataset editor: Next, Next, Publish. */
async function publish(page: Page) {
  await page.getByRole('button', { name: 'Next', exact: true }).click();
  await page.getByRole('button', { name: 'Next', exact: true }).click();
  await page.getByRole('button', { name: 'Publish', exact: true }).click();
  const done = page.getByRole('main').getByRole('status').filter({ hasText: 'Published as' });
  await expect(done).toBeVisible({ timeout: 120_000 });
  return done;
}

/** A dataset from the connection's sales folder (*.csv): the file is found, profiled, and its 5 rows loaded. */
async function cloudDataset(page: Page, connection: string, dataset: string) {
  await page.goto('/pentaho/console/datasets/new');
  await page.getByRole('textbox', { name: 'Name', exact: true }).fill(dataset);
  await page.getByRole('radio', { name: 'Cloud storage' }).check();
  await page.getByRole('combobox', { name: 'Storage connection' }).selectOption({ label: `${connection} (s3)` });
  await page.getByRole('textbox', { name: 'Folder', exact: true }).fill('sales');
  await page.getByRole('textbox', { name: 'File names' }).fill('*.csv');
  await expect(page.getByText(/1 file matches; it is read: .*e2e-sales\.csv/)).toBeVisible({ timeout: 30_000 });
  await page.getByRole('button', { name: 'Preview data' }).click();
  await expect(page.getByRole('list', { name: 'Step 2 of 4' })).toBeVisible({ timeout: 60_000 });
  await expect(page.getByRole('cell', { name: /^Distribution of region / })).toContainText('3 distinct');
  await expect(await publish(page)).toContainText('Loaded 5 rows.');
}

/** Opens Run in background for the sample report, with its output going to cloud storage. */
async function runInBackgroundToCloud(page: Page) {
  await openFolder(page, REPORT.folder);
  await chooseFor(page, REPORT.title, 'Run in background');
  const dialog = page.getByRole('dialog', { name: 'Run in background' });
  await dialog.getByRole('radio', { name: 'Cloud storage' }).check();
  return dialog;
}

test.describe('VFS connections', { tag: ['@CWBA-979'] }, () => {
  test.skip(!hasS3, 'No test S3 store: start one with e2e-suite/harness/minio.sh up (see the README)');

  test('an administrator adds an S3-compatible connection: Test connection, Save, and its secret is never shown again', async ({ adminPage: page, admin }) => {
    const name = 'e2e 979 added';
    await deleteVfs(admin, name);
    try {
      await page.goto('/pentaho/console/admin?tab=connections');
      await page.getByRole('button', { name: 'Add a VFS connection' }).click();
      const sheet = page.getByRole('dialog', { name: 'New VFS connection' });
      await sheet.getByRole('textbox', { name: 'Name', exact: true }).fill(name);
      await sheet.getByRole('combobox', { name: 'Store' }).selectOption({ label: 'MinIO' });
      await sheet.getByRole('textbox', { name: 'Access key ID' }).fill(S3.key!);
      await sheet.getByRole('textbox', { name: 'Secret access key' }).fill(`wrong-${Date.now()}`);
      await sheet.getByRole('textbox', { name: 'Endpoint (S3-compatible stores)' }).fill(S3.endpoint!);
      await sheet.getByRole('textbox', { name: 'Bucket', exact: true }).fill(S3.bucket!);
      await sheet.getByRole('button', { name: 'Test connection' }).click();
      await expect(sheet.getByText(/^It doesn't work: /)).toBeVisible({ timeout: 30_000 });
      await sheet.getByRole('textbox', { name: 'Secret access key' }).fill(S3.secret!);
      await sheet.getByRole('button', { name: 'Test connection' }).click();
      await expect(sheet.getByText('It works: the root folder can be listed.')).toBeVisible({ timeout: 30_000 });
      await sheet.getByRole('button', { name: 'Save', exact: true }).click();
      await expect(page.getByText(`${name} saved`)).toBeVisible();
      const item = page.getByRole('list', { name: 'VFS connections' }).getByRole('listitem', { name });
      await expect(item).toContainText('Administrators only');

      await item.getByRole('button', { name: `Edit ${name}` }).click();
      const edit = page.getByRole('dialog', { name: `Edit ${name}` });
      await expect(edit.getByRole('textbox', { name: 'Secret access key' })).toHaveValue('');
      await expect(edit.getByRole('textbox', { name: 'Secret access key' })).toHaveAttribute('placeholder', 'Saved; type to replace');
      await edit.getByRole('button', { name: 'Cancel' }).click();
      const saved = (await connections(admin)).find((c) => c.name === name)!;
      expect(saved.secrets.secretKey, 'the API says only that a secret is saved').toBe(true);
      expect(JSON.stringify(saved)).not.toContain(S3.secret!);
    } finally {
      await deleteVfs(admin, name);
    }
  });

  test('a dataset reads the newest matching file in a folder of a connection', async ({ adminPage: page, admin }) => {
    test.setTimeout(180_000);
    const name = 'e2e 979 source';
    const id = 'e2e-979-cloud';
    await deleteDataset(admin, id);
    await deleteVfs(admin, name);
    await createVfs(admin, name, []);
    try {
      await cloudDataset(page, name, 'e2e 979 cloud');
    } finally {
      await deleteDataset(admin, id);
      await deleteVfs(admin, name);
    }
  });

  test('deleting a connection a dataset reads from names that dataset first', async ({ adminPage: page, admin }) => {
    test.fail(true, 'CWBA-1004: the console ignores the in-use refusal, closes the dialog and keeps the connection');
    test.info().annotations.push({ type: 'issue', description: 'CWBA-1004' });
    test.setTimeout(180_000);
    const name = 'e2e 979 in use';
    const dataset = 'e2e 979 in use';
    const id = 'e2e-979-in-use';
    await deleteDataset(admin, id);
    await deleteVfs(admin, name);
    await createVfs(admin, name, []);
    try {
      await cloudDataset(page, name, dataset);
      await page.goto('/pentaho/console/admin?tab=connections');
      await page.getByRole('list', { name: 'VFS connections' }).getByRole('listitem', { name }).getByRole('button', { name: `Delete ${name}` }).click();
      const confirm = page.getByRole('dialog', { name: `Delete ${name}?` });
      await expect(confirm).toContainText("Datasets can't fetch files through it after this.");
      // the server refuses the first delete of a connection in use; the dialog then names what uses it
      await confirm.getByRole('button', { name: 'Delete', exact: true }).click();
      await expect(confirm).toContainText('1 dataset reads from it and will fail to fetch:');
      await expect(confirm.getByRole('list', { name: 'Datasets that use it' })).toContainText(dataset);
      await expect(confirm.getByRole('button', { name: 'Delete anyway' })).toBeVisible();
      await confirm.getByRole('button', { name: 'Cancel' }).click();
      expect((await connections(admin)).map((c) => c.name)).toContain(name);
    } finally {
      await deleteDataset(admin, id);
      await deleteVfs(admin, name);
    }
  });

  test('scheduled output: refused until the connection is shared for it, even with an administrator; then a report run in the background lands in the chosen folder', async ({ adminPage: page, admin }) => {
    test.setTimeout(180_000);
    const name = 'e2e 979 output';
    // the administrator: scheduling needs rights the suite's analyst doesn't have, and an administrator also needs a share
    const user = ACCOUNTS.admin.user;
    const output = `e2e-979-${Date.now()}`;
    await deleteVfs(admin, name);
    const connection = await createVfs(admin, name, [{ kind: 'user', name: user, access: ['READ'] }]);
    try {
      // read access alone doesn't open it for scheduled output, even to an administrator
      let dialog = await runInBackgroundToCloud(page);
      await expect(dialog.getByRole('alert')).toHaveText('No VFS connection is open to you for scheduled output. An administrator can allow one.');
      await expect(dialog.getByRole('button', { name: 'Run', exact: true })).toBeDisabled();
      await dialog.getByRole('button', { name: 'Cancel' }).click();

      await share(admin, connection, [{ kind: 'user', name: user, access: ['READ', 'SCHEDULED_OUTPUT'] }]);
      await page.reload();
      dialog = await runInBackgroundToCloud(page);
      await dialog.getByRole('textbox', { name: 'Output name' }).fill(output);
      await dialog.getByRole('combobox', { name: 'VFS connection' }).selectOption({ label: name });
      // browse: the connection's folders are listed, and one can be opened
      await dialog.getByRole('list', { name: 'Folders in the root' }).getByRole('button', { name: 'Open sales' }).click();
      await expect(dialog.getByRole('textbox', { name: 'Folder', exact: true })).toHaveValue('sales');
      await dialog.getByRole('textbox', { name: 'Folder', exact: true }).fill('e2e-979');
      await dialog.getByRole('region', { name: 'Report parameters' }).frameLocator('iframe').getByRole('combobox').first().selectOption({ label: 'PDF' });
      await dialog.getByRole('button', { name: 'Run', exact: true }).click();
      await expect(page.getByText(`Running "${output}" in the background`)).toBeVisible();
      await expect.poll(() => filesIn(admin, name, 'e2e-979', `${output}*`), { timeout: 90_000, intervals: [2_000] }).toEqual([`${output}.pdf`]);
    } finally {
      await deleteVfs(admin, name);
    }
  });
});
