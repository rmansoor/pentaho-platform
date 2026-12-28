/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { randomBytes } from 'node:crypto';
import type { APIRequestContext, Page } from '@playwright/test';
import { pathId } from '../../e2e/support';
import type { AdminApi } from '../support/admin-api';
import { expect, test as base, type RoleApi } from '../support/fixtures';

/*
 * CWBA-983: Studio Models on a real server, on the Retail connection.
 *
 * The models plugin (rmansoor/pentaho-studio-models) is in a private repository, so the nightly run on GitHub can't
 * install it: these tests skip there, with the reason, and run locally (server.sh with the plugin zip in its plugins
 * folder). The designer's own browser tests against a stub API are in the models repository.
 *
 * Each test makes its own model and removes it afterwards. As elsewhere, no figure is typed in: a model built here is
 * compared with the Retail sample model, which reads the same table.
 */

const MODELS = '/pentaho/content/studio-models/resources/web/index.html';
const CATALOGS = '/pentaho/plugin/data-access/api/datasource/analysis/catalog';
const DOMAINS = '/pentaho/plugin/data-access/api/datasource/metadata/domain';
const REPORTING = '/pentaho/api/repos/studio-reporting/reporting.new?type=designer';
const NOT_INSTALLED = 'The Studio Models plugin is not installed on this server (its repository is private; see the README)';
const FOLDER = '/public/e2e-a983';

const BUILT = 'E2E Models a983';
const ROLES = 'E2E Models a983 roles';
const DOMAIN = 'E2E Models a983 domain';
const WEB_ONLY = 'e2e-a983-web';

const money = (text: string) => Number(text.replace(/[^0-9.-]/g, ''));
const edit = (path: string) => `/pentaho/api/repos/${pathId(path)}/xview.edit`;

/**
 * CWBA-1076: a model published or removed outside Studio Models isn't seen by analyses until the OLAP cache is
 * refreshed. Refresh it after the tests publish or remove one; remove once CWBA-1076 is fixed.
 */
async function refreshOlapList(admin: AdminApi) {
  const response = await admin.request.get('/pentaho/api/system/refresh/mondrianSchemaCache');
  expect(response.ok(), `refresh the OLAP cache: ${response.status()}`).toBe(true);
}

async function catalogIds(api: APIRequestContext) {
  return (await api.get('/pentaho/plugin/data-access/api/datasource/analysis/ids', { headers: { Accept: 'application/json' } })).text();
}

async function removeModel(admin: AdminApi, name: string) {
  if ((await catalogIds(admin.request)).includes(name)) await admin.write('delete', `${CATALOGS}/${encodeURIComponent(name)}`);
}

async function removeDomain(admin: AdminApi, name: string) {
  const ids = await (await admin.request.get('/pentaho/plugin/data-access/api/datasource/metadata/ids')).text();
  if (ids.includes(`${name}.xmi`)) await admin.write('delete', `${DOMAINS}/${encodeURIComponent(`${name}.xmi`)}`);
}

/** A small model on Retail's order lines: Net Sales by Channel, published as is (no roles). */
async function publishSmallModel(admin: AdminApi, name: string) {
  const schema = `<?xml version="1.0" encoding="UTF-8"?>
<Schema name="${name}">
  <Cube name="Sales">
    <Table name="ORDER_LINE"/>
    <Dimension name="Channel">
      <Hierarchy hasAll="true">
        <Level name="Channel" column="CHANNEL" type="String" uniqueMembers="true"/>
      </Hierarchy>
    </Dimension>
    <Measure name="Net Sales" column="LINE_TOTAL" aggregator="sum" formatString="#,##0"/>
  </Cube>
</Schema>`;
  const r = await admin.write('put', `${CATALOGS}/${encodeURIComponent(name)}`, {
    multipart: {
      uploadInput: { name: 'e2e.mondrian.xml', mimeType: 'text/xml', buffer: Buffer.from(schema) },
      overwrite: 'true', xmlaEnabledFlag: 'false', parameters: 'DataSource=Retail;EnableXmla=false',
    },
  });
  expect(r.ok(), `publish ${name}: ${r.status()}`).toBe(true);
}

