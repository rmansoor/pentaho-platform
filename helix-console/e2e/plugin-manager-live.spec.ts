/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { expect, type APIRequestContext, type Page } from '@playwright/test';
import { readFileSync } from 'node:fs';
import { request as httpRequest } from 'node:http';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';
import { adminPage, csrfHeaders, openAdmin, openFolder, pathId, PREFIX, signIn, test } from './support';

/*
 * Live check 2026-12-31, group M: Plugin Manager, licensing, plugin permissions, samples packages and the engine split,
 * as far as they can be checked on a shared server without installing, removing or licensing anything.
 *
 * Everything a test makes is named `${PREFIX}-...` (HELIX_E2E_PREFIX=lc-M on :8090) and removed at the end. Nothing here
 * links the license portal, installs a license or a plugin, or changes a role that already exists: refusals are
 * provoked with deliberately wrong input (a key that isn't a key, a file that isn't a package, a step Helix removed).
 *
 * The packaging tickets (CWBA-1202 OSGi, CWBA-1152/1204 removed jars, CWBA-991 MongoDB jars, CWBA-1104 Open Flash
 * Chart files, CWBA-877 engine jars) are checked on the server folder by .github/check-deployed-server.py instead.
 */

const API = '/pentaho/api';
const PM = `${API}/plugin-manager/v1`;
const JSON_ACCEPT = { Accept: 'application/json' };
/** A sample report in the source tree that runs on the SaaS sample database (shipped with every server that has it). */
const SAMPLE_REPORT = join(dirname(fileURLToPath(import.meta.url)), '../../assemblies/pentaho-samples/src/main/resources/samples/public/Flowboard SaaS/Reports/MRR Review.prpt');
const SAMPLE_TITLE = 'MRR Review';

/** A transformation with the MongoDB Input step Helix removed (CWBA-991). */
const MONGODB_KTR = `<?xml version="1.0" encoding="UTF-8"?>
<transformation>
  <info><name>${PREFIX}-mongodb</name><trans_type>Normal</trans_type><directory>/</directory></info>
  <notepads/>
  <order><hop><from>MongoDB Input</from><to>Dummy</to><enabled>Y</enabled></hop></order>
  <step><name>MongoDB Input</name><type>MongoDbInput</type><distribute>Y</distribute><copies>1</copies>
    <hostname>localhost</hostname><port>27017</port><db_name>x</db_name><collection>x</collection>
    <GUI><xloc>100</xloc><yloc>100</yloc><draw>Y</draw></GUI></step>
  <step><name>Dummy</name><type>Dummy</type><distribute>Y</distribute><copies>1</copies>
    <GUI><xloc>300</xloc><yloc>100</yloc><draw>Y</draw></GUI></step>
</transformation>
`;

/** A role holding these permissions, and a user in it; both go in the returned clean-up. */
async function userWithRole(server: { createRole(n: string, p: string[]): Promise<void>; deleteRole(n: string): Promise<void> },
  newUser: (name: string, roles?: string[]) => Promise<string>, name: string, permissions: string[]) {
  const role = `${PREFIX}-${name}-role`;
  await server.createRole(role, permissions);
  const user = await newUser(name, [role]);
  return { user, role };
}

/** A GET sent exactly as written (no URL folding), for addresses a browser would never send. */
function rawGet(base: string, path: string, cookie: string): Promise<{ status: number; body: string }> {
  const url = new URL(base);
  return new Promise((resolve, reject) => {
    const req = httpRequest({ host: url.hostname, port: url.port, path, method: 'GET', headers: { Cookie: cookie, Accept: 'application/json' } }, (res) => {
      let body = '';
      res.setEncoding('utf8');
      res.on('data', (d: string) => (body += d));
      res.on('end', () => resolve({ status: res.statusCode ?? 0, body }));
    });
    req.on('error', reject);
    req.end();
  });
}

/** A request context of its own for a user signed in on `page` (the page's cookies only). */
const as = (page: Page): APIRequestContext => page.request;

async function uploadThroughConsole(page: Page, folder: string, name: string, buffer: Buffer, mimeType = 'application/octet-stream') {
  await openFolder(page, folder);
  await page.getByRole('banner').getByRole('button', { name: 'New', exact: true }).click();
  await page.getByRole('menuitem', { name: 'Upload files' }).click();
  const dialog = page.getByRole('dialog', { name: 'Upload files' });
  await dialog.locator('input[type="file"]').setInputFiles({ name, mimeType, buffer });
  await dialog.getByRole('button', { name: 'Upload' }).click();
  return dialog;
}

