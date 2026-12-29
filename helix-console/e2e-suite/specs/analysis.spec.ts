/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { randomBytes } from 'node:crypto';
import type { Locator, Page } from '@playwright/test';
import { pathId } from '../../e2e/support';
import type { AdminApi } from '../support/admin-api';
import { expect, test as base, ACCOUNTS, type RoleApi } from '../support/fixtures';

/*
 * CWBA-981: Studio Analysis on a real server, on the retail sample cube (Retail / Sales).
 *
 * As in the dashboards tests, no figure is typed in: each check compares the analysis with itself (rows add up to the
 * grand total, a filtered total equals its member's row, the saved file shows the numbers it showed before saving).
 * Show details and roles use a copy of the Retail model with a role that sees only the Web channel (and one for the
 * administrators that sees everything), published for the test and removed after it.
 */

const ANALYST = ACCOUNTS.analyst.user;
const NEW = '/pentaho/api/repos/analytics-studio/studio.new?type=analysis';
const OLAP = '/pentaho/plugin/analytics-studio/api/olap';
const CATALOGS = '/pentaho/plugin/data-access/api/datasource/analysis/catalog';
/** The copy of the Retail model with a role, and the server role it maps to (one to one, by name). */
const ROLE_CATALOG = 'E2E Retail Roles';
const WEB_ONLY = 'e2e-a981-web';

const edit = (path: string) => `/pentaho/api/repos/${pathId(path)}/xview.edit`;
const money = (text: string) => Number(text.replace(/[^0-9.-]/g, ''));
const unique = (name: string) => `${name} ${Date.now().toString(36)}`;
const escape = (text: string) => text.replace(/[.*+?^${}()|[\]\\]/g, '\\$&');

/** A saved analysis of Net Sales by Channel as a table, on `catalog`, with an optional filter. */
const analysis = (title: string, catalog: string, filters: unknown[] = []) => ({
  version: 1, kind: 'analysis', title, catalog, cube: 'Sales',
  rows: [{ level: '[Channel].[Channel]', hierarchy: '[Channel]', caption: 'Channel' }], columns: [],
  measures: [{ id: 'm1', kind: 'base', base: '[Measures].[Net Sales]', caption: 'Net Sales' }],
  filters, view: 'table',
  options: { showEmpty: false, grandTotalRows: true, grandTotalCols: false, legend: 'top', dataLabels: false, palette: 'studio', emptyCellText: '-', autoRefresh: true },
});

const WEB_FILTER = {
  id: 'fchannel', kind: 'members', mode: 'include', level: '[Channel].[Channel]', hierarchy: '[Channel]', caption: 'Channel',
  members: [{ u: '[Channel].[Web]', c: 'Web' }],
};

async function put(api: Pick<RoleApi, 'write'>, path: string, body: unknown) {
  const r = await api.write('put', `/pentaho/api/repo/files/${pathId(path)}`, {
    headers: { 'Content-Type': 'text/plain' }, data: JSON.stringify(body),
  });
  expect(r.status(), `save ${path}`).toBe(200);
}

/** The Retail model with one more role, published under another name: the role sees only the Web channel. */
async function publishRoleCatalog(admin: AdminApi) {
  const download = await admin.request.get(`${CATALOGS}/Retail`);
  expect(download.ok(), `download the Retail model: ${download.status()}`).toBe(true);
  const retail = await download.text();
  // once a model has roles, people with none of them can't open it: the administrators get a role that sees everything
  const role = `  <Role name="Administrator">
    <SchemaGrant access="all"/>
  </Role>
  <Role name="${WEB_ONLY}">
    <SchemaGrant access="none">
      <CubeGrant cube="Sales" access="all">
        <HierarchyGrant hierarchy="[Channel]" access="custom" rollupPolicy="partial">
          <MemberGrant member="[Channel].[Web]" access="all"/>
        </HierarchyGrant>
      </CubeGrant>
    </SchemaGrant>
  </Role>
</Schema>`;
  const schema = retail.replace('<Schema name="Retail">', `<Schema name="${ROLE_CATALOG}">`).replace(/<\/Schema>\s*$/, role);
  expect(schema).toContain(`<Schema name="${ROLE_CATALOG}">`);
  expect(schema).toContain(WEB_ONLY);
  await admin.write('put', `${CATALOGS}/${encodeURIComponent(ROLE_CATALOG)}`, {
    multipart: {
      uploadInput: { name: 'e2e-retail-roles.mondrian.xml', mimeType: 'text/xml', buffer: Buffer.from(schema) },
      overwrite: 'true', xmlaEnabledFlag: 'false', parameters: 'DataSource=Retail;EnableXmla=false',
    },
  });
}

