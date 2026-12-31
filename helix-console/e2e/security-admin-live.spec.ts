/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { expect, request as apiRequest, type APIRequestContext, type Page } from '@playwright/test';
import { csrfHeaders, openAdmin, openFolder, fileRow, pathId, PASSWORD, PREFIX, signIn, test } from './support';

/*
 * Live checks of the console's security, sharing, audit and scheduler fixes (live check 2026-12-31, group S). They run
 * against a shared server: everything they make starts with HELIX_E2E_PREFIX (e.g. lc-S) and is removed at the end, and
 * no test signs in as a shared account other than the administrator of sign-in.setup.ts.
 *
 *   HELIX_URL=http://localhost:8090 HELIX_USER=admin HELIX_PASSWORD=... HELIX_E2E_PREFIX=lc-S \
 *     npx playwright test e2e/security-admin-live.spec.ts
 *
 * Optional: HELIX_SSO_TEST_USER / HELIX_SSO_TEST_PASSWORD (a test identity provider's user) for the PKCE sign-in.
 */

const API = '/pentaho/api';
const SCHEDULER = '/pentaho/plugin/scheduler-plugin/api/scheduler';
const BASE = process.env.HELIX_URL ?? 'http://localhost:8090';
/** Sample content these tests copy (the Flowboard SaaS sample package). */
const SAMPLE = { analysis: '/public/Flowboard SaaS/Analyses/MRR by Plan.xview', title: 'MRR by Plan' };

/**
 * A request context with no cookies. Contexts made in a test start from the project's storageState (the
 * administrator's session) unless told otherwise, and a sign-in sent with that session ends it (login_error=2).
 */
const anonymous = (baseURL = BASE) => apiRequest.newContext({ baseURL, storageState: { cookies: [], origins: [] } });

/** A request context signed in as a user made for the test (one sign-in, never retried). */
async function apiAs(user: string, baseURL = BASE): Promise<APIRequestContext> {
  const ctx = await anonymous(baseURL);
  const r = await ctx.post('/pentaho/j_spring_security_check', { form: { j_username: user, j_password: PASSWORD }, maxRedirects: 0 });
  expect(r.headers()['location'] ?? '', `${user} signs in`).not.toMatch(/login_error|\/Login/);
  return ctx;
}

async function write(ctx: APIRequestContext, method: 'put' | 'post' | 'delete', path: string, options: Parameters<APIRequestContext['put']>[1] = {}) {
  const headers = { ...(options.headers ?? {}), ...(await csrfHeaders(ctx, path)) };
  return ctx[method](path, { ...options, headers });
}

async function aclOf(ctx: APIRequestContext, path: string) {
  const r = await ctx.get(`${API}/repo/files/${pathId(path)}/acl`, { headers: { Accept: 'application/json' } });
  expect(r.ok()).toBe(true);
  const acl = (await r.json()) as { entriesInheriting: boolean; aces: unknown };
  return { ...acl, aces: [acl.aces ?? []].flat() as { recipient: string }[] };
}

async function copySample(admin: APIRequestContext, from: string, intoFolder: string) {
  const props = await admin.get(`${API}/repo/files/${pathId(from)}/properties`, { headers: { Accept: 'application/json' } });
  test.skip(props.status() !== 200, `${from} isn't on this server`);
  const { id } = (await props.json()) as { id: string };
  const r = await write(admin, 'put', `${API}/repo/files/${pathId(intoFolder)}/children?mode=1`, { data: id, headers: { 'Content-Type': 'text/plain' } });
  expect(r.ok(), `copy ${from}`).toBe(true);
}

type Job = { jobId: string; jobName: string; state?: string; jobTrigger?: Record<string, unknown> };
async function jobsNamed(ctx: APIRequestContext, name: string): Promise<Job[]> {
  const r = await ctx.get(`${SCHEDULER}/getJobs`, { headers: { Accept: 'application/json' } });
  expect(r.ok()).toBe(true);
  return [((await r.json()) as { job?: Job | Job[] }).job ?? []].flat().filter((j) => j.jobName === name);
}