test.describe('licence', () => {
  test('Administration > License shows the server has no licence, and only security administrators may read it', { tag: ['@LIC-01', '@CWBA-574'] }, async ({ page, newUser, visitor, playwright, baseURL }) => {
    await openAdmin(page, 'License');
    await expect(page.getByText('Not licensed', { exact: false }).first()).toBeVisible();
    await expect(page.getByText('No license is installed.', { exact: false }).first()).toBeVisible();
    await page.screenshot({ path: test.info().outputPath('license-page.png'), fullPage: true });

    const mine = await page.request.get(`${API}/license`, { headers: JSON_ACCEPT });
    expect(mine.status()).toBe(200);
    expect(mine.headers()['cache-control']).toContain('no-store');
    expect(await mine.json()).toMatchObject({ state: 'NOT_LICENSED', source: 'none', license: null });

    const user = await newUser('574-plain');
    const plain = await visitor();
    await signIn(plain, user);
    expect((await as(plain).get(`${API}/license`, { headers: JSON_ACCEPT })).status()).toBe(403);

    // nobody signed in: 401 (a context with no cookies at all, so the admin session is untouched)
    const anonymous = await playwright.request.newContext({ baseURL, storageState: { cookies: [], origins: [] } });
    try {
      expect((await anonymous.get(`${API}/license`, { headers: JSON_ACCEPT })).status()).toBe(401);
    } finally {
      await anonymous.dispose();
    }
  });

  test('a wrong licence key or activation code is refused with the reason, and nothing changes', { tag: ['@LIC-02', '@CWBA-575'] }, async ({ page, newUser, visitor }) => {
    await openAdmin(page, 'License');
    const field = page.getByLabel('License key or activation code');
    await field.fill(`${PREFIX}-575-not-a-license-key`);
    await page.getByRole('button', { name: 'Continue' }).click();
    await expect(page.getByText('That is not a license key', { exact: false })).toBeVisible();
    await page.screenshot({ path: test.info().outputPath('license-refused.png'), fullPage: true });

    // an activation code that isn't one: refused too (on :8090 no signing key is configured, so every code is)
    const headers = { ...JSON_ACCEPT, 'Content-Type': 'application/json', ...(await csrfHeaders(page.request, `${API}/license/activation`)) };
    const activation = await page.request.post(`${API}/license/activation`, { headers, data: { code: `HELIXACT-${PREFIX}575` } });
    expect(activation.status()).toBe(400);
    expect(await activation.json()).toHaveProperty('error');

    // nothing was kept: no request waiting, still not licensed
    expect(await (await page.request.get(`${API}/license/pending`, { headers: JSON_ACCEPT })).json()).toEqual({ request: null });
    expect(await (await page.request.get(`${API}/license`, { headers: JSON_ACCEPT })).json()).toMatchObject({ state: 'NOT_LICENSED' });

    // a plain form post (what a cross-site page could send) is not taken
    const form = await page.request.post(`${API}/license/request`, {
      headers: await csrfHeaders(page.request, `${API}/license/request`), form: { key: 'x' },
    });
    expect(form.status()).toBe(415);

    // and someone without Administer Security may not try at all
    const user = await newUser('575-plain');
    const plain = await visitor();
    await signIn(plain, user);
    const refused = await as(plain).post(`${API}/license/request`, {
      headers: { ...JSON_ACCEPT, 'Content-Type': 'application/json', ...(await csrfHeaders(as(plain), `${API}/license/request`)) },
      data: { key: 'x' },
    });
    expect(refused.status()).toBe(403);
  });

  test('the plugins’ licence answers are one list, and only plugin managers see the reasons', { tag: ['@LIC-03', '@CWBA-576'] }, async ({ page, newUser, visitor }) => {
    const mine = await page.request.get(`${PM}/licenses`, { headers: JSON_ACCEPT });
    expect(mine.status()).toBe(200);
    const { licenses } = (await mine.json()) as { licenses: { pluginId: string; state: string; usable: boolean; reason?: string }[] };
    expect(Array.isArray(licenses)).toBe(true);
    for (const l of licenses) expect(l).toEqual(expect.objectContaining({ pluginId: expect.any(String), state: expect.any(String), usable: expect.any(Boolean) }));

    const user = await newUser('576-plain');
    const plain = await visitor();
    await signIn(plain, user);
    const theirs = await as(plain).get(`${PM}/licenses`, { headers: JSON_ACCEPT });
    expect(theirs.status()).toBe(200);
    for (const l of ((await theirs.json()) as { licenses: Record<string, unknown>[] }).licenses) expect(l).not.toHaveProperty('reason');
  });
});