/** A saved analysis of Net Sales by Channel on `catalog` (cube Sales). */
const analysis = (title: string, catalog: string) => ({
  version: 1, kind: 'analysis', title, catalog, cube: 'Sales',
  rows: [{ level: '[Channel].[Channel]', hierarchy: '[Channel]', caption: 'Channel' }], columns: [],
  measures: [{ id: 'm1', kind: 'base', base: '[Measures].[Net Sales]', caption: 'Net Sales' }],
  filters: [], view: 'table',
  options: { showEmpty: false, grandTotalRows: true, grandTotalCols: false, legend: 'top', dataLabels: false, palette: 'studio', emptyCellText: '-', autoRefresh: true },
});

async function put(api: Pick<RoleApi, 'write'>, path: string, body: unknown) {
  const r = await api.write('put', `/pentaho/api/repo/files/${pathId(path)}`, {
    headers: { 'Content-Type': 'text/plain' }, data: JSON.stringify(body),
  });
  expect(r.status(), `save ${path}`).toBe(200);
}

/** An analysis's table as label → first number, read in one go (the table re-renders after each change). */
async function pivotRows(page: Page): Promise<Map<string, number>> {
  const table = page.getByRole('main').getByRole('table');
  await expect(table.getByRole('rowheader', { name: 'Grand total' })).toBeVisible({ timeout: 60_000 });
  const read = await table.locator('tbody tr').evaluateAll((trs) =>
    trs.map((tr) => [tr.querySelector('th')?.textContent?.trim() ?? '', tr.querySelector('td')?.textContent ?? ''] as const));
  return new Map(read.filter(([label]) => label).map(([label, cell]) => [label, money(cell)]));
}

/** Signs `user` in through the login page, once (a refused sign-in is not retried: it counts towards the lock-out). */
async function signIn(page: Page, user: string, secret: string) {
  await page.goto('/pentaho/Login?local=1');
  await page.locator('input[name="j_username"]').fill(user);
  await page.locator('input[name="j_password"]').fill(secret);
  await page.keyboard.press('Enter');
  await page.waitForURL((url) => !url.pathname.endsWith('/Login') || url.search.includes('login_error'), { timeout: 30_000 });
  expect(page.url(), `the sign-in of ${user}`).not.toMatch(/login_error|\/Login$/);
}

/** The designer's save, and its message. Saving a model also drops the server's cached copy, which takes a while. */
async function saveModel(page: Page, name: string, button: 'Save model' | 'Save' = 'Save') {
  await page.getByRole('banner').getByRole('button', { name: button, exact: true }).click();
  await expect(page.getByText(`Saved ${name}. Analyses use it from now on.`)).toBeVisible({ timeout: 90_000 });
  await expect(page.getByRole('banner').getByRole('button', { name: 'Save', exact: true })).toBeDisabled();
}

const treeItem = (page: Page, name: RegExp) => page.getByRole('tree', { name: 'Model structure' }).getByRole('treeitem', { name });

/** Whether the server has the plugin. A missing plugin's page answers 200 with an empty page, so its list decides. */
async function hasModels(admin: AdminApi): Promise<boolean> {
  const r = await admin.request.get('/pentaho/api/plugin-manager/v1/installed', { headers: { Accept: 'application/json' } });
  expect(r.ok(), `installed plugins: ${r.status()}`).toBe(true);
  return ((await r.json()) as { plugins: Array<{ id: string }> }).plugins.some((p) => p.id === 'studio-models');
}

/** `folder`: /public/e2e-a983, for the analyses the tests open; removed after the test. */
const test = base.extend<{ folder: string }>({
  folder: async ({ admin }, use) => {
    await admin.server.deleteFile(FOLDER);
    await admin.server.createFolder(FOLDER);
    await use(FOLDER);
    await admin.server.deleteFile(FOLDER);
  },
});