/** A schedule as the console's form sends it: every `seconds`, `repeats` times after the first run, from the next minute. */
async function createSchedule(ctx: APIRequestContext, name: string, inputFile: string, outputFolder: string, owner: string, seconds: number, repeats: number) {
  const t = new Date(Date.now() + 60_000);
  const body = {
    jobName: name, inputFile, outputFile: outputFolder, timeZone: Intl.DateTimeFormat().resolvedOptions().timeZone,
    simpleJobTrigger: {
      uiPassParam: 'SECONDS', repeatInterval: seconds, repeatCount: repeats, endTime: null,
      startHour: t.getHours(), startMin: t.getMinutes(), startYear: t.getFullYear() - 1900, startMonth: t.getMonth(), startDay: t.getDate(),
    },
    jobParameters: [
      { name: 'autoCreateUniqueFilename', type: 'boolean', stringValue: ['true'] },
      { name: 'ActionAdapterQuartzJob-ActionUser', type: 'string', stringValue: [owner] },
    ],
  };
  const r = await write(ctx, 'post', `${SCHEDULER}/job`, { data: body, headers: { Accept: 'text/plain' } });
  expect(r.ok(), `create ${name}: ${r.status()}`).toBe(true);
  return { firstRun: new Date(t.getFullYear(), t.getMonth(), t.getDate(), t.getHours(), t.getMinutes()) };
}

async function removeSchedules(ctx: APIRequestContext, name: string) {
  for (const { jobId } of await jobsNamed(ctx, name)) {
    await write(ctx, 'delete', `${SCHEDULER}/removeJob`, { data: { jobId }, headers: { Accept: 'text/plain' } });
  }
}

async function names(ctx: APIRequestContext, folder: string): Promise<string[]> {
  const r = await ctx.get(`${API}/repo/files/${pathId(folder)}/children?showHidden=true`, { headers: { Accept: 'application/json' } });
  if (!r.ok()) return [];
  const { repositoryFileDto } = (await r.json()) as { repositoryFileDto?: { name: string } | { name: string }[] | null };
  return [repositoryFileDto ?? []].flat().map((f) => f.name);
}

test.describe('Security headers and error pages', () => {
  test('the sign-in page, an API answer and a console script carry the hardening headers', { tag: ['@SEC-01', '@CWBA-950'] }, async ({ page }) => {
    const fresh = await anonymous();
    const login = await fresh.get('/pentaho/Login');
    expect(login.headers()).toMatchObject({ 'x-content-type-options': 'nosniff', 'referrer-policy': 'same-origin', 'cache-control': 'no-store' });
    await fresh.dispose();

    const api = await page.request.get(`${API}/userrolelist/roles`, { headers: { Accept: 'application/json' } });
    expect(api.headers()).toMatchObject({ 'x-content-type-options': 'nosniff', 'referrer-policy': 'same-origin', 'cache-control': 'no-store' });
    // over plain http there is no Strict-Transport-Security (it is sent only over https)
    if (new URL(BASE).protocol === 'http:') expect(api.headers()['strict-transport-security']).toBeUndefined();

    await page.goto('/pentaho/console/home');
    const script = await page.locator('script[type="module"][src*="/assets/"]').first().getAttribute('src');
    const asset = await page.request.get(new URL(script!, page.url()).href);
    expect(asset.headers()['x-content-type-options']).toBe('nosniff');
  });
});