test.describe('engine split and removed steps', () => {
  test('an uploaded report gets its own title through the Reporting plugin, and runs to PDF and CSV', { tag: ['@RPT-07', '@CWBA-876', '@CWBA-877'] }, async ({ page, server, newFolder }) => {
    const folder = await newFolder('876');
    const name = `${PREFIX}-876 report.prpt`;
    const dialog = await uploadThroughConsole(page, folder, name, readFileSync(SAMPLE_REPORT), 'application/zip');
    await expect(page.getByText(`Uploaded "${name}"`)).toBeVisible({ timeout: 30_000 });
    await expect(dialog).toBeHidden();
    // the title is the report's own (its metadata), not the file name: read by the plugin's ReportingService
    const props = await page.request.get(`${API}/repo/files/${pathId(`${folder}/${name}`)}/properties`, { headers: JSON_ACCEPT });
    expect(((await props.json()) as { title: string }).title).toBe(SAMPLE_TITLE);
    await page.screenshot({ path: test.info().outputPath('report-uploaded.png') });

    const run = (target: string) => page.request.get(`${API}/repos/${pathId(`${folder}/${name}`)}/generatedContent?output-target=${target}`);
    const pdf = await run('pageable/pdf');
    expect(pdf.status()).toBe(200);
    expect(pdf.headers()['content-type']).toContain('application/pdf');
    expect((await pdf.body()).subarray(0, 4).toString()).toBe('%PDF');
    const csv = await run(encodeURIComponent('table/csv;page-mode=stream'));
    expect(csv.status()).toBe(200);
    expect(await csv.text()).toContain(SAMPLE_TITLE);
    expect(await server.list(folder)).toEqual([name]);
  });

  test('a transformation with the removed MongoDB step is refused on upload, naming the step and the connector', { tag: ['@UPL-02', '@CWBA-991', '@CWBA-1254', '@CWBA-1416'] }, async ({ page, server, newFolder }) => {
    const folder = await newFolder('991');
    const name = `${PREFIX}-991 mongodb.ktr`;
    const dialog = await uploadThroughConsole(page, folder, name, Buffer.from(MONGODB_KTR), 'text/xml');
    // the server refuses it, and the console shows the server's reason, not "it may be damaged" (CWBA-1416)
    await expect(page.getByText(/MongoDB steps MongoDbInput.*MongoDB connector/)).toBeVisible({ timeout: 60_000 });
    await expect(page.getByText('It may be damaged', { exact: false })).toHaveCount(0);
    await page.screenshot({ path: test.info().outputPath('console-toast.png') });
    await dialog.getByRole('button', { name: 'Show the server’s import log' }).click();
    // the reason names the step's plugin id (CWBA-1254: carried by the exception) and the connector to use instead
    const log = dialog.frameLocator('iframe[title="Import log"]');
    await expect(log.getByText(/MongoDB steps MongoDbInput/).first()).toBeVisible();
    await expect(log.getByText(/MongoDB connector/).first()).toBeVisible();
    // the log's MDC line carries the session id: never in a screenshot
    await page.screenshot({ path: test.info().outputPath('mongodb-refused.png'), mask: [log.getByText(/MDC:/)] });
    expect(await server.list(folder)).toEqual([]);
  });
});