test.describe('Studio Models', { tag: ['@CWBA-983'] }, () => {
  test.beforeEach(async ({ admin }) => test.skip(!(await hasModels(admin)), NOT_INSTALLED));

  test('a model is built from a table, saved, changed and saved again (with its history), and analyses use it', async ({ adminPage: page, admin, folder }) => {
    test.setTimeout(300_000);
    await removeModel(admin, BUILT);
    await refreshOlapList(admin);
    try {
      // a new model on Retail
      await page.goto(`${MODELS}#/`);
      await expect(page.getByRole('heading', { name: 'Models', level: 1 })).toBeVisible();
      await expect(page.getByRole('list', { name: 'For analyses' }).getByRole('link', { name: /^Retail/ })).toBeVisible();
      await page.getByRole('button', { name: 'New model' }).click();
      const create = page.getByRole('dialog', { name: 'New analysis model' });
      await create.getByRole('textbox', { name: /^Name/ }).fill(BUILT);
      await create.getByRole('combobox', { name: 'Connection' }).selectOption('Retail');
      await create.getByRole('button', { name: 'Create' }).click();
      await expect(page.getByRole('banner')).toContainText('New analysis model, not saved yet');

      // a cube from the order lines: one measure (the line total) and the channel
      await page.getByRole('tab', { name: 'Tables' }).click();
      await page.getByRole('button', { name: 'Actions for ORDER_LINE' }).click();
      await page.getByRole('menuitem', { name: /New cube from this table/ }).click();
      const wizard = page.getByRole('dialog', { name: 'New cube from ORDER_LINE' });
      await wizard.getByRole('textbox', { name: 'Cube name' }).fill('Sales');
      const measures = wizard.getByRole('group', { name: 'Measures' });
      await expect(measures.getByRole('checkbox', { name: 'LINE_TOTAL', exact: true })).toBeChecked();
      for (const name of ['QUANTITY', 'UNIT_PRICE', 'DISCOUNT_AMT', 'LINE_COST', 'RETURNED', 'Row count']) {
        await measures.getByRole('checkbox', { name, exact: true }).uncheck();
      }
      await expect(measures.getByRole('checkbox', { name: 'LINE_TOTAL', exact: true })).toBeChecked();
      for (const box of await wizard.getByRole('group', { name: 'Dimensions from related tables' }).getByRole('checkbox', { name: /^Add a dimension/ }).all()) {
        await box.uncheck();
      }
      await wizard.getByRole('group', { name: "Dimensions from this table's own columns" }).getByRole('button', { name: 'CHANNEL' }).click();
      await wizard.getByRole('button', { name: 'Create cube' }).click();
      await page.getByRole('tab', { name: 'Model', exact: true }).click();
      await expect(treeItem(page, /^Line Total Sum/)).toBeVisible();
      await expect(treeItem(page, /^Collapse Channel/)).toBeVisible();

      await saveModel(page, BUILT, 'Save model');
      await expect(page).toHaveURL(new RegExp(`#/analysis/${encodeURIComponent(BUILT)}$`));
      expect(await catalogIds(admin.request)).toContain(BUILT);

      // changed: the measure renamed everywhere, and saved again
      await treeItem(page, /^Line Total Sum/).getByText('Line Total', { exact: true }).click();
      const inspector = page.getByRole('main');
      await inspector.getByRole('textbox', { name: 'New name' }).fill('Net Sales');
      await inspector.getByRole('button', { name: 'Rename', exact: true }).click();
      await expect(treeItem(page, /^Net Sales Sum/)).toBeVisible();
      await expect(page.getByRole('banner')).toContainText('unsaved changes');
      await saveModel(page, BUILT);

      // the history has both versions, and says what changed
      await page.getByRole('banner').getByRole('button', { name: 'History' }).click();
      const history = page.getByRole('dialog', { name: `History of ${BUILT}` });
      await expect(history.getByRole('list', { name: 'Versions' }).getByRole('listitem')).toHaveCount(2);
      const changes = history.getByRole('region', { name: 'Cube Sales' }).getByRole('listitem');
      await expect(changes).toHaveText([/^Removed\s*Measure Line Total$/, /^Added\s*Measure Net Sales$/]);
      await history.getByRole('button', { name: 'Close' }).first().click();

      // analyses use it: the same numbers as the Retail sample model, which reads the same table
      await put(admin, `${folder}/built.xview`, analysis('E2E built', BUILT));
      await put(admin, `${folder}/retail.xview`, analysis('E2E retail', 'Retail'));
      await page.goto(edit(`${folder}/built.xview`));
      const built = await pivotRows(page);
      await page.goto(edit(`${folder}/retail.xview`));
      const retail = await pivotRows(page);
      expect([...built.keys()]).toEqual(['Store', 'Web', 'Grand total']);
      expect(built).toEqual(retail);
    } finally {
      await removeModel(admin, BUILT);
      await refreshOlapList(admin);
    }
  });

  test('roles: a role that hides a member is warned about totals, saved, and its people see only the rest', async ({ adminPage: page, admin, browser, folder }) => {
    test.setTimeout(300_000);
    const user = 'e2e-a983-web-user';
    const secret = `E2e-${randomBytes(12).toString('base64url')}-1`;
    await removeModel(admin, ROLES);
    await admin.server.deleteUser(user);
    await admin.server.deleteRole(WEB_ONLY);
    const context = await browser.newContext();
    try {
      await admin.write('put', `/userroledao/createRole?roleName=${WEB_ONLY}`);
      await admin.makeUser(user, secret, [WEB_ONLY]);
      await publishSmallModel(admin, ROLES);

      await page.goto(`${MODELS}#/analysis/${encodeURIComponent(ROLES)}`);
      await treeItem(page, new RegExp(`^${ROLES}`)).getByText(ROLES, { exact: true }).click();
      await page.getByRole('main').getByRole('button', { name: 'Add', exact: true }).click();
      await page.getByRole('menuitem', { name: 'Role', exact: true }).click();

      const role = page.getByRole('main');
      const platformRole = role.getByRole('combobox', { name: 'Platform role' });
      await platformRole.fill(WEB_ONLY);
      await page.keyboard.press('Escape');
      await platformRole.blur();
      await expect(role.getByRole('heading', { name: WEB_ONLY, level: 2 })).toBeVisible();
      await expect(role.getByText(/The server has no role named/)).toHaveCount(0);
      await role.getByRole('combobox', { name: 'Default for every cube' }).selectOption('Everything');
      await role.getByRole('button', { name: 'Sales', exact: true }).click();
      await role.getByRole('combobox', { name: 'Access to [Channel]' }).selectOption('Custom');
      await role.getByRole('button', { name: 'Find', exact: true }).click();
      await role.getByRole('combobox', { name: 'Access to Store' }).selectOption('Hidden', { timeout: 60_000 });

      // totals over all members would give the hidden member away
      const totalsWarning = role.getByRole('alert').filter({ hasText: 'With totals over all members, [Channel].[Store] can be worked out' });
      await role.getByRole('combobox', { name: 'Totals for [Channel]' }).selectOption('All members (full)');
      await expect(totalsWarning).toBeVisible();
      await role.getByRole('combobox', { name: 'Totals for [Channel]' }).selectOption('Visible members only (partial)');
      await expect(totalsWarning).toHaveCount(0);

      // once a model has roles, the administrators need one too
      const adminNotice = role.getByRole('alert').filter({ hasText: "Once a model has roles, people with none of them can't open it" });
      await expect(adminNotice).toBeVisible();
      await adminNotice.getByRole('button', { name: /^Add .* with Everything$/ }).click();
      await expect(adminNotice).toHaveCount(0);

      await saveModel(page, ROLES);
      const saved = await (await admin.request.get(`${CATALOGS}/${encodeURIComponent(ROLES)}`)).text();
      expect(saved).toMatch(new RegExp(`<Role name="${WEB_ONLY}">[\\s\\S]*rollupPolicy="partial"[\\s\\S]*<MemberGrant member="\\[Channel\\]\\.\\[Store\\]" access="none"/>`));
      expect(saved).toMatch(/<Role name="Administrator">\s*<SchemaGrant access="all"\/>/);

      await refreshOlapList(admin);
      // the administrator sees every channel; the role's user sees only Web, and the total is Web's
      const path = `${folder}/roles.xview`;
      await put(admin, path, analysis('E2E roles', ROLES));
      await page.goto(edit(path));
      const all = await pivotRows(page);
      expect([...all.keys()]).toEqual(['Store', 'Web', 'Grand total']);
      const theirs = await context.newPage();
      await signIn(theirs, user, secret);
      await theirs.goto(edit(path));
      const mine = await pivotRows(theirs);
      expect([...mine.keys()]).toEqual(['Web', 'Grand total']);
      expect(mine.get('Grand total')).toBe(all.get('Web'));
    } finally {
      await context.close();
      await removeModel(admin, ROLES);
      await admin.server.deleteUser(user);
      await admin.server.deleteRole(WEB_ONLY);
      await refreshOlapList(admin);
    }
  });

  test('a metadata model made from a table is saved for everyone to read, and a report is made on it', async ({ adminPage: page, userPage, admin, folder: _ }) => {
    test.setTimeout(240_000);
    await removeDomain(admin, DOMAIN);
    try {
      await page.goto(`${MODELS}#/metadata`);
      await page.getByRole('button', { name: 'New metadata model' }).click();
      const create = page.getByRole('dialog', { name: 'New metadata model' });
      await create.getByRole('textbox', { name: /^Name/ }).fill(DOMAIN);
      await create.getByRole('combobox', { name: 'Connection' }).selectOption('Retail');
      await create.getByRole('checkbox', { name: 'ORDER_LINE' }).check();
      await create.getByRole('button', { name: 'Open in the designer' }).click();
      await expect(page.getByRole('banner')).toContainText('not saved yet');
      // readable by every signed-in user
      await page.getByRole('main').getByRole('combobox', { name: 'Add a role' }).selectOption('Authenticated');
      await page.getByRole('banner').getByRole('button', { name: 'Save…' }).click();
      const save = page.getByRole('dialog', { name: 'Save the new model' });
      await expect(save.getByRole('status')).toContainText('the role Authenticated');
      await save.getByRole('button', { name: 'Save', exact: true }).click();
      await expect(page).toHaveURL(new RegExp(`#/metadata/${encodeURIComponent(`${DOMAIN}.xmi`)}$`), { timeout: 60_000 });
      await expect(page.getByRole('banner')).toContainText('Metadata domain');

      // the analyst makes a Quick report on it: the channels add up to the total
      await userPage.goto(REPORTING);
      await userPage.getByRole('button', { name: 'New report' }).first().click();
      const report = userPage.getByRole('dialog', { name: 'New report' });
      await report.getByRole('radio', { name: /^Quick report/ }).check();
      await report.getByRole('region', { name: 'Data' }).getByRole('group', { name: DOMAIN }).getByRole('option').first().click();
      const fields = report.getByRole('group', { name: 'Fields' });
      await fields.getByLabel('Channel', { exact: true }).check();
      await fields.getByLabel('Line Total', { exact: true }).check();
      await report.getByRole('button', { name: 'Create report' }).click();
      const table = userPage.getByRole('main').getByRole('table');
      await expect(table.getByRole('cell', { name: 'Grand total' })).toBeVisible({ timeout: 60_000 });
      const rows = await table.locator('tbody tr').evaluateAll((trs) =>
        trs.map((tr) => [...tr.querySelectorAll('td,th')].map((c) => c.textContent?.trim() ?? '')));
      const byName = new Map(rows.filter((r) => r.length >= 2 && r.at(-1)).map((r) => [r[0]!, money(r.at(-1)!)]));
      expect(byName.has('Store') && byName.has('Web')).toBe(true);
      expect(Math.abs(byName.get('Store')! + byName.get('Web')! - byName.get('Grand total')!)).toBeLessThanOrEqual(1);
    } finally {
      await removeDomain(admin, DOMAIN);
    }
  });

  test('columns get readable names', async ({ adminPage: page, folder: _ }) => {
    test.info().annotations.push({ type: 'bug', description: 'CWBA-1079' });
    test.fail(true, 'CWBA-1079: DISCOUNT_AMT is named "Dis Count Amt"');
    // nothing is saved: the designer only shows what it would make
    await page.goto(`${MODELS}#/metadata`);
    await page.getByRole('button', { name: 'New metadata model' }).click();
    const create = page.getByRole('dialog', { name: 'New metadata model' });
    await create.getByRole('textbox', { name: /^Name/ }).fill('E2E names');
    await create.getByRole('combobox', { name: 'Connection' }).selectOption('Retail');
    await create.getByRole('checkbox', { name: 'ORDER_LINE' }).check();
    await create.getByRole('button', { name: 'Open in the designer' }).click();
    await page.getByRole('button', { name: /^Order Line \d+$/ }).click();
    const columns = page.getByRole('main').getByRole('list');
    await expect(columns.getByRole('button', { name: 'Line Total', exact: true })).toBeVisible();
    await expect(columns.getByRole('button', { name: 'Discount Amt', exact: true })).toBeVisible({ timeout: 5_000 });
  });

  test('without the Publish permission, Studio Models says so and lists nothing', async ({ noRightsPage: page, folder: _ }) => {
    await page.goto(`${MODELS}#/`);
    await expect(page.getByText("You can't design analysis models")).toBeVisible();
    await expect(page.getByText('Designing models needs the Publish permission. Ask an administrator.')).toBeVisible();
    await expect(page.getByRole('list', { name: 'For analyses' })).toHaveCount(0);
  });
});
