/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { expect, type APIRequestContext, type Page } from '@playwright/test';
import { readFileSync } from 'node:fs';
import { request as httpRequest } from 'node:http';
import { csrfHeaders, openAdmin, pathId, signIn, test } from './support';

/*
 * Live check 2026-12-31, group M2: plugin-declared permissions on a private test server.
 *   CWBA-1114  permissions registered, grouped by plugin on Permissions, default roles, labels in five languages
 *   CWBA-1130  the server refuses what a permission guards: 403 permission-required, 400 bad-path, guarded file
 *              types left out of listings and search
 *   CWBA-1131  the console hides the plugin's area, Administration panel and New item; an older server (no hidden
 *              block) hides nothing
 *   CWBA-1115  Studio Pipelines' permissions: a user without them gets 403 and sees no .ktr files and no New > Pipeline
 *
 * HELIX_E2E_PERMISSION_PLUGIN: the id of a test plugin built with fixtures/permission-test-plugin.sh and installed on the
 * server (its two permissions <prefix>.use, default role Report Author, and <prefix>.design, administrators only).
 * Without it those tests skip. The Studio Pipelines tests need studio-pipelines installed; they take Use/Design pipelines
 * away from the Authenticated role for the test and put its permissions back afterwards, so run them only on a test
 * server of your own, never on a shared one. Users, roles and folders are made with HELIX_E2E_PREFIX and removed.
 */

const PLUGIN = process.env.HELIX_E2E_PERMISSION_PLUGIN;
const API = '/pentaho/api';
const JSON_ACCEPT = { Accept: 'application/json' };
const LANGUAGES = ['de', 'es', 'fr', 'zh-CN'];
const shot = (name: string) => `${process.env.HELIX_E2E_SHOTS ?? 'test-results'}/${name}.png`;

type Named = { roleName: string; localizedName: string; group: { pluginId: string; pluginName: string } | null };
type RoleMap = { localizedRoleNames: Named[]; assignments: { roleName: string; logicalRoles: string[]; immutable: boolean }[] };

async function roleMap(request: APIRequestContext, locale = 'en'): Promise<RoleMap> {
  const r = await request.get(`${API}/userroledao/logicalRoleMap?locale=${locale}`, { headers: JSON_ACCEPT });
  expect(r.ok(), `logicalRoleMap: ${r.status()}`).toBe(true);
  return (await r.json()) as RoleMap;
}

/** The test plugin's two permissions, as the server lists them in that language. */
async function testPermissions(request: APIRequestContext, locale = 'en') {
  const map = await roleMap(request, locale);
  const mine = map.localizedRoleNames.filter((r) => r.group?.pluginId === PLUGIN);
  const use = mine.find((r) => r.roleName.endsWith('.use'));
  const design = mine.find((r) => r.roleName.endsWith('.design'));
  expect(use, `${PLUGIN} declares <prefix>.use`).toBeTruthy();
  expect(design, `${PLUGIN} declares <prefix>.design`).toBeTruthy();
  return { use: use!, design: design!, map };
}