async function removeRoleCatalog(admin: AdminApi) {
  const ids = await admin.request.get('/pentaho/plugin/data-access/api/datasource/analysis/ids', { headers: { Accept: 'application/json' } });
  if (ids.ok() && (await ids.text()).includes(ROLE_CATALOG)) {
    await admin.write('delete', `${CATALOGS}/${encodeURIComponent(ROLE_CATALOG)}`);
  }
}

/** `folder`: a fresh folder in the analyst's home, removed after the test. */
const test = base.extend<{ folder: string }>({
  folder: async ({ admin, userApi }, use) => {
    const folder = `/home/${ANALYST}/e2e-a981`;
    await admin.server.deleteFile(folder);
    await userApi.write('put', `/pentaho/api/repo/dirs/${pathId(folder)}`);
    await use(folder);
    await admin.server.deleteFile(folder);
  },
});

/** The pivot table, with its body rows as [row header, cells]. */
const pivot = (page: Page) => page.getByRole('main').getByRole('table');

async function rows(t: Locator): Promise<Map<string, number[]>> {
  await expect(t.getByRole('rowheader', { name: 'Grand total' })).toBeVisible({ timeout: 60_000 });
  // read in one go: the table re-renders after each change, and a row counted first may be gone a moment later
  const read = await t.locator('tbody tr').evaluateAll((trs) =>
    trs.map((tr) => [tr.querySelector('th')?.textContent?.trim() ?? '', [...tr.querySelectorAll('td')].map((td) => td.textContent ?? '')] as const));
  const out = new Map<string, number[]>();
  for (const [label, cells] of read) if (label) out.set(label, cells.map(money));
  return out;
}

/** The first number of a row (NaN when the row is missing). */
const value = (r: Map<string, number[]>, label: string) => r.get(label)?.[0] ?? Number.NaN;
const sum = (values: number[]) => values.reduce((s, v) => s + v, 0);
/** The shown values are rounded to whole units: each added value may be off by up to half a unit. */
const near = (a: number, b: number, terms: number) => expect(Math.abs(a - b)).toBeLessThanOrEqual(Math.max(1, terms / 2));

/**
 * A field of the field list: the level (or measure) button, not the dimension's heading of the same name. A level's
 * name ends with its number of members once they are counted ("Channel 2").
 */
const field = (page: Page, name: string) =>
  page.getByRole('complementary').filter({ has: page.getByRole('textbox', { name: 'Find a field' }) })
    .getByRole('button', { name: new RegExp(`^${escape(name)}( \\d+)?$`) }).last();

/** The text of a repository file, as stored (the download address gives an archive). */
async function readText(admin: AdminApi, path: string) {
  const response = await admin.request.get(`/pentaho/api/repo/files/${pathId(path)}`);
  expect(response.ok(), `read ${path}: ${response.status()}`).toBe(true);
  return (await response.text()).replace(/^\uFEFF/, '');
}

/** The models Studio Analysis lists for `admin`, by name. */
async function listedCatalogs(admin: AdminApi): Promise<Set<string>> {
  const response = await admin.request.get(`${OLAP}/cubes`, { timeout: 60_000 });
  expect(response.ok(), `list the cubes: ${response.status()}`).toBe(true);
  return new Set(((await response.json()) as { catalog: string }[]).map((c) => c.catalog));
}

/** The layout's zone items (Rows, Columns, Measures, Filters) as the buttons' names. */
const layout = (page: Page) => page.getByRole('complementary').filter({ hasText: 'Measures' }).filter({ hasText: 'Filters' }).last();

/** Signs `user` in through the login page, once (a refused sign-in is not retried: it counts towards the lock-out). */
async function signIn(page: Page, user: string, secret: string) {
  await page.goto('/pentaho/Login?local=1');
  await page.locator('input[name="j_username"]').fill(user);
  await page.locator('input[name="j_password"]').fill(secret);
  await page.keyboard.press('Enter');
  await page.waitForURL((url) => !url.pathname.endsWith('/Login') || url.search.includes('login_error'), { timeout: 30_000 });
  expect(page.url(), `the sign-in of ${user}`).not.toMatch(/login_error|\/Login$/);
}

