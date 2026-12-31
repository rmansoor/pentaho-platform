/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import type { Page } from '@playwright/test';
import { contrast, evidence, expect, PREFIX, requirePlugin, roleUser, test, write } from './studio-support';

/*
 * Studio Models on a real server: readable column names, the uploaded-files connection, the administrators' role in
 * the role editor, and approved connections (as a user who isn't an administrator). Nothing here saves a model: the
 * designer is left without saving.
 */

const MODELS = '/pentaho/content/studio-models/resources/web/index.html';
const CONNECTIONS = '/pentaho/plugin/data-access/api/datasource/jdbc/connection';
const SOURCES = '/pentaho/plugin/studio-reporting/api/sources';

test.beforeEach(async ({ page }) => {
  // Studio Models is in a private repository: not on every server
  await requirePlugin(page, 'studio-models');
  page.on('dialog', (d) => void d.accept());
});

test('a metadata model made from tables gets readable column names: whole words stay whole', { tag: ['@MOD-01', '@CWBA-1079'] }, async ({ page }) => {
  await page.goto(`${MODELS}#/metadata`);
  await page.getByRole('button', { name: 'New metadata model' }).click();
  const create = page.getByRole('dialog', { name: 'New metadata model' });
  await create.getByRole('textbox', { name: /^Name/ }).fill(`${PREFIX} names`);
  await create.getByRole('combobox', { name: 'Connection' }).selectOption('SaaS');
  await create.getByRole('checkbox', { name: 'INVOICE' }).check();
  await create.getByRole('button', { name: 'Open in the designer' }).click();
  await page.getByRole('button', { name: /^Invoice \d+$/ }).click();
  const columns = page.getByRole('main').getByRole('list');
  // DISCOUNT and ACCOUNT_ID were "Dis Count" and "Ac Count ID": a word that only ends like a known ending stays whole
  for (const name of ['Discount', 'Account ID', 'Invoice Count', 'Days To Pay']) {
    await expect(columns.getByRole('button', { name, exact: true })).toBeVisible();
  }
  await expect(columns.getByRole('button', { name: /Dis Count|Ac Count/ })).toHaveCount(0);
  await evidence(page, 'CWBA-1079', 'saas-invoice-names');
});

test('a model of an uploaded file names its connection "Uploaded files (Datasets)", and opens without key warnings', { tag: ['@MOD-02', '@CWBA-1038'] }, async ({ page }) => {
  const staging = ((await (await page.request.get('/pentaho/plugin/studio-models/api/connections', { headers: { Accept: 'application/json' } })).json()) as { staging?: string | null }).staging;
  test.skip(!staging, 'this server has no connection for uploaded files');
  await page.goto(MODELS);
  // a model a file dataset publishes is listed with "From dataset" and its connection by what it holds
  const models = page.getByRole('list', { name: 'For analyses' }).getByRole('link');
  await expect(models.first()).toBeVisible({ timeout: 30_000 });
  const fromFile = models.filter({ hasText: /Datasets\s*From dataset/ });
  // the list says where each model's data is once it has read the datasets
  await fromFile.first().waitFor({ timeout: 15_000 }).catch(() => undefined);
  test.skip((await fromFile.count()) === 0, 'no model of an uploaded file on this server');
  await fromFile.first().click();
  const connection = page.getByRole('banner').getByRole('combobox', { name: 'Connection' });
  await expect(connection.locator('option:checked')).toHaveText('Uploaded files (Datasets)');
  await expect(connection.getByRole('option', { name: staging!, exact: true })).toHaveCount(0);
  // generated models put their dimensions on the fact table: no primary/foreign key warnings
  await expect(page.getByText('No problems found.')).toBeVisible({ timeout: 30_000 });
  await evidence(page, 'CWBA-1038', 'uploaded-files-connection');
});

test('the role editor offers the server’s administrators’ role', { tag: ['@MOD-03', '@CWBA-499'] }, async ({ page }) => {
  const sent = ((await (await page.request.get('/pentaho/plugin/studio-models/api/analysis/roles')).json()) as { administrator?: string }).administrator;
  expect(sent, 'the server names its administrators’ role').toBeTruthy();

  const addRole = async (p: Page) => {
    await p.goto('about:blank');
    await p.goto(`${MODELS}#/analysis/SaaS`);
    await p.getByRole('main').getByRole('button', { name: 'Add', exact: true }).click();
    await p.getByRole('menuitem', { name: 'Role', exact: true }).click();
    return p.getByRole('main').getByRole('alert').filter({ hasText: 'administrators included' });
  };
  const warning = await addRole(page);
  await expect(warning.getByRole('button', { name: `Add ${sent} with Everything` })).toBeVisible();
  await evidence(page, 'CWBA-499', 'administrators-role');

  // a server whose administrators' role has another name: the button follows it
  await page.route('**/plugin/studio-models/api/analysis/roles', async (route) => {
    const body = (await (await route.fetch()).json()) as { roles: string[] };
    await route.fulfill({ json: { roles: [...body.roles, 'Site Admins'], administrator: 'Site Admins' } });
  });
  const renamed = await addRole(page);
  await expect(renamed.getByRole('button', { name: 'Add Site Admins with Everything' })).toBeVisible();
  // nothing was saved: the model is left as it was
});