test.describe('Users, roles and who may list them', () => {
  test('a user or role name with markup is refused with the allowed characters, and nothing is made', { tag: ['@USR-01', '@CWBA-951'] }, async ({ page, server }) => {
    const markup = `<img src=x onerror=alert(1)>${PREFIX}`;
    const before = await server.names('users');
    const r = await write(page.request, 'put', `${API}/userroledao/createUser`, { data: { userName: markup, password: PASSWORD } });
    expect(r.status()).toBe(400);
    expect(r.headers()['puc_validation_error_message']).toMatch(/only letters, digits/);
    const role = await write(page.request, 'put', `${API}/userroledao/createRole?roleName=${encodeURIComponent(`<b>${PREFIX}</b>`)}`);
    expect(role.status()).toBe(400);

    // the console's New user dialog says why
    await openAdmin(page, 'Users');
    await page.getByRole('button', { name: 'New user' }).click();
    const dialog = page.getByRole('dialog', { name: 'New user' });
    await dialog.getByLabel('User name').fill(`<b>${PREFIX}</b>`);
    await dialog.getByLabel('Password', { exact: true }).fill(PASSWORD);
    await dialog.getByLabel('Confirm password').fill(PASSWORD);
    // the dialog won't send it, and says why
    const create = dialog.getByRole('button', { name: 'Create' });
    await expect(create).toHaveAttribute('aria-disabled', 'true');
    await expect(create).toHaveAttribute('title', /only letters, digits/);
    await page.keyboard.press('Escape');
    expect(await server.names('users')).toEqual(before);
  });

  test('a user without Administer Security gets 403 on the user and role lists, and still finds a name by typing it', { tag: ['@PRP-03', '@CWBA-952', '@CWBA-994'] }, async ({ newUser, visitor }) => {
    const user = await newUser('952-author', ['Report Author']);
    const other = await newUser('952-other');
    const ctx = await apiAs(user);
    try {
      for (const list of ['userrolelist/users', 'userrolelist/roles', 'userroledao/users', 'userroledao/roles']) {
        const r = await ctx.get(`${API}/${list}`, { headers: { Accept: 'application/json' } });
        expect(r.status(), list).toBe(403);
      }
      // CWBA-994: was 500
      expect((await ctx.get(`${API}/userroledao/userRoles?userName=admin`)).status()).toBe(403);
      const found = await ctx.get(`${API}/userrolelist/search?q=${encodeURIComponent(other)}`, { headers: { Accept: 'application/json' } });
      expect(found.ok()).toBe(true);
      expect(((await found.json()) as { users: string[] }).users).toContain(other);
    } finally {
      await ctx.dispose();
    }

    // the Share dialog of a file the user owns finds another user by the start of the name
    const page = await visitor();
    await signIn(page, user);
    await openFolder(page, `/home/${user}`);
    await page.getByRole('banner').getByRole('button', { name: 'New', exact: true }).click();
    await page.getByRole('menuitem', { name: 'New folder' }).click();
    const named = page.getByRole('dialog', { name: 'New folder' });
    await named.getByRole('textbox').first().fill(`${PREFIX}-shared`);
    await named.getByRole('button', { name: 'Create' }).click();
    await fileRow(page, `${PREFIX}-shared`).getByRole('button', { name: /^Actions for / }).click();
    await page.getByRole('menuitem', { name: 'Share…' }).click();
    await expect(page.getByRole('table', { name: 'Who has access' })).toBeVisible();
    await page.getByRole('switch', { name: /Use the folder's permissions/ }).click();
    await page.getByLabel('Find a user or role').fill(other);
    await expect(page.getByLabel('Add a user or role').getByRole('option', { name: other })).toBeAttached();
    // nothing is saved
    await page.keyboard.press('Escape');
  });

  test('Business Analyst holds Create Content, so its users can save', { tag: ['@USR-03', '@CWBA-1043'] }, async ({ page, newUser }) => {
    const r = await page.request.get(`${API}/userroledao/logicalRoleMap`, { headers: { Accept: 'application/json' } });
    const { assignments } = (await r.json()) as { assignments: { roleName: string; logicalRoles: string[] | string }[] };
    const analyst = assignments.find((a) => a.roleName === 'Business Analyst');
    expect([analyst?.logicalRoles ?? []].flat()).toEqual(expect.arrayContaining(['org.pentaho.security.publish', 'org.pentaho.repository.create']));

    const user = await newUser('1043-analyst', ['Business Analyst']);
    const ctx = await apiAs(user);
    try {
      const made = await write(ctx, 'put', `${API}/repo/files/${pathId(`/home/${user}/saved.txt`)}`, { data: 'saved', headers: { 'Content-Type': 'text/plain' } });
      expect(made.status(), 'a Business Analyst saves into their home').toBe(200);
    } finally {
      await ctx.dispose();
    }
  });
});

test.describe('Sign-in lockout', () => {
  test('failed passwords lock the account whatever X-Forwarded-For says, and an administrator unlocks it', { tag: ['@LOG-03', '@CWBA-956'] }, async ({ newUser, page }) => {
    // Through 127.0.0.1, so that the address this test counts against is not the one the rest of the suite uses.
    const user = await newUser('956-lock');
    const loopback = BASE.replace('localhost', '127.0.0.1');
    const ctx = await anonymous(loopback);
    const attempt = async (password: string, i: number) => {
      const r = await ctx.post('/pentaho/j_spring_security_check', {
        form: { j_username: user, j_password: password }, maxRedirects: 0, headers: { 'X-Forwarded-For': `10.9.8.${i}` },
      });
      return r.headers()['location'] ?? '';
    };
    try {
      // the shipped account threshold is 5: a new forwarded address each time doesn't start a new count
      for (let i = 1; i <= 5; i++) expect(await attempt('not-the-password', i)).toMatch(/login_error/);
      expect(await attempt(PASSWORD, 6), 'the right password is refused while the account is locked').toMatch(/login_error|\/Login/);

      const locks = await page.request.get(`${API}/sign-in-locks`, { headers: { Accept: 'application/json' } });
      const { accounts } = (await locks.json()) as { accounts: { name: string }[] };
      expect(accounts.map((a) => a.name)).toContain(user.toLowerCase());
      const unlocked = await write(page.request, 'delete', `${API}/sign-in-locks/accounts?name=${encodeURIComponent(user)}`);
      expect(unlocked.status()).toBe(204);
      expect(await attempt(PASSWORD, 7), 'signs in once unlocked').not.toMatch(/login_error|\/Login/);
    } finally {
      await ctx.dispose();
    }
  });
});

test.describe('Repository permissions and refusals', () => {
  test('a folder sent back with inheriting on, with or without its entries, inherits again', { tag: ['@PRP-04', '@CWBA-958', '@CWBA-1068'] }, async ({ page, newFolder }) => {
    const folder = await newFolder('958-inherit');
    const acl = `${API}/repo/files/${pathId(folder)}/acl`;
    const own = { owner: 'admin', ownerType: 0, entriesInheriting: false, aces: [{ recipient: 'Authenticated', recipientType: 1, modifiable: true, permissions: ['0', '1'] }] };
    const put = async (body: unknown) => expect((await write(page.request, 'put', acl, { data: body })).status()).toBe(200);

    await put(own);
    expect((await aclOf(page.request, folder)).entriesInheriting).toBe(false);
    // CWBA-958: the GET sent back with only the flag switched
    const read = (await (await page.request.get(acl, { headers: { Accept: 'application/json' } })).json()) as Record<string, unknown>;
    await put({ ...read, entriesInheriting: true });
    expect((await aclOf(page.request, folder)).entriesInheriting).toBe(true);

    // CWBA-1068: inheriting with no entries, in either field order
    await put(own);
    await put({ owner: 'admin', ownerType: 0, entriesInheriting: true, aces: [] });
    expect((await aclOf(page.request, folder)).entriesInheriting).toBe(true);
    await put(own);
    await put({ aces: [], owner: 'admin', ownerType: 0, entriesInheriting: true });
    const after = await aclOf(page.request, folder);
    expect(after.entriesInheriting).toBe(true);
    expect(after.aces.map((a) => a.recipient)).not.toContain('nobody');
  });

  test('a user who may only read answers 403 when writing, and when changing permissions', { tag: ['@PRP-02', '@CWBA-989', '@CWBA-1067'] }, async ({ page, newFolder, newUser }) => {
    const folder = await newFolder('989-readonly');
    const file = `${folder}/readable.txt`;
    expect((await write(page.request, 'put', `${API}/repo/files/${pathId(file)}`, { data: 'read me', headers: { 'Content-Type': 'text/plain' } })).ok()).toBe(true);
    const user = await newUser('989-reader');
    const ctx = await apiAs(user);
    try {
      expect((await ctx.get(`${API}/repo/files/${pathId(file)}`)).status(), 'reads the file').toBe(200);
      const dir = await write(ctx, 'put', `${API}/repo/dirs/${pathId(`${folder}/mine`)}`);
      expect(dir.status()).toBe(403);
      expect(await dir.text()).toContain("You don't have permission");
      const saved = await write(ctx, 'put', `${API}/repo/files/${pathId(`${folder}/mine.txt`)}`, { data: 'x', headers: { 'Content-Type': 'text/plain' } });
      expect(saved.status()).toBe(403);
      const before = await aclOf(page.request, file);
      const acl = await write(ctx, 'put', `${API}/repo/files/${pathId(file)}/acl`, {
        data: { owner: user, ownerType: 0, entriesInheriting: false, aces: [{ recipient: user, recipientType: 0, modifiable: true, permissions: ['4'] }] },
      });
      expect(acl.status()).toBe(403);
      expect(await aclOf(page.request, file)).toEqual(before);
    } finally {
      await ctx.dispose();
    }
  });
});

test.describe('Files', () => {
  test('a CSV file downloads with its content for an administrator', { tag: ['@DWN-02', '@CWBA-1077'] }, async ({ page, newFolder }) => {
    const folder = await newFolder('1077-csv');
    const body = 'Plan,MRR\nPro,1200\n';
    for (const name of ['out.csv', 'out.txt']) {
      const path = `${folder}/${name}`;
      expect((await write(page.request, 'put', `${API}/repo/files/${pathId(path)}`, { data: body, headers: { 'Content-Type': 'text/plain' } })).ok()).toBe(true);
      const download = await page.request.get(`${API}/repo/files/${pathId(path)}/download?withManifest=false`);
      expect(download.status()).toBe(200);
      expect((await download.body()).toString('utf8')).toBe(body);
    }
  });

  test('downloading several items, one of them gone, says so plainly', { tag: ['@DWN-03', '@CWBA-1063'] }, async ({ page, newFolder, newUser, visitor }) => {
    const folder = await newFolder('1063-gone');
    for (const name of ['alpha.txt', 'beta.txt']) {
      await write(page.request, 'put', `${API}/repo/files/${pathId(`${folder}/${name}`)}`, { data: name, headers: { 'Content-Type': 'text/plain' } });
    }
    // Report Author: a role that may download
    const user = await newUser('1063-reader', ['Report Author']);
    const reader = await visitor();
    await signIn(reader, user);
    await openFolder(reader, folder);
    // the list shows names without their extension
    await reader.getByRole('gridcell', { name: 'alpha', exact: true }).click();
    await reader.getByRole('gridcell', { name: 'beta', exact: true }).click({ modifiers: ['ControlOrMeta'] });
    await expect(reader.getByText('2 selected')).toBeVisible();
    // b goes away after the user selected it
    await write(page.request, 'put', `${API}/repo/files/deletepermanent`, {
      data: ((await (await page.request.get(`${API}/repo/files/${pathId(`${folder}/beta.txt`)}/properties`, { headers: { Accept: 'application/json' } })).json()) as { id: string }).id,
      headers: { 'Content-Type': 'text/plain' },
    });
    await reader.getByRole('button', { name: 'More actions' }).click();
    await reader.getByRole('menuitem', { name: 'Download 2 items as .zip' }).click();
    await expect(reader.getByText("One of these items is gone, or you can't open it any more. Refresh the folder and try again.")).toBeVisible();
    await expect(reader.getByText(/Couldn't start the download/)).toHaveCount(0);
  });

  test('Recent and Go to name a file by its name, whatever title the address gave', { tag: ['@SHL-02', '@CWBA-1024'] }, async ({ page, newFolder, newUser, visitor }) => {
    const folder = await newFolder('1024-recent');
    const request = page.request;
    await copySample(request, SAMPLE.analysis, folder);
    const user = await newUser('1024-viewer');
    const viewer = await visitor();
    await signIn(viewer, user);
    await viewer.goto(`/pentaho/console/view?path=${encodeURIComponent(`${folder}/${SAMPLE.title}.xview`)}&title=x`);
    await expect(viewer.locator('main iframe').first()).toBeVisible();
    await viewer.goto('/pentaho/console/home');
    const recent = viewer.getByRole('list', { name: 'Recent' });
    await expect(recent.getByText(SAMPLE.title, { exact: true })).toBeVisible();
    await expect(recent.getByText('x', { exact: true })).toHaveCount(0);
    await viewer.keyboard.press('ControlOrMeta+k');
    const palette = viewer.getByRole('dialog', { name: 'Command palette' });
    await expect(palette.getByRole('option', { name: new RegExp(SAMPLE.title) }).first()).toBeVisible();
    await expect(palette.getByRole('option', { name: /^x$/ })).toHaveCount(0);
  });
});

test.describe('Console shell', () => {
  test('after the session ends elsewhere, a page not opened yet shows the sign-in dialog, not the sign-in page', { tag: ['@LOG-02', '@CWBA-1062', '@CWBA-992'] }, async ({ newUser, visitor }) => {
    // Report Author: a role that has the Schedules page
    const user = await newUser('1062-session', ['Report Author']);
    const page = await visitor();
    await signIn(page, user);
    await openFolder(page, `/home/${user}`);
    // the console's built files need no session (CWBA-1062)
    const script = await page.locator('script[type="module"][src*="/assets/"]').first().getAttribute('src');
    const nobody = await anonymous();
    expect((await nobody.get(new URL(script!, page.url()).href)).status()).toBe(200);
    await nobody.dispose();

    // signed out in another tab
    const other = await page.context().newPage();
    await other.goto('/pentaho/Logout');
    await other.close();

    await page.getByRole('link', { name: 'Schedules', exact: true }).click();
    const dialog = page.getByRole('dialog', { name: 'Your session has ended' });
    await expect(dialog).toBeVisible();
    await expect(page).not.toHaveURL(/\/Login/);
    await expect(dialog.getByLabel('User name')).toHaveValue(user);
    await dialog.getByLabel('Password').fill(PASSWORD);
    await dialog.getByRole('button', { name: 'Sign in', exact: true }).click();
    await expect(dialog).toBeHidden();
    await expect(page).toHaveURL(/\/console\/schedules/);
  });

  test('an open menu closes when you click in a Studio editor under it, or press Escape there', { tag: ['@TAB-01', '@CWBA-1095'] }, async ({ page, newFolder }) => {
    const folder = await newFolder('1095-menus');
    await copySample(page.request, SAMPLE.analysis, folder);
    await page.goto(`/pentaho/console/view?path=${encodeURIComponent(`${folder}/${SAMPLE.title}.xview`)}`);
    const editor = page.frameLocator('main iframe').first();
    await expect(editor.locator('body')).toBeVisible({ timeout: 90_000 });
    const more = page.getByRole('button', { name: 'More actions' }).first();

    await more.click();
    await expect(page.getByRole('menu')).toBeVisible();
    await editor.locator('body').click({ position: { x: 5, y: 5 } });
    await expect(page.getByRole('menu')).toBeHidden();

    await more.click();
    await expect(page.getByRole('menu')).toBeVisible();
    await editor.locator('body').focus();
    await editor.locator('body').press('Escape');
    await expect(page.getByRole('menu')).toBeHidden();
  });
});

test.describe('Administration pages', () => {
  test('Audit lists who did what, filters by user, downloads CSV, and is for administrators only', { tag: ['@SYS-10', '@CWBA-1020'] }, async ({ page, newUser }) => {
    const user = await newUser('1020-audited');
    const ctx = await apiAs(user);
    try {
      expect((await ctx.get(`${API}/audit?offset=0&limit=1`)).status()).toBe(403);
      expect((await ctx.get(`${API}/audit/export.csv`)).status()).toBe(403);
    } finally {
      await ctx.dispose();
    }
    await openAdmin(page, 'Audit');
    await expect(page.getByRole('heading', { name: 'Audit trail' })).toBeVisible();
    await page.getByLabel('User', { exact: true }).fill(user);
    await page.getByLabel('User', { exact: true }).press('Enter');
    await expect(page.getByRole('main').getByRole('table')).toContainText('Sign-in');
    await expect(page.getByRole('main').getByRole('table')).toContainText(user);
    const download = page.waitForEvent('download');
    await page.getByRole('link', { name: 'Download CSV' }).click();
    const csv = await (await download).path();
    const { readFileSync } = await import('node:fs');
    expect(readFileSync(csv!, 'utf8')).toContain(user);
  });

  test('AI providers shows the shared provider without its key, for administrators only', { tag: ['@AI-01', '@CWBA-969'] }, async ({ page, newUser }) => {
    const settings = '/pentaho/plugin/data-access/api/v2/settings/ai-providers';
    const r = await page.request.get(settings, { headers: { Accept: 'application/json' } });
    expect(r.ok()).toBe(true);
    const body = (await r.json()) as Record<string, unknown>;
    expect(body).toHaveProperty('keySaved');
    for (const secret of ['apiKey', 'key', 'secretAccessKey', 'sessionToken']) expect(body[secret] ?? '').toBe('');

    const user = await newUser('969-plain');
    const ctx = await apiAs(user);
    try {
      expect((await ctx.get(settings, { headers: { Accept: 'application/json' } })).status()).toBe(403);
    } finally {
      await ctx.dispose();
    }
    await openAdmin(page, 'AI providers');
    await expect(page.getByRole('heading', { name: 'AI provider' })).toBeVisible();
    await expect(page.getByLabel('Provider').first()).toBeVisible();
  });
});

test.describe('Schedules', () => {
  test('a schedule set to repeat twice runs three times and stops', { tag: ['@SCH-04', '@CWBA-1246'] }, async ({ page, newFolder }) => {
    test.setTimeout(240_000);
    const folder = await newFolder('1246-repeat');
    await write(page.request, 'put', `${API}/repo/dirs/${pathId(`${folder}/out`)}`);
    await copySample(page.request, SAMPLE.analysis, folder);
    const name = `${PREFIX} 1246 ${Date.now().toString(36)}`;
    try {
      await createSchedule(page.request, name, `${folder}/${SAMPLE.title}.xview`, `${folder}/out`, 'admin', 20, 2);
      const [job] = await jobsNamed(page.request, name);
      expect(String(job?.jobTrigger?.['repeatCount'])).toBe('2');

      // first run at the next minute, then 2 repeats 20 s apart; then nothing more
      await expect.poll(async () => (await names(page.request, `${folder}/out`)).length, { timeout: 150_000, intervals: [5_000] }).toBe(3);
      await page.waitForTimeout(30_000);
      expect(await names(page.request, `${folder}/out`)).toHaveLength(3);
    } finally {
      await removeSchedules(page.request, name);
    }
  });

  test('a run whose file is gone is marked failed with a reason, is in History, and leaves no second schedule', { tag: ['@SCH-06', '@CWBA-1013', '@CWBA-1023', '@CWBA-1012'] }, async ({ page, newFolder }) => {
    test.setTimeout(180_000);
    const folder = await newFolder('1013-gone');
    await write(page.request, 'put', `${API}/repo/dirs/${pathId(`${folder}/out`)}`);
    await copySample(page.request, SAMPLE.analysis, folder);
    const name = `${PREFIX} 1013 ${Date.now().toString(36)}`;
    try {
      // daily, so only Run now makes it run during the test
      const t = new Date(Date.now() + 3_600_000);
      const made = await write(page.request, 'post', `${SCHEDULER}/job`, {
        headers: { Accept: 'text/plain' },
        data: {
          jobName: name, inputFile: `${folder}/${SAMPLE.title}.xview`, outputFile: `${folder}/out`,
          simpleJobTrigger: { uiPassParam: 'DAILY', repeatInterval: 86400, repeatCount: -1, endTime: null, startHour: t.getHours(), startMin: 0, startYear: t.getFullYear() - 1900, startMonth: t.getMonth(), startDay: t.getDate() },
          jobParameters: [{ name: 'ActionAdapterQuartzJob-ActionUser', type: 'string', stringValue: ['admin'] }],
        },
      });
      expect(made.ok()).toBe(true);
      const id = ((await (await page.request.get(`${API}/repo/files/${pathId(`${folder}/${SAMPLE.title}.xview`)}/properties`, { headers: { Accept: 'application/json' } })).json()) as { id: string }).id;
      await write(page.request, 'put', `${API}/repo/files/deletepermanent`, { data: id, headers: { 'Content-Type': 'text/plain' } });

      await page.goto('/pentaho/console/schedules');
      const row = page.getByRole('table', { name: 'Schedules' }).getByRole('row').filter({ hasText: name });
      await row.getByRole('button', { name: `Run ${name} now` }).click();
      await expect.poll(async () => {
        await page.getByRole('button', { name: 'Refresh' }).first().click();
        return (await row.first().textContent()) ?? '';
      }, { timeout: 60_000, intervals: [3_000] }).toMatch(/Last run failed/);
      await page.waitForTimeout(5_000);
      await page.getByRole('button', { name: 'Refresh' }).first().click();
      await expect(row).toHaveCount(1);
      expect(await jobsNamed(page.request, name)).toHaveLength(1);
      await expect(page.getByRole('list', { name: 'One-time schedules that failed' }).getByText(name)).toHaveCount(0);

      // CWBA-1023: the reason in plain words, on the schedule and in its history
      await expect(row).toContainText(/isn’t there any more|isn't there any more/);
      await row.getByRole('button', { name: `History of ${name}` }).click();
      // CWBA-1012: a single server records the runs it made
      const history = page.getByRole('dialog', { name: `History of ${name}` });
      await expect(history.getByRole('listitem').filter({ hasText: /Failed/ }).first()).toBeVisible({ timeout: 30_000 });
    } finally {
      await removeSchedules(page.request, name);
    }
  });
});

test.describe('Schedule notes', () => {
  test("the owner sees a run's summary note under the schedule, as plain text", { tag: ['@SCH-03', '@CWBA-1028'] }, async ({ newUser, newFolder, page, visitor }) => {
    // The note is what Studio Reporting's scheduled summary step writes (studio-common ScheduleNotes); here the test
    // writes it the same way, into the owner's own setting, so the console's part is checked without an AI call.
    const folder = await newFolder('1028-notes');
    await copySample(page.request, SAMPLE.analysis, folder);
    const user = await newUser('1028-owner', ['Report Author']);
    const ctx = await apiAs(user);
    const name = `${PREFIX} 1028 ${Date.now().toString(36)}`;
    try {
      const t = new Date(Date.now() + 3_600_000);
      const made = await write(ctx, 'post', `${SCHEDULER}/job`, {
        headers: { Accept: 'text/plain' },
        data: {
          jobName: name, inputFile: `${folder}/${SAMPLE.title}.xview`, outputFile: `/home/${user}`,
          simpleJobTrigger: { uiPassParam: 'DAILY', repeatInterval: 86400, repeatCount: -1, endTime: null, startHour: t.getHours(), startMin: 0, startYear: t.getFullYear() - 1900, startMonth: t.getMonth(), startDay: t.getDate() },
          jobParameters: [{ name: 'ActionAdapterQuartzJob-ActionUser', type: 'string', stringValue: [user] }],
        },
      });
      expect(made.ok(), `create: ${made.status()}`).toBe(true);
      const r = await ctx.get(`${SCHEDULER}/getJobs`, { headers: { Accept: 'application/json' } });
      type Param = { name: string; value: string | string[] };
      const job = [((await r.json()) as { job?: unknown }).job ?? []].flat().find((j) => (j as Job).jobName === name) as { jobParams: { jobParams: Param[] } };
      const lineage = [job.jobParams.jobParams.find((p) => p.name === 'lineage-id')?.value ?? []].flat()[0];
      expect(lineage, 'the schedule has a lineage-id').toBeTruthy();
      const text = 'Revenue <b>rose</b> 5% in December.';
      const note = { [lineage!]: { kind: 'summary', label: 'Summary written by the AI assistant', text, at: new Date().toISOString() } };
      const saved = await write(ctx, 'post', `${API}/user-settings/studio.schedule-notes`, { data: JSON.stringify(note), headers: { 'Content-Type': 'text/plain' } });
      expect(saved.ok()).toBe(true);

      const owner = await visitor();
      await signIn(owner, user);
      await owner.goto('/pentaho/console/schedules');
      const row = owner.getByRole('table', { name: 'Schedules' }).getByRole('row').filter({ hasText: name });
      await expect(row).toContainText('Summary written by the AI assistant');
      // shown as typed: the markup is text, not formatting
      await expect(row).toContainText(text);
    } finally {
      await removeSchedules(ctx, name);
      await ctx.dispose();
    }
  });
});

test.describe('Single sign-on', () => {
  test('the sign-in request to the identity provider carries a PKCE S256 challenge', { tag: ['@SSO-01', '@CWBA-953'] }, async () => {
    const nobody = await anonymous();
    const methods = await nobody.get('/pentaho/Login');
    test.skip(!(await methods.text()).includes('oauth2/authorization/'), 'No single sign-on provider on this server');
    const idp = process.env.HELIX_SSO_IDP ?? 'keycloak';
    const r = await nobody.get(`/pentaho/oauth2/authorization/${idp}`, { maxRedirects: 0 });
    expect(r.status()).toBe(302);
    const to = new URL(r.headers()['location']!);
    expect(to.searchParams.get('code_challenge_method')).toBe('S256');
    expect(to.searchParams.get('code_challenge')).toMatch(/^[A-Za-z0-9_-]{43}$/);
    await nobody.dispose();
  });

  test('a person signs in through the identity provider with PKCE and signs out', { tag: ['@SSO-01', '@CWBA-953'] }, async ({ visitor }) => {
    const user = process.env.HELIX_SSO_TEST_USER;
    const password = process.env.HELIX_SSO_TEST_PASSWORD;
    test.skip(!user || !password, 'Set HELIX_SSO_TEST_USER and HELIX_SSO_TEST_PASSWORD (a test identity provider user)');
    const page: Page = await visitor();
    const sent = page.waitForRequest((r) => r.url().includes('/protocol/openid-connect/auth'));
    await page.goto(`/pentaho/oauth2/authorization/${process.env.HELIX_SSO_IDP ?? 'keycloak'}`);
    expect(new URL((await sent).url()).searchParams.get('code_challenge_method')).toBe('S256');
    await page.locator('#username').fill(user!);
    await page.locator('#password').fill(password!);
    await page.locator('#kc-login').click();
    await page.waitForURL((url) => url.pathname.startsWith('/pentaho/console'));
    expect((await (await page.request.get('/pentaho/api/session/userName')).text()).trim()).toBe(user);
    await page.goto('/pentaho/Logout');
    await expect(page).toHaveURL(/\/pentaho\/Login|\/realms\//);
  });
});