async function startOnRetailSales(page: Page) {
  await page.goto(NEW);
  const picker = page.getByRole('region', { name: 'New analysis' });
  await picker.getByLabel('Search data').fill('Sales');
  // with a dataset on the server (a samples package's, CWBA-1126) the picker opens on Datasets: the model is under All data
  await picker.getByRole('listbox').or(picker.getByTestId('unusable-dataset')).first().waitFor({ timeout: 60_000 });
  const allData = picker.getByRole('tab', { name: 'All data' });
  if (await allData.isVisible()) await allData.click();
  await picker.getByRole('group', { name: 'Retail' }).getByRole('option', { name: 'Sales Data' }).click({ timeout: 60_000 });
  await picker.getByRole('button', { name: 'Start analysis' }).click();
  await expect(page.getByRole('button', { name: 'Sales analysis' })).toBeVisible();
  await expect(page.getByRole('main')).toContainText('Build your analysis');
}

/** True when the chart's canvas has drawn something (more than a handful of non-blank pixels). */
const chartDrawn = (page: Page) =>
  page.getByRole('main').locator('canvas').first().evaluate((canvas: HTMLCanvasElement) => {
    const ctx = canvas.getContext('2d');
    if (!ctx || canvas.width === 0) return false;
    const { data } = ctx.getImageData(0, 0, canvas.width, canvas.height);
    let painted = 0;
    for (let i = 3; i < data.length; i += 4) if ((data[i] ?? 0) > 0) painted++;
    return painted > 500;
  });