for (const theme of ['dark', 'light'] as const) {
  test(`New model has readable text on the accent colour (${theme})`, { tag: ['@MOD-04', '@CWBA-1092'] }, async ({ page }) => {
    await page.emulateMedia({ colorScheme: theme });
    await page.goto(MODELS);
    const button = page.getByRole('button', { name: 'New model' });
    expect(await contrast(button)).toBeGreaterThanOrEqual(4.5);
    if (theme === 'light') expect(await button.evaluate((e) => getComputedStyle(e).color)).toBe('rgb(255, 255, 255)');
    await evidence(page, 'CWBA-1092', `models-new-model-${theme}`);
  });
}

test('an approved connection deleted and made again is not approved until an administrator approves it again', { tag: ['@MOD-05', '@CWBA-1296'] }, async ({ page, browser, server, newUser }) => {
  test.setTimeout(180_000);
  const name = `${PREFIX}-cwba1296 ${Date.now().toString(36)}`;
  const saas = (await (await page.request.get(`${CONNECTIONS}/SaaS`, { headers: { Accept: 'application/json' } })).json()) as Record<string, unknown>;
  const make = async () => {
    const { id: _id, ...copy } = saas;
    const r = await write(page.request, 'put', `${CONNECTIONS}/${encodeURIComponent(name)}`, { data: { ...copy, name, password: '' } });
    expect(r.ok(), `make ${name}: ${r.status()}`).toBe(true);
    return ((await (await page.request.get(`${CONNECTIONS}/${encodeURIComponent(name)}`, { headers: { Accept: 'application/json' } })).json()) as { id: string }).id;
  };
  const offered = async (p: Page) => {
    await p.goto('about:blank');
    await p.goto(`${MODELS}#/metadata`);
    await p.getByRole('button', { name: 'New metadata model' }).click();
    const options = p.getByRole('dialog', { name: 'New metadata model' }).getByRole('combobox', { name: 'Connection' }).getByRole('option');
    await expect(options.first()).toBeAttached({ timeout: 30_000 });
    const names = (await options.allTextContents()).map((t) => t.trim());
    await p.keyboard.press('Escape');
    return names;
  };
  let user: Page | undefined;
  try {
    const first = await make();
    // approve it for reports, as the Connections page's switch does
    const approve = async () => {
      const list = await page.request.get(SOURCES, { headers: { Accept: 'application/json' } });
      const { approved } = (await list.json()) as { approved: { sql: { name: string; label: string; id: string }[]; olap: unknown[] } };
      return write(page.request, 'put', SOURCES, {
        data: { sql: [...approved.sql, { name, label: name, id: first }], olap: approved.olap },
        headers: list.headers()['etag'] ? { 'If-Match': list.headers()['etag']! } : {},
      });
    };
    // 409: someone else saved the list in between (CWBA-1283); read it again and add to theirs
    let saved = await approve();
    if (saved.status() === 409) saved = await approve();
    expect(saved.ok(), `approve ${name}: ${saved.status()}`).toBe(true);

    user = await roleUser(browser, newUser, 'Power User');
    expect(await offered(user), 'approved: offered to a user').toContain(name);
    await evidence(user, 'CWBA-1296', 'approved-offered');

    // deleted and made again with the same name: a new connection, not approved
    await server.deleteConnection(name);
    const second = await make();
    expect(second).not.toBe(first);
    expect(await offered(user), 'made again: not offered').not.toContain(name);
    const theirs = (await (await user.request.get(SOURCES, { headers: { Accept: 'application/json' } })).json()) as { approved: { sql: { name: string }[] } };
    expect(theirs.approved.sql.map((s) => s.name), 'nor approved in Studio Reporting').not.toContain(name);
    await evidence(user, 'CWBA-1296', 'remade-not-offered');
  } finally {
    await user?.context().close();
    await server.disallowInReports(name);
    await server.deleteConnection(name);
  }
});