test.describe('Plugin Manager', () => {
  test('a file that isn’t a package: the refusal stays until closed, can be copied, and is listed under Refused packages', { tag: ['@PM-06', '@CWBA-1190', '@CWBA-1223'] }, async ({ page }) => {
    const file = `${PREFIX}-1190-not-a-package.hpk`;
    await openAdmin(page, 'Installed plugins');
    await expect(page.getByRole('table', { name: 'Installed plugins' })).toBeVisible();
    await page.getByLabel('Plugin package (.hpk)').setInputFiles({ name: file, mimeType: 'application/octet-stream', buffer: Buffer.from('not a plugin package') });
    const refused = page.getByRole('dialog', { name: `${file} can’t be installed` });
    await expect(refused).toBeVisible();
    await page.waitForTimeout(6_000);
    await expect(refused).toBeVisible();
    await expect(refused.getByRole('alert')).not.toBeEmpty();
    await expect(refused.getByRole('button', { name: 'Copy' })).toBeVisible();
    await page.screenshot({ path: test.info().outputPath('refusal-dialog.png') });
    await refused.getByRole('button', { name: 'Close' }).click();
    await expect(refused).toHaveCount(0);
    await expect(page.getByRole('status', { name: 'Waiting for the next start' }).filter({ hasText: file })).toHaveCount(0);

    const list = page.getByRole('region', { name: 'Refused packages' });
    await expect(list.getByRole('listitem').filter({ hasText: file }).first()).toBeVisible();
    await page.screenshot({ path: test.info().outputPath('refused-packages.png'), fullPage: true });

    // clear only when the list holds nothing but this run's refusals
    const { refusals } = (await (await page.request.get(`${PM}/installed`, { headers: JSON_ACCEPT })).json()) as { refusals?: { file?: string; plugin?: string }[] | null };
    if ((refusals ?? []).every((r) => JSON.stringify(r).includes(`${PREFIX}-1190`))) {
      await list.getByRole('button', { name: 'Clear list' }).click();
      await expect(page.getByText('The list of refused packages is cleared.')).toBeVisible();
    }
  });

  test('someone without Manage Plugins is told which check refused them', { tag: ['@PM-06', '@CWBA-1190'] }, async ({ newUser, visitor }) => {
    const user = await newUser('1190-plain');
    const plain = await visitor();
    await signIn(plain, user);
    const answer = await as(plain).post(`${PM}/check`, {
      headers: { ...JSON_ACCEPT, ...(await csrfHeaders(as(plain), `${PM}/check`)) },
      multipart: { file: { name: `${PREFIX}-1190.hpk`, mimeType: 'application/octet-stream', buffer: Buffer.from('x') } },
    });
    // the Plugin Manager's own refusal has no body and no CSRF mark: the console reads it as "needs Manage Plugins"
    expect(answer.status()).toBe(403);
    expect(answer.headers()['x-csrf-rejected']).toBeUndefined();
    expect(await answer.text()).toBe('');
  });

  test('plugin files are sent with a content tag and revalidated, so an upgrade is picked up at once', { tag: ['@PM-01', '@CWBA-1230'] }, async ({ page }) => {
    for (const path of ['/pentaho/content/reporting/reportviewer/reportviewer.js', `${API}/plugins/reporting/files/reportviewer/reportviewer.js`]) {
      const first = await page.request.get(path);
      expect(first.status(), path).toBe(200);
      const etag = first.headers()['etag'];
      expect(etag, `${path} has an ETag`).toMatch(/^"[0-9a-f]+"$/);
      expect(first.headers()['cache-control'], path).toContain('no-cache');
      // the same bytes: 304; the tag of other bytes (an older version): the file again
      expect((await page.request.get(path, { headers: { 'If-None-Match': etag! } })).status(), path).toBe(304);
      const older = await page.request.get(path, { headers: { 'If-None-Match': '"00000000000000000000000000000000"' } });
      expect(older.status(), path).toBe(200);
      expect((await older.body()).equals(await first.body())).toBe(true);
    }
  });

  test('a security administrator without Manage Plugins sees the plugin pages locked, naming the permission, and they ask nothing', { tag: ['@PM-05', '@CWBA-1231'] }, async ({ server, newUser, visitor }) => {
    const { user, role } = await userWithRole(server, newUser, '1231-sec', ['org.pentaho.repository.read', 'org.pentaho.repository.create', 'org.pentaho.security.administerSecurity']);
    try {
      const page = await visitor();
      const asked: string[] = [];
      page.on('request', (r) => {
        if (/\/plugin-manager\/v1\/|\/connector-drivers/.test(r.url())) asked.push(r.url());
      });
      await signIn(page, user);
      await openAdmin(page, 'Installed plugins');
      await expect(adminPage(page, /^Installed plugins/)).toHaveAccessibleName(/needs a permission you don't have/);
      await expect(page.getByText('This page needs the Manage Plugins permission.', { exact: false })).toBeVisible();
      await page.screenshot({ path: test.info().outputPath('locked-installed-plugins.png') });
      await openAdmin(page, 'Plugins from the portal');
      await expect(page.getByText('This page needs the Manage Plugins permission.', { exact: false })).toBeVisible();
      await openAdmin(page, 'Connector drivers');
      await expect(page.getByText('Manage Plugins', { exact: false }).first()).toBeVisible();
      await expect(page.getByText(/\b403\b|Forbidden/)).toHaveCount(0);
      expect(asked).toEqual([]);
    } finally {
      await server.deleteUser(`${PREFIX}-1231-sec`);
      await server.deleteRole(role);
    }
  });
});

test.describe('plugin permissions', () => {
  test('the plugins’ permissions are listed on Permissions, grouped by plugin', { tag: ['@PM-05', '@CWBA-1114'] }, async ({ page }) => {
    // as the server gives it: each plugin permission names its plugin, the server's own name none
    const map = await page.request.get(`${API}/userroledao/logicalRoleMap?locale=en`, { headers: JSON_ACCEPT });
    const { localizedRoleNames } = (await map.json()) as { localizedRoleNames: { roleName: string; group: { pluginId: string } | null }[] };
    const groups = Object.fromEntries(localizedRoleNames.map((r) => [r.roleName, r.group?.pluginId ?? null]));
    expect(groups['org.pentaho.repository.read']).toBeNull();
    // the Studio plugins that declare permissions; a server without them (CI) has nothing to group
    const plugins = [
      { permission: 'reporting.use', pluginId: 'reporting', name: 'Reporting', labels: ['Use reports', 'Design reports'] },
      { permission: 'analysis.use', pluginId: 'analytics-studio', name: 'Analytics Studio', labels: ['Use analysis'] },
      { permission: 'pipelines.use', pluginId: 'studio-pipelines', name: 'Studio Pipelines', labels: ['Use pipelines'] },
    ].filter((p) => p.permission in groups);
    test.skip(plugins.length === 0, 'needs a plugin that declares permissions (Reporting, Analytics Studio or Studio Pipelines)');
    for (const p of plugins) expect(groups[p.permission]).toBe(p.pluginId);

    await openAdmin(page, 'Permissions');
    const table = page.getByRole('table').first();
    for (const p of plugins) {
      await expect(table.getByRole('columnheader', { name: p.name, exact: false }).first()).toBeVisible();
      for (const label of p.labels) await expect(table.getByText(label, { exact: true }).first()).toBeVisible();
    }
    await page.screenshot({ path: test.info().outputPath('permissions-grouped.png'), fullPage: true });
  });

  test('a plugin address that can’t be normalised is refused before any plugin sees it', { tag: ['@PM-05', '@CWBA-1130'] }, async ({ newUser, visitor }) => {
    const user = await newUser('1130-plain');
    const plain = await visitor();
    await signIn(plain, user);
    // browsers and Playwright fold dot segments before sending, so this one goes out as written, with the user's cookies
    const cookie = (await plain.context().cookies()).map((c) => `${c.name}=${c.value}`).join('; ');
    const answer = await rawGet(test.info().project.use.baseURL ?? 'http://localhost:8090', '/pentaho/plugin/reporting/.%2e/api/x', cookie);
    expect(answer.status).toBe(400);
    expect(JSON.parse(answer.body)).toMatchObject({ code: 'bad-path' });
  });

  test('the console’s hidden-items list answers for a plain user, in the shape the console reads', { tag: ['@PM-05', '@CWBA-1131'] }, async ({ newUser, visitor }) => {
    const user = await newUser('1131-plain');
    const plain = await visitor();
    await signIn(plain, user);
    const answer = await as(plain).get(`${API}/helix/hidden`, { headers: JSON_ACCEPT });
    expect(answer.status()).toBe(200);
    const hidden = (await answer.json()) as Record<string, unknown>;
    expect(hidden).toEqual(expect.objectContaining({ menus: expect.any(Array), newItems: expect.any(Array), adminTabs: expect.any(Array) }));
  });
});

test.describe('samples packages', () => {
  test('with no samples package installed, Maintenance offers no Sample users, and the package APIs are for administrators', { tag: ['@PM-08', '@CWBA-1123', '@CWBA-1127'] }, async ({ page, newUser, visitor }) => {
    const packages = (await (await page.request.get(`${API}/system/sample-packages`, { headers: JSON_ACCEPT })).json()) as { packages: unknown[] };
    await openAdmin(page, 'Maintenance');
    await expect(page.getByRole('heading', { name: 'Refresh caches' })).toBeVisible();
    if (packages.packages.length === 0) await expect(page.getByRole('button', { name: 'Sample users…' })).toHaveCount(0);

    const user = await newUser('1123-plain');
    const plain = await visitor();
    await signIn(plain, user);
    expect((await as(plain).get(`${API}/system/sample-packages`, { headers: JSON_ACCEPT })).status()).toBe(403);
    expect((await as(plain).get(`${PM}/plugins/samples-retail/samples`, { headers: JSON_ACCEPT })).status()).toBe(403);
  });

  test('Maintenance previews the 1.0 business samples without removing anything', { tag: ['@PM-08', '@CWBA-1124'] }, async ({ page }) => {
    const preview = await page.request.get(`${API}/system/legacy-samples?set=business-1.0`, { headers: JSON_ACCEPT });
    expect(preview.status()).toBe(200);
    const { items, dryRun, applied } = (await preview.json()) as { items: { kind: string }[]; dryRun: boolean; applied: boolean };
    expect(applied).toBe(false);
    expect(dryRun).toBe(true);
    test.skip(!items.some((i) => i.kind !== 'package'), 'this server has none of the 1.0 business samples left');

    await openAdmin(page, 'Maintenance');
    await page.getByRole('button', { name: '1.0 business samples…' }).click();
    const dialog = page.getByRole('dialog', { name: '1.0 business samples' });
    await expect(dialog).toBeVisible();
    await expect(dialog.getByText('Nothing is removed until you press Remove.', { exact: false })).toBeVisible();
    await page.screenshot({ path: test.info().outputPath('business-samples-preview.png') });
    await dialog.getByRole('button', { name: /^(Cancel|Close)$/ }).first().click();
    await expect(dialog).toHaveCount(0);
    // still all there
    const again = (await (await page.request.get(`${API}/system/legacy-samples?set=business-1.0`, { headers: JSON_ACCEPT })).json()) as { items: unknown[] };
    expect(again.items.length).toBe(items.length);
  });
});

test.describe('Studio Models without engine classes', () => {
  const MODELS = '/pentaho/plugin/studio-models/api/analysis';

  test('load, query, role preview, member search and Problems work on the SaaS model as before', { tag: ['@MOD-01', '@CWBA-892'] }, async ({ page }) => {
    const model = await page.request.get(`${MODELS}/catalogs/SaaS`, { headers: JSON_ACCEPT });
    test.skip(model.status() !== 200, 'needs the SaaS sample model');
    const { xml, connection } = (await model.json()) as { xml: string; connection: string };
    const post = async (path: string, body: Record<string, unknown>) => {
      const r = await page.request.post(`${MODELS}/${path}`, {
        headers: { ...JSON_ACCEPT, 'Content-Type': 'application/json', ...(await csrfHeaders(page.request, `${MODELS}/${path}`)) },
        data: { connection, ...body },
      });
      expect(r.status(), path).toBe(200);
      return r.json();
    };
    const loaded = (await post('try/load', { xml })) as { cubes: { name: string }[] };
    expect(loaded.cubes.map((c) => c.name)).toContain('Revenue');

    const members = (await post('try/members', { xml, name: 'SaaS', cube: 'Revenue', level: '[Geography].[Region]', search: '' })) as { ok: boolean; members: { caption: string }[] };
    expect(members.ok).toBe(true);
    expect(members.members.map((m) => m.caption)).toContain('EMEA');

    // a draft with two roles: one limited to EMEA, one naming a region the data doesn't have
    const grant = (role: string, member: string) => `<Role name="${role}"><SchemaGrant access="none"><CubeGrant cube="Revenue" access="all">`
      + `<HierarchyGrant hierarchy="[Geography]" access="custom" rollupPolicy="partial"><MemberGrant member="${member}" access="all"/>`
      + '</HierarchyGrant></CubeGrant></SchemaGrant></Role>';
    const at = xml.lastIndexOf('</Schema>');
    const draft = xml.slice(0, at) + grant(`${PREFIX}-892 EMEA`, '[Geography].[EMEA]') + grant(`${PREFIX}-892 Atlantis`, '[Geography].[Atlantis]') + xml.slice(at);
    const mdx = 'SELECT [Measures].[New MRR] ON COLUMNS, [Geography].[Region].Members ON ROWS FROM [Revenue]';
    const all = (await post('try/query', { xml, mdx })) as { ok: boolean; grid: { rows: string[][] }; sql: string[] };
    expect(all.ok).toBe(true);
    expect(all.grid.rows.length).toBeGreaterThan(1);
    expect(all.sql.length).toBeGreaterThan(0);
    const emea = (await post('try/query', { xml: draft, mdx, role: `${PREFIX}-892 EMEA` })) as { ok: boolean; grid: { rows: string[][] } };
    expect(emea.ok).toBe(true);
    expect(emea.grid.rows).toEqual([['EMEA']]);

    const check = (await post('check', { xml: draft })) as { problems: { message: string }[] };
    expect(check.problems.map((p) => p.message).join('\n')).toContain('[Geography].[Atlantis]');
  });
});