test.describe('Studio Analysis', { tag: ['@CWBA-981'] }, () => {
  test('two first loads of the model list at the same time both answer (CWBA-1072)', async ({ admin, userApi }) => {
    // the refresh empties the server's catalog list; two requests then fill it at once, as the New analysis page does
    const refresh = await admin.request.get('/pentaho/api/system/refresh/mondrianSchemaCache');
    expect(refresh.ok(), `refresh the OLAP cache: ${refresh.status()}`).toBe(true);
    const [mine, theirs] = await Promise.all([
      admin.request.get(`${OLAP}/cubes`, { timeout: 60_000 }),
      userApi.request.get(`${OLAP}/cubes`, { timeout: 60_000 }),
    ]);
    expect([mine.status(), theirs.status()]).toEqual([200, 200]);
    const catalogs = (r: unknown) => new Set((r as { catalog: string }[]).map((c) => c.catalog));
    expect(catalogs(await theirs.json())).toContain('Retail');
    expect(catalogs(await mine.json())).toContain('Retail');
  });

  test('an analysis is built from a model: pivot, keep only a member, a chart, saved and opened again @smoke', async ({ userPage: page, admin }) => {
    test.setTimeout(180_000);
    const file = `/home/${ANALYST}/e2e-a981 build.xview`;
    await admin.server.deleteFile(file);
    try {
      await startOnRetailSales(page);
      await field(page, 'Net Sales').dblclick();
      await field(page, 'Channel').dblclick();
      const table = pivot(page);
      const byChannel = await rows(table);
      const total = value(byChannel, 'Grand total');
      const web = value(byChannel, 'Web');
      expect([...byChannel.keys()]).toEqual(['Store', 'Web', 'Grand total']);
      near(value(byChannel, 'Store') + web, total, 2);

      // pivot: the loyalty tiers across the top; the Web row's tiers add up to its total
      await field(page, 'Loyalty Tier').locator('xpath=..').getByRole('button', { name: 'Field actions' }).click();
      await page.getByRole('menuitem', { name: 'Add to columns' }).click();
      await expect(table.getByRole('columnheader', { name: 'Platinum' })).toBeVisible({ timeout: 60_000 });
      const tiers = (await rows(table)).get('Web')!;
      expect(tiers.length).toBeGreaterThan(1);
      near(sum(tiers), web, tiers.length);

      // keep only Web: the filter is shown in words, and the grand total is the Web row's
      await table.getByRole('rowheader', { name: 'Web', exact: true }).click({ button: 'right' });
      await page.getByRole('menuitem', { name: 'Keep only Web' }).click();
      await expect(page.getByRole('main').getByRole('button', { name: 'Channel is Web' })).toBeVisible();
      await expect(page.getByRole('main')).toContainText(/(^|\D)1 row ×/, { timeout: 60_000 });
      // CWBA-1242: one change sends several queries, and the table is drawn after each answer: the grand total row can
      // show 0 for a moment before the last one. Wait for the rows and the total together, not one read.
      await expect.poll(async () => {
        const r = await rows(table);
        return [[...r.keys()], r.get('Grand total')];
      }, { timeout: 60_000 }).toEqual([['Web', 'Grand total'], tiers]);

      // a column chart
      await page.getByRole('button', { name: 'Chart', exact: true }).click();
      await page.getByRole('dialog', { name: 'Chart' }).getByRole('radio', { name: 'Column', exact: true }).click();
      await expect(page.getByRole('banner').getByRole('button', { name: 'Column', exact: true })).toBeVisible();
      await expect.poll(() => chartDrawn(page), { timeout: 30_000 }).toBe(true);

      // the first save asks where; the editor then shows the file's path
      await page.getByRole('button', { name: 'Save (Ctrl+S)' }).click();
      const save = page.getByRole('dialog', { name: 'Save analysis as' });
      await expect(save.getByRole('treeitem', { name: 'Home' })).toHaveAttribute('aria-selected', 'true');
      await save.getByRole('textbox', { name: 'File name' }).fill('e2e-a981 build');
      await save.getByRole('button', { name: 'Save', exact: true }).click();
      await expect(save).toBeHidden();
      await expect(page.getByRole('banner')).toContainText(file);
      await expect(page).toHaveURL(/xview\.edit/);

      // opened again: the same layout, chart and numbers
      const again = await page.context().newPage();
      await again.goto(edit(file));
      await expect(again.getByRole('banner').getByRole('button', { name: 'Column', exact: true })).toBeVisible({ timeout: 60_000 });
      const zones = layout(again);
      await expect(zones.getByRole('button', { name: 'Channel', exact: true })).toBeVisible();
      await expect(zones.getByRole('button', { name: 'Loyalty Tier', exact: true })).toBeVisible();
      await expect(zones.getByRole('button', { name: 'Net Sales', exact: true })).toBeVisible();
      await expect(zones.getByRole('button', { name: 'Channel is Web', exact: true })).toBeVisible();
      await expect.poll(() => chartDrawn(again), { timeout: 30_000 }).toBe(true);
      await again.getByRole('button', { name: 'Table', exact: true }).click();
      await expect.poll(async () => (await rows(pivot(again))).get('Web'), { timeout: 60_000 }).toEqual(tiers);
      await again.close();
    } finally {
      await admin.server.deleteFile(file);
    }
  });

  test('roles in the model: a role that sees one channel gets only its rows, in the table and in Show details', async ({ browser, adminPage, admin }) => {
    test.setTimeout(240_000);
    // a user of its own, made with the role: roles are read at sign-in, so a role given to a signed-in account is not
    // seen until it signs in again
    const user = 'e2e-a981-web-user';
    const secret = `E2e-${randomBytes(12).toString('base64url')}-1`;
    const folder = '/public/e2e-a981-roles';
    const path = `${folder}/e2e-a981 roles.xview`;
    await removeRoleCatalog(admin);
    await admin.server.deleteFile(folder);
    await admin.server.deleteUser(user);
    await admin.server.deleteRole(WEB_ONLY);
    const context = await browser.newContext();
    try {
      await admin.write('put', `/userroledao/createRole?roleName=${WEB_ONLY}`);
      await admin.makeUser(user, secret, [WEB_ONLY]);
      await publishRoleCatalog(admin);
      // CWBA-1076: a model published through Data Sources is listed at once, without a refresh of the OLAP cache
      expect(await listedCatalogs(admin)).toContain(ROLE_CATALOG);
      await admin.server.createFolder(folder);
      await put(admin, path, analysis('E2E roles', ROLE_CATALOG));

      // the administrators' role sees every channel
      await adminPage.goto(edit(path));
      const all = await rows(pivot(adminPage));
      expect([...all.keys()]).toEqual(['Store', 'Web', 'Grand total']);
      const web = value(all, 'Web');

      // the Web-only role sees Web only, and the total is Web's
      const page = await context.newPage();
      await signIn(page, user, secret);
      await page.goto(edit(path));
      const table = pivot(page);
      const mine = await rows(table);
      expect([...mine.keys()]).toEqual(['Web', 'Grand total']);
      expect(value(mine, 'Grand total')).toBe(web);

      // Show details of the grand total lists only Web rows
      await table.getByRole('row').filter({ has: page.getByRole('rowheader', { name: 'Grand total' }) }).getByRole('cell').first()
        .click({ button: 'right' });
      await page.getByRole('menuitem', { name: 'Show details (drill-through)' }).click();
      const details = page.getByRole('dialog', { name: 'Details' });
      const listed = details.getByRole('table').getByRole('rowgroup').nth(1).getByRole('row');
      await expect(listed.first()).toBeVisible({ timeout: 90_000 });
      await expect(details.getByRole('table').getByRole('columnheader').first()).toHaveText('Channel');
      const channels = await listed.evaluateAll((trs) => trs.map((tr) => tr.querySelector('td')?.textContent?.trim()));
      expect(channels.length).toBeGreaterThan(0);
      expect(new Set(channels)).toEqual(new Set(['Web']));
    } finally {
      await context.close();
      await admin.server.deleteFile(folder);
      await removeRoleCatalog(admin);
      await admin.server.deleteUser(user);
      await admin.server.deleteRole(WEB_ONLY);
    }
    // CWBA-1076: and a removed one leaves the list at once
    expect(await listedCatalogs(admin)).not.toContain(ROLE_CATALOG);
  });

  test('a saved analysis is scheduled as CSV with other values for its filter, and the run writes them', async ({ userPage: page, admin, userApi, folder }) => {
    test.setTimeout(240_000);
    const name = unique('e2e a981 csv');
    const output = `${folder}/output`;
    try {
      const written = await scheduleAndRun(page, admin, userApi, folder, name);
      const lines = (await readText(admin, `${output}/${written}`)).trim().split(/\r?\n/);
      expect(lines[0]).toMatch(/^"?Channel"?,"?Net Sales"?$/);
      const labels = lines.slice(1).map((l) => l.split(',')[0]?.replaceAll('"', ''));
      expect(labels).toEqual(['Store', 'Web', 'Grand total']);
    } finally {
      await admin.server.deleteSchedules(name);
    }
  });

  test('a scheduled CSV output downloads with its content for an administrator', async ({ userPage: page, admin, userApi, folder }) => {
    // CWBA-1077 (fixed): .csv had no mime type, so the exporter left the file out
    test.setTimeout(240_000);
    const name = unique('e2e a981 download');
    try {
      const written = await scheduleAndRun(page, admin, userApi, folder, name);
      const path = `${folder}/output/${written}`;
      const stored = await readText(admin, path);
      expect(stored.length).toBeGreaterThan(0);
      // as the console's Files page downloads one file, by an administrator
      const download = await admin.request.get(`/pentaho/api/repo/files/${pathId(path)}/download?withManifest=false`);
      expect(download.status()).toBe(200);
      expect((await download.body()).toString('utf8').replace(/^\uFEFF/, '')).toBe(stored);
    } finally {
      await admin.server.deleteSchedules(name);
    }
  });

  test('an open menu closes when you click in the Studio editor under it, or press Escape there (CWBA-1095)', async ({ userPage: page, userApi, folder }) => {
    const path = `${folder}/e2e-a981 menus.xview`;
    await put(userApi, path, analysis('E2E menus', 'Retail'));
    await page.goto(`/pentaho/console/view?path=${encodeURIComponent(path)}`);
    const editor = page.frameLocator('main iframe').first();
    await expect(editor.getByRole('table').first()).toBeVisible({ timeout: 90_000 });
    const tabs = page.getByRole('button', { name: /open documents?$/ });

    // a click in the editor's frame
    await tabs.click();
    await expect(page.getByRole('menu')).toBeVisible();
    await editor.locator('body').click({ position: { x: 5, y: 5 } });
    await expect(page.getByRole('menu')).toBeHidden();
    await expect(tabs).toHaveAttribute('aria-expanded', 'false');

    // Escape with the focus in the editor's frame
    await tabs.click();
    await expect(page.getByRole('menu')).toBeVisible();
    await editor.locator('body').focus();
    await editor.locator('body').press('Escape');
    await expect(page.getByRole('menu')).toBeHidden();
  });

  test('a user who can only read the folder explores a saved analysis, and saving it there is refused', async ({ noRightsPage: page, admin }) => {
    const folder = '/public/e2e-a981-read-only';
    const path = `${folder}/e2e-a981 explore.xview`;
    await admin.server.deleteFile(folder);
    try {
      await admin.server.createFolder(folder);
      await put(admin, path, analysis('E2E read only', 'Retail'));
      const before = await readText(admin, path);
      await page.goto(edit(path));
      const table = pivot(page);
      expect([...(await rows(table)).keys()]).toEqual(['Store', 'Web', 'Grand total']);
      // exploring runs queries as usual
      await table.getByRole('rowheader', { name: 'Web', exact: true }).click({ button: 'right' });
      await page.getByRole('menuitem', { name: 'Keep only Web' }).click();
      await expect.poll(async () => [...(await rows(table)).keys()], { timeout: 60_000 }).toEqual(['Web', 'Grand total']);
      // the result has finished running (its size and time are shown) and the menu is gone
      await expect(page.getByRole('main')).toContainText(/(^|\D)1 row × 1 column\s*\d+ ms/, { timeout: 60_000 });
      await expect(page.getByRole('menu')).toHaveCount(0);
      // saving in place is refused with a message, and the file stays as it was
      const answer = page.waitForResponse((r) => r.request().method() === 'PUT' && r.url().includes('/analytics-studio/api/file'));
      await page.getByRole('button', { name: 'Save (Ctrl+S)' }).click();
      expect((await answer).status(), 'the server refuses the save').toBeGreaterThanOrEqual(400);
      await expect(page.getByText(/can.t save in|Not saved|Saving failed/).first()).toBeVisible();
      expect(await readText(admin, path)).toBe(before);
    } finally {
      await admin.server.deleteFile(folder);
    }
  });
});