async function setRole(request: APIRequestContext, role: string, logicalRoles: string[]) {
  const path = `${API}/userroledao/roleAssignments`;
  const r = await request.put(path, { data: { assignments: [{ roleName: role, logicalRoles }] }, headers: await csrfHeaders(request, path) });
  expect(r.ok(), `roleAssignments ${role}: ${r.status()}`).toBe(true);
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

const cookieOf = async (page: Page) => (await page.context().cookies()).map((c) => `${c.name}=${c.value}`).join('; ');
const areas = (p: Page) => p.getByRole('navigation', { name: 'Areas' });

async function newMenu(p: Page) {
  await p.goto('/pentaho/console/home');
  await expect(areas(p).getByRole('link', { name: 'Home', exact: true })).toBeVisible();
  await p.getByRole('banner').getByRole('button', { name: 'New', exact: true }).click();
  await expect(p.getByRole('menuitem', { name: 'New folder', exact: true })).toBeVisible();
}

test.describe('a plugin’s own permissions (test plugin)', () => {
  test.skip(!PLUGIN, 'needs HELIX_E2E_PERMISSION_PLUGIN (a test plugin from fixtures/permission-test-plugin.sh)');

  test('Permissions shows the plugin’s group; Administrator holds both, its default role only Use', { tag: ['@PM-05', '@CWBA-1114'] }, async ({ page }) => {
    const { use, design, map } = await testPermissions(page.request);
    const held = (role: string) => map.assignments.find((a) => a.roleName === role)?.logicalRoles ?? [];
    expect(held('Administrator')).toEqual(expect.arrayContaining([use.roleName, design.roleName]));
    expect(held('Report Author')).toContain(use.roleName);
    expect(held('Report Author')).not.toContain(design.roleName);
    // a server action never gets a plugin group
    expect(map.localizedRoleNames.find((r) => r.roleName === 'org.pentaho.repository.read')?.group ?? null).toBeNull();

    await openAdmin(page, 'Permissions');
    const table = page.getByRole('table', { name: 'Permissions by role' });
    await expect(table.getByRole('columnheader', { name: use.group!.pluginName, exact: true })).toBeVisible();
    const admin = table.getByRole('checkbox', { name: `${use.localizedName} for Administrator` });
    await expect(admin).toBeChecked();
    await expect(admin).toBeDisabled();
    await expect(table.getByRole('checkbox', { name: `${use.localizedName} for Report Author` })).toBeChecked();
    await expect(table.getByRole('checkbox', { name: `${design.localizedName} for Report Author` })).not.toBeChecked();
    await page.screenshot({ path: shot('CWBA-1114-permissions-group'), fullPage: true });
  });

  test('the permissions have their labels in each language, on Permissions too', { tag: ['@PM-05', '@CWBA-1114'] }, async ({ page, browser }) => {
    const en = await testPermissions(page.request);
    for (const lang of LANGUAGES) {
      const l = await testPermissions(page.request, lang);
      expect(l.use.localizedName, `label in ${lang}`).not.toBe(en.use.localizedName);
      expect(l.design.localizedName, `label in ${lang}`).not.toBe(en.design.localizedName);
    }
    const de = await testPermissions(page.request, 'de');
    const context = await browser.newContext({ locale: 'de-DE', storageState: 'e2e/.auth/session.json' });
    const german = await context.newPage();
    await german.goto('/pentaho/console/admin');
    await german.getByRole('navigation').getByRole('button').filter({ hasText: /^(Permissions|Berechtigungen)/ }).first().click();
    await expect(german.getByRole('columnheader', { name: de.use.localizedName, exact: true })).toBeVisible();
    await german.screenshot({ path: shot('CWBA-1114-permissions-de'), fullPage: true });
    await context.close();
  });

  test('the administrator sees the plugin’s area, panel and New item; a user without its permissions sees none', { tag: ['@PM-05', '@CWBA-1131'] }, async ({ page, newUser, visitor }) => {
    await page.goto('/pentaho/console/home');
    await expect(areas(page).getByRole('link', { name: 'Permission test area', exact: true })).toBeVisible();
    await newMenu(page);
    await expect(page.getByRole('menuitem', { name: 'Permission test item', exact: true })).toBeVisible();
    await page.keyboard.press('Escape');
    await openAdmin(page, 'Permission test panel');

    const { use, design } = await testPermissions(page.request);
    const analyst = await newUser('perm-analyst');
    const p = await visitor();
    await signIn(p, analyst);
    await expect(areas(p).getByRole('link', { name: 'Home', exact: true })).toBeVisible();
    await expect(areas(p).getByRole('link', { name: 'Permission test area', exact: true })).toHaveCount(0);
    await newMenu(p);
    await expect(p.getByRole('menuitem', { name: 'Permission test item', exact: true })).toHaveCount(0);
    await p.keyboard.press('Escape');
    await p.screenshot({ path: shot('CWBA-1131-analyst-hidden'), fullPage: true });

    // the hidden block says why, with the permission's label in the user's language
    const hidden = await p.request.get(`${API}/helix/hidden`, { headers: JSON_ACCEPT });
    expect(hidden.status()).toBe(200);
    const body = JSON.stringify(await hidden.json());
    expect(body).toContain(use.roleName);
    for (const lang of LANGUAGES) {
      const h = await p.request.get(`${API}/helix/hidden`, { headers: { ...JSON_ACCEPT, 'Accept-Language': lang } });
      expect(JSON.stringify(await h.json())).toContain((await testPermissions(page.request, lang)).use.localizedName);
    }

    // Report Author holds Use but not Design: the area, not the Administration panel
    const author = await newUser('perm-author', ['Report Author']);
    const a = await visitor();
    await signIn(a, author);
    await expect(areas(a).getByRole('link', { name: 'Permission test area', exact: true })).toBeVisible();
    expect(JSON.stringify(await (await a.request.get(`${API}/helix/hidden`, { headers: JSON_ACCEPT })).json())).toContain(design.roleName);
  });

  test('the server refuses the plugin’s API to a user without the permission, by method and by any spelling', { tag: ['@PM-05', '@CWBA-1130'] }, async ({ page, newUser, visitor }) => {
    const { use, design } = await testPermissions(page.request);
    const base = test.info().project.use.baseURL ?? 'http://localhost:8090';
    const analyst = await newUser('perm-api');
    const p = await visitor();
    await signIn(p, analyst);
    const cookie = await cookieOf(p);
    for (const path of [`/pentaho/plugin/${PLUGIN}/api/x`, `/pentaho/plugin/${PLUGIN}/%61pi/x`, `/pentaho/plugin/${PLUGIN}/api/%78`]) {
      const r = await rawGet(base, path, cookie);
      expect(r.status, path).toBe(403);
      expect(JSON.parse(r.body), path).toMatchObject({ code: 'permission-required', permission: use.roleName });
      expect(r.body, path).toContain(use.localizedName);
    }
    // the other routes into the plugin: its static files through /content and /api/repos/<id>
    for (const path of [`/pentaho/content/${PLUGIN}/resources/index.html`, `/pentaho/api/repos/${PLUGIN}/resources/index.html`]) {
      const r = await rawGet(base, path, cookie);
      expect(r.status, path).toBe(403);
      expect(JSON.parse(r.body), path).toMatchObject({ code: 'permission-required' });
    }
    // Tomcat itself refuses // and /./ (400) before any filter; never 2xx or 404
    for (const path of [`/pentaho/plugin//${PLUGIN}/api/x`, `/pentaho/plugin/${PLUGIN}//api/x`, `/pentaho/plugin/${PLUGIN}/./api/x`]) {
      expect([400, 403], path).toContain((await rawGet(base, path, cookie)).status);
    }
    expect((await rawGet(base, `/pentaho/plugin/${PLUGIN}%2fapi/x`, cookie)).status).toBe(400);
    // an encoded dot segment reaches the filter, which can't normalise it
    const dots = await rawGet(base, `/pentaho/plugin/${PLUGIN}/.%2e/api/x`, cookie);
    expect(dots.status).toBe(400);
    expect(JSON.parse(dots.body)).toMatchObject({ code: 'bad-path' });

    // Report Author: Use lets GET and POST (run) through to the plugin; a PUT (edit) needs Design
    const author = await newUser('perm-api-author', ['Report Author']);
    const a = await visitor();
    await signIn(a, author);
    const target = `/pentaho/plugin/${PLUGIN}/api/x`;
    expect((await a.request.get(target)).status()).not.toBe(403);
    expect((await a.request.post(target, { headers: await csrfHeaders(a.request, target) })).status()).not.toBe(403);
    const put = await a.request.put(target, { headers: { ...JSON_ACCEPT, ...(await csrfHeaders(a.request, target)) } });
    expect(put.status()).toBe(403);
    expect(await put.json()).toMatchObject({ code: 'permission-required', permission: design.roleName });
  });
});

test('an older server without the hidden block hides nothing and the console still works', { tag: ['@PM-05', '@CWBA-1131'] }, async ({ newUser, visitor }) => {
  const user = await newUser('perm-older');
  const p = await visitor();
  // what a server from before CWBA-1131 answers: no "hidden" in the bootstrap, and no /api/helix/hidden
  await p.route('**/api/helix/bootstrap', async (route) => {
    const response = await route.fetch();
    const body = (await response.json()) as Record<string, unknown>;
    delete body.hidden;
    await route.fulfill({ response, json: body });
  });
  await p.route('**/api/helix/hidden', (route) => route.fulfill({ status: 404, body: '' }));
  await signIn(p, user);
  await expect(areas(p).getByRole('link', { name: 'Home', exact: true })).toBeVisible();
  if (PLUGIN) await expect(areas(p).getByRole('link', { name: 'Permission test area', exact: true })).toBeVisible();
  await newMenu(p);
  await expect(p.getByRole('menuitem', { name: 'New folder', exact: true })).toBeVisible();
  await p.keyboard.press('Escape');
  await p.screenshot({ path: shot('CWBA-1131-older-server'), fullPage: true });
});

test.describe('Studio Pipelines permissions (CWBA-1115)', () => {
  const SP = '/pentaho/plugin/studio-pipelines/api/v1';
  const KTR = readFileSync(new URL('./fixtures/pipelines/small.ktr', import.meta.url), 'utf8');
  const PIPELINES = ['pipelines.use', 'pipelines.design'];
  let authenticated: string[] | null = null;

  test.beforeAll(async ({ browser }) => {
    const context = await browser.newContext({ storageState: 'e2e/.auth/session.json' });
    const map = await roleMap(context.request);
    const has = map.localizedRoleNames.some((r) => r.roleName === 'pipelines.use');
    if (has) {
      authenticated = map.assignments.find((a) => a.roleName === 'Authenticated')?.logicalRoles ?? [];
      await setRole(context.request, 'Authenticated', authenticated.filter((l) => !PIPELINES.includes(l)));
    }
    await context.close();
  });

  test.afterAll(async ({ browser }) => {
    if (!authenticated) return;
    const context = await browser.newContext({ storageState: 'e2e/.auth/session.json' });
    await setRole(context.request, 'Authenticated', authenticated);
    await context.close();
  });

  test('a user without Use/Design pipelines gets 403, sees no .ktr and no New > Pipeline; Use alone reads but can’t save', { tag: ['@PIP-01', '@CWBA-1115', '@CWBA-1130'] }, async ({ page, server, newUser, newFolder, visitor }) => {
    test.skip(!authenticated, 'needs Studio Pipelines installed');
    const folder = await newFolder('perm-pipelines');
    const save = await page.request.put(`${SP}/files/content`, {
      data: { path: `${folder}/lc.ktr`, xml: KTR, revision: null, overwrite: true },
      headers: { ...JSON_ACCEPT, 'Content-Type': 'application/json', ...(await csrfHeaders(page.request, `${SP}/files/content`)) },
    });
    expect(save.ok(), `save as admin: ${save.status()}`).toBe(true);
    const role = `${process.env.HELIX_E2E_PREFIX ?? 'e2e'}-pipelines-use`;
    await server.createRole(role, ['org.pentaho.repository.read', 'org.pentaho.repository.create', 'pipelines.use']);
    try {
      // the analyst: Authenticated only, which no longer holds the pipelines permissions
      const analyst = await newUser('pip-analyst');
      const p = await visitor();
      await signIn(p, analyst);
      const runs = await p.request.get(`${SP}/runs`, { headers: JSON_ACCEPT });
      expect(runs.status()).toBe(403);
      expect(await runs.json()).toMatchObject({ code: 'permission-required', permission: 'pipelines.use' });
      const children = await p.request.get(`${API}/repo/files/${pathId(folder)}/children?showHidden=true&filter=*`, { headers: JSON_ACCEPT });
      expect(JSON.stringify(await children.json())).not.toContain('lc.ktr');
      const search = await p.request.get(`${API}/repo/files/search?q=lc.ktr&limit=50`, { headers: JSON_ACCEPT });
      expect(await search.text()).not.toContain(`${folder}/lc.ktr`);
      const open = await p.request.get(`${API}/repo/files/${pathId(`${folder}/lc.ktr`)}/properties`, { headers: JSON_ACCEPT });
      expect(open.status()).toBe(403);
      expect(await open.json()).toMatchObject({ code: 'permission-required', permission: 'pipelines.use' });
      await newMenu(p);
      await expect(p.getByRole('menuitem', { name: /^Pipeline/ })).toHaveCount(0);
      await p.keyboard.press('Escape');
      await p.screenshot({ path: shot('CWBA-1115-analyst-no-pipelines'), fullPage: true });

      // Use alone: the file is listed and read, saving needs Design
      const user = await newUser('pip-use', [role]);
      const u = await visitor();
      await signIn(u, user);
      const listed = await u.request.get(`${API}/repo/files/${pathId(folder)}/children?showHidden=true&filter=*`, { headers: JSON_ACCEPT });
      expect(JSON.stringify(await listed.json())).toContain('lc.ktr');
      for (const sub of ['/properties', '/download?withManifest=false']) {
        expect((await u.request.get(`${API}/repo/files/${pathId(`${folder}/lc.ktr`)}${sub}`)).status(), sub).toBe(200);
        expect((await p.request.get(`${API}/repo/files/${pathId(`${folder}/lc.ktr`)}${sub}`)).status(), sub).toBe(403);
      }
      expect((await u.request.get(`${SP}/runs`, { headers: JSON_ACCEPT })).status()).toBe(200);
      const edit = await u.request.put(`${SP}/files/content`, {
        data: { path: `${folder}/lc.ktr`, xml: KTR, revision: null, overwrite: true },
        headers: { ...JSON_ACCEPT, 'Content-Type': 'application/json', ...(await csrfHeaders(u.request, `${SP}/files/content`)) },
      });
      expect(edit.status()).toBe(403);
      expect(await edit.json()).toMatchObject({ permission: 'pipelines.design' });
      await newMenu(u);
      await expect(u.getByRole('menuitem', { name: /^Pipeline/ })).toHaveCount(0);
      await u.keyboard.press('Escape');
    } finally {
      await server.deleteRole(role);
    }
  });
});