/**
 * Opens the analysis file made for this test (Net Sales by Channel, filtered to Web) in the editor and saves it there
 * (schedules run the saved query, which the editor writes), schedules it as CSV into `<folder>/output` with both
 * channels as the schedule's own filter values, runs it now as its owner, and gives the output's file name.
 */
async function scheduleAndRun(page: Page, admin: AdminApi, userApi: RoleApi, folder: string, name: string): Promise<string> {
  const path = `${folder}/e2e-a981 scheduled.xview`;
  const output = `${folder}/output`;
  await userApi.write('put', `/pentaho/api/repo/dirs/${pathId(output)}`);
  await put(userApi, path, analysis('E2E scheduled', 'Retail', [WEB_FILTER]));
  await admin.server.deleteSchedules(name);

  await page.goto(edit(path));
  expect([...(await rows(pivot(page))).keys()]).toEqual(['Web', 'Grand total']);
  const saved = page.waitForResponse((r) => r.request().method() === 'PUT' && r.url().includes('/api/'));
  await page.getByRole('button', { name: 'Save (Ctrl+S)' }).click();
  expect((await saved).ok(), 'the editor saves the analysis').toBe(true);
  expect(await readText(admin, path)).toContain('"exec"');

  await page.getByRole('button', { name: 'Schedule…' }).click();
  const sheet = page.getByRole('dialog', { name: 'Schedule' });
  await sheet.getByLabel('Schedule name').fill(name);
  await sheet.getByLabel('Save output to folder').fill(output);
  await sheet.getByLabel('Format').selectOption('csv');
  const values = sheet.getByRole('region', { name: 'Parameters' });
  await expect(values.getByRole('checkbox', { name: 'Web' })).toBeChecked();
  await values.getByRole('checkbox', { name: 'Store' }).check();
  await sheet.getByRole('button', { name: 'Create schedule' }).click();
  await expect(page.getByRole('status').filter({ hasText: new RegExp(`Scheduled .${escape(name)}.\\. Output goes to ${escape(output)}\\.`) })).toBeVisible();

  const jobs = await userApi.request.get('/pentaho/plugin/scheduler-plugin/api/scheduler/getJobs', { headers: { Accept: 'application/json' } });
  type Job = { jobId: string; jobName: string };
  const job = [((await jobs.json()) as { job?: Job | Job[] }).job ?? []].flat().find((j) => j.jobName === name);
  expect(job, 'the new schedule is listed for its owner').toBeTruthy();
  const run = await userApi.write('post', '/pentaho/plugin/scheduler-plugin/api/scheduler/triggerNow', {
    data: { jobId: job!.jobId }, headers: { Accept: 'text/plain' },
  });
  expect(run.ok(), `triggerNow: ${run.status()}`).toBe(true);
  const mine = async () => (await admin.server.list(output)).filter((f) => f.startsWith(name));
  await expect.poll(mine, { timeout: 120_000 }).toHaveLength(1);
  const [written] = await mine();
  expect(written).toMatch(/\.csv$/);
  return written!;
}
