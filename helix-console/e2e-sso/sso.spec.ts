/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { expect, request as apiRequest, test, type APIRequestContext, type Page } from '@playwright/test';
import { openAdmin, REPORT as SAMPLE } from '../e2e/support';
import { read, save, type Settings } from './configure';

/*
 * Single sign-on, end to end (CWBA-292): a real browser, the server's sign-in page, the test Keycloak
 * (realm "helix", see helix-sso-plugin/src/test/keycloak) and the Helix SSO plugin configured for it
 * with sso.registrations=keycloak and the role map helix-analysts -> Business Analyst, Report Author;
 * helix-admins -> Administrator. The plugin ships with no provider: configure.ts (the global setup) adds
 * these through the settings API when the server lacks them, and removes them at the end.
 *
 * Needs: HELIX_URL, HELIX_ADMIN_USER and HELIX_ADMIN_PASSWORD (a local administrator: the break-glass
 * account). Writes only one scheduled report into /home/alice, which the test deletes.
 */

const IDP = process.env.HELIX_SSO_IDP ?? 'keycloak';
const IDP_NAME = process.env.HELIX_SSO_IDP_NAME ?? 'Keycloak';
const ADMIN = { user: process.env.HELIX_ADMIN_USER ?? '', password: process.env.HELIX_ADMIN_PASSWORD ?? '' };
// CWBA-974: the retail sample (Steel Wheels is gone from the sample data)
const REPORT = `${SAMPLE.folder}/${SAMPLE.file}`;
const OUTPUT = 'SSO e2e alice';

test.describe.configure({ mode: 'serial' });

let admin: APIRequestContext;

test.beforeAll(async ({ baseURL }) => {
  if (!ADMIN.user || !ADMIN.password) throw new Error('Set HELIX_ADMIN_USER and HELIX_ADMIN_PASSWORD (a local administrator).');
  admin = await apiRequest.newContext({ baseURL, httpCredentials: { username: ADMIN.user, password: ADMIN.password, send: 'always' } });
});

test.afterAll(async () => {
  await admin?.dispose();
});

/** Signs in through the identity provider from the server's sign-in page (or its automatic redirect). */
async function signInWithIdp(page: Page, user: string) {
  await page.goto('/pentaho/Login');
  if (!page.url().includes('/realms/')) {
    await page.getByRole('link', { name: `Sign in with ${IDP_NAME}` }).click();
  }
  await page.locator('#username').fill(user);
  await page.locator('#password').fill(`${user}-e2e-pw`);
  await page.locator('#kc-login').click();
  await page.waitForURL((url) => url.pathname.startsWith('/pentaho/') && !url.pathname.includes('/login/oauth2/'));
}

async function sessionUser(page: Page) {
  const response = await page.request.get('/pentaho/api/session/userName');
  return response.ok() ? (await response.text()).trim() : `HTTP ${response.status()}`;
}

/** Headers for an unsafe request: the CSRF token when the Helix Security Web plugin asks for one. */
/**
 * Single sign-on > Save: one click sends one PUT of the settings, and its toast shows. The toast of an earlier save in
 * the same test may still be on screen, so the newest one is checked.
 */
async function saveSettings(page: Page) {
  const puts: string[] = [];
  const count = (r: { url(): string; method(): string }) => {
    if (r.method() === 'PUT' && new URL(r.url()).pathname.endsWith('/plugin/helix-sso/api/settings')) puts.push(r.url());
  };
  page.on('request', count);
  try {
    const saved = page.waitForResponse((r) => r.request().method() === 'PUT' && new URL(r.url()).pathname.endsWith('/plugin/helix-sso/api/settings'));
    await page.getByRole('button', { name: 'Save' }).click();
    const response = await saved;
    expect(response.ok(), `PUT settings: ${response.status()}`).toBe(true);
    await expect(page.getByText(/Single sign-on settings saved/).last()).toBeVisible();
    expect(puts, 'one Save, one PUT of the settings').toHaveLength(1);
  } finally {
    page.off('request', count);
  }
}

async function csrf(page: Page, url: string): Promise<Record<string, string>> {
  const absolute = new URL(url, page.url()).toString();
  const response = await page.request.get(`/pentaho/api/csrf/token?url=${encodeURIComponent(absolute)}`);
  const header = response.headers()['x-csrf-header'];
  const token = response.headers()['x-csrf-token'];
  return header && token ? { [header]: token } : {};
}

test('the sign-in page offers the identity provider, and SSO mode is on', async ({ page }) => {
  // With SSO on, the provider leads and the password form waits behind "Use a password instead" (CWBA-335).
  await page.goto('/pentaho/Login');
  await expect(page.getByRole('link', { name: `Sign in with ${IDP_NAME}` })).toHaveAttribute('href', `/pentaho/oauth2/authorization/${IDP}`);
  await expect(page.locator('input[name="j_username"]')).toBeHidden();
  await page.getByText('Use a password instead').click();
  await expect(page.locator('input[name="j_username"]')).toBeVisible();
  // ?local=1 is the break-glass page: the password form only, with a way back.
  await page.goto('/pentaho/Login?local=1');
  await expect(page.locator('input[name="j_username"]')).toBeVisible();
  await expect(page.getByRole('link', { name: `Sign in with ${IDP_NAME}` })).toHaveCount(0);
  await expect(page.getByRole('link', { name: 'Back to single sign-on' })).toBeVisible();
  const methods = await (await page.request.get('/pentaho/api/auth/methods')).json();
  expect(methods.map((m: { id: string }) => m.id)).toEqual(['form', IDP]);
  expect(await (await page.request.get('/pentaho/webcontext.js')).text()).toMatch(/ssoEnabled = true/);
});

test('an analyst signs in through the identity provider and gets their roles and home folder', async ({ page }) => {
  await signInWithIdp(page, 'alice');
  await expect(page).toHaveURL(/\/pentaho\/console\/home/);
  expect(await sessionUser(page)).toBe('alice');
  expect((await page.request.get('/pentaho/api/repo/files/:home:alice/children')).status()).toBe(200);
  const roles = await (await admin.get('/pentaho/api/userrolelist/getRolesForUser?user=alice', { headers: { Accept: 'application/json' } })).json();
  expect(roles.role).toEqual(expect.arrayContaining(['Business Analyst', 'Authenticated']));
});

test('signing out also ends the identity provider session', async ({ page }) => {
  await signInWithIdp(page, 'alice');
  await page.goto('/pentaho/Logout');
  await page.waitForURL(/\/pentaho\//);
  expect(await sessionUser(page)).toMatch(/HTTP 401/);
  // The provider asks for the password again instead of signing straight back in.
  await page.goto(`/pentaho/oauth2/authorization/${IDP}`);
  await expect(page.locator('#password')).toBeVisible();
});

test('an identity provider user named like a local account is refused', async ({ page }) => {
  await signInWithIdp(page, 'suzy');
  // The sign-in page drops its query string from the address bar, so check what it shows.
  await expect(page).toHaveURL(/\/pentaho\/Login/);
  await expect(page.getByRole('alert').filter({ hasText: 'Single sign-on could not sign you in' })).toBeVisible();
  expect(await sessionUser(page)).toMatch(/HTTP 401/);
});

test('an unknown or unreachable provider returns to the sign-in page with a message', async ({ page }) => {
  await page.goto('/pentaho/oauth2/authorization/no-such-provider');
  await expect(page).toHaveURL(/\/pentaho\/Login/);
  await expect(page.getByRole('alert').filter({ hasText: 'Single sign-on is not available right now' })).toBeVisible();
  await expect(page.locator('input[name="j_username"]')).toBeVisible();
});

// CWBA-974: settings changed through the settings API (as Administration > Single sign-on saves them), and put back.
async function changeSettings(baseURL: string, change: (s: Settings) => Settings) {
  const before = await read(admin);
  await save(admin, baseURL, change(structuredClone(before)));
  // the settings carry a version (optimistic locking): put the old values back on top of the current version
  return async () => save(admin, baseURL, { ...before, version: (await read(admin)).version });
}

test('allowed domains: a user whose e-mail domain is not allowed is refused, and signs in once it is', async ({ page, browser, baseURL }) => {
  const restore = await changeSettings(baseURL!, (s) => ({
    ...s,
    registrations: s.registrations.map((r) => (r.id === IDP ? { ...r, allowedDomains: ['other.example'] } : r)),
  }));
  try {
    await signInWithIdp(page, 'alice'); // alice@example.test
    await expect(page).toHaveURL(/\/pentaho\/Login/);
    await expect(page.getByRole('alert').filter({ hasText: 'Single sign-on could not sign you in' })).toBeVisible();
    expect(await sessionUser(page)).toMatch(/HTTP 401/);
  } finally {
    await restore();
  }
  const again = await browser.newContext();
  try {
    const visitor = await again.newPage();
    await signInWithIdp(visitor, 'alice');
    expect(await sessionUser(visitor)).toBe('alice');
  } finally {
    await again.close();
  }
});

test('role map: a changed mapping gives the group its new roles at the next sign-in', async ({ browser, baseURL }) => {
  const rolesOf = async (name: string) =>
    [(await (await admin.get(`/pentaho/api/userrolelist/getRolesForUser?user=${name}`, { headers: { Accept: 'application/json' } })).json()).role ?? []].flat();
  const restore = await changeSettings(baseURL!, (s) => ({
    ...s,
    roleMap: s.roleMap.map((row) => (row.group === 'helix-analysts' ? { ...row, roles: [...row.roles, 'Power User'] } : row)),
  }));
  try {
    const context = await browser.newContext();
    try {
      await signInWithIdp(await context.newPage(), 'alice');
      expect(await rolesOf('alice')).toEqual(expect.arrayContaining(['Business Analyst', 'Report Author', 'Power User']));
    } finally {
      await context.close();
    }
  } finally {
    await restore();
  }
  const context = await browser.newContext();
  try {
    await signInWithIdp(await context.newPage(), 'alice');
    expect(await rolesOf('alice')).not.toContain('Power User');
  } finally {
    await context.close();
  }
});

test('the local administrator still signs in with a password (break-glass)', async ({ page }) => {
  await page.goto('/pentaho/Login?local=1');
  await page.locator('input[name="j_username"]').fill(ADMIN.user);
  await page.locator('input[name="j_password"]').fill(ADMIN.password);
  await page.keyboard.press('Enter');
  await page.waitForURL((url) => !url.pathname.endsWith('/Login'));
  expect(await sessionUser(page)).toBe(ADMIN.user);
});

test('administrators see the SSO users; others may not', async ({ page }) => {
  const users = await (await admin.get('/pentaho/plugin/helix-sso/api/users')).json();
  expect(users.enabled).toBe(true);
  expect(users.users.map((u: { name: string }) => u.name)).toContain('alice');
  expect(users.users.find((u: { name: string }) => u.name === 'alice').idp).toBe(IDP);
  await signInWithIdp(page, 'alice');
  expect((await page.request.get('/pentaho/plugin/helix-sso/api/users')).status()).toBe(403);
});

test("a report scheduled by an SSO user runs while they are signed out", async ({ page }) => {
  test.setTimeout(5 * 60_000);
  await signInWithIdp(page, 'alice');

  // Run once, two minutes from now, in this machine's time zone (sent with the schedule).
  const at = new Date(Date.now() + 2 * 60_000);
  const url = '/pentaho/plugin/scheduler-plugin/api/scheduler/job';
  const created = await page.request.post(url, {
    headers: { 'Content-Type': 'application/json', ...(await csrf(page, url)) },
    data: {
      jobName: OUTPUT,
      inputFile: REPORT,
      outputFile: '/home/alice',
      timeZone: Intl.DateTimeFormat().resolvedOptions().timeZone,
      simpleJobTrigger: {
        uiPassParam: 'RUN_ONCE', repeatInterval: 0, repeatCount: 0, endTime: null,
        startHour: at.getHours(), startMin: at.getMinutes(), startYear: at.getFullYear() - 1900, startMonth: at.getMonth(), startDay: at.getDate(),
      },
      jobParameters: [{ name: 'ActionAdapterQuartzJob-ActionUser', type: 'string', stringValue: ['alice'] }],
    },
  });
  expect(created.status(), await created.text()).toBe(200);

  await page.goto('/pentaho/Logout');
  await page.waitForURL(/\/pentaho\//);
  expect(await sessionUser(page)).toMatch(/HTTP 401/);

  // The administrator watches /home/alice until the output appears.
  type File = { id: string; name: string };
  const outputs = async (): Promise<File[]> => {
    const r = await admin.get('/pentaho/api/repo/files/:home:alice/children', { headers: { Accept: 'application/json' } });
    const body = await r.json();
    const files = body?.repositoryFileDto ?? [];
    return (Array.isArray(files) ? files : [files]).filter((f: File) => f.name.startsWith(OUTPUT));
  };
  await expect.poll(async () => (await outputs()).length, { timeout: 4 * 60_000, intervals: [10_000] }).toBeGreaterThan(0);

  // Clean up: delete the output for good.
  const ids = (await outputs()).map((f) => f.id).join(',');
  const removed = await admin.put('/pentaho/api/repo/files/deletepermanent', { headers: { 'Content-Type': 'text/plain' }, data: ids });
  expect(removed.ok(), `deleting ${ids}: ${removed.status()}`).toBe(true);
});

test('an SSO user makes an access token in the console and a desktop tool signs in with it', async ({ page, baseURL }) => {
  await signInWithIdp(page, 'alice');
  await page.goto('/pentaho/console/');
  await page.getByRole('button', { name: 'Account: alice' }).click();
  await page.getByRole('menuitem', { name: 'Access tokens' }).click();
  const dialog = page.getByRole('dialog', { name: 'Access tokens' });
  await dialog.getByLabel('Name').fill('e2e PDI check');
  await dialog.getByRole('button', { name: 'Make token' }).click();
  const value = await dialog.getByRole('textbox', { name: 'e2e PDI check' }).inputValue();
  expect(value).toMatch(/^hlx_[A-Za-z0-9_-]{43}$/);

  // As PDI does: Basic authentication with the user name and the token.
  const pdi = await apiRequest.newContext({ baseURL, httpCredentials: { username: 'alice', password: value, send: 'always' } });
  expect((await (await pdi.get('/pentaho/api/session/userName')).text()).trim()).toBe('alice');
  expect((await pdi.get('/pentaho/webservices/unifiedRepository?wsdl')).status()).toBe(200);
  // Not someone else's, and not in the browser form.
  const borrowed = await apiRequest.newContext({ baseURL, httpCredentials: { username: 'carol', password: value, send: 'always' } });
  expect((await borrowed.get('/pentaho/api/session/userName')).status()).toBe(401);
  const form = await apiRequest.newContext({ baseURL });
  await form.post('/pentaho/j_spring_security_check', { form: { j_username: 'alice', j_password: value }, maxRedirects: 0 });
  expect((await form.get('/pentaho/api/session/userName')).status()).toBe(401);

  // Revoking stops it at once.
  await dialog.getByRole('button', { name: 'Revoke e2e PDI check' }).click();
  await expect(dialog.getByText('You have no access tokens.')).toBeVisible();
  const after = await apiRequest.newContext({ baseURL, httpCredentials: { username: 'alice', password: value, send: 'always' } });
  expect((await after.get('/pentaho/api/session/userName')).status()).toBe(401);
  for (const c of [pdi, borrowed, form, after]) await c.dispose();
});

// Provider types on the console's Single sign-on screen (CWBA-354): set up with Keycloak's own terms,
// no issuer URL. The provider is removed again at the end.
const PRESET_KEYCLOAK = process.env.HELIX_KEYCLOAK_URL ?? 'http://localhost:8180';
const PRESET_SECRET_ENV = process.env.HELIX_SSO_SECRET_ENV ?? 'HELIX_SSO_KEYCLOAK_SECRET';

test('an administrator adds a provider by its type, tests it, and people sign in through it', async ({ page, browser }) => {
  await page.goto('/pentaho/Login?local=1');
  await page.locator('input[name="j_username"]').fill(ADMIN.user);
  await page.locator('input[name="j_password"]').fill(ADMIN.password);
  await page.keyboard.press('Enter');
  await page.waitForURL((url) => !url.pathname.endsWith('/Login'));
  // CWBA-786: Administration has grouped pages instead of tabs
  await openAdmin(page, 'Single sign-on');
  await page.getByRole('button', { name: 'Add identity provider' }).click();

  const d = page.getByRole('dialog', { name: 'Add identity provider' });
  await d.getByLabel('Provider', { exact: true }).selectOption('keycloak');
  await d.getByLabel('ID', { exact: true }).fill('kc-preset');
  await d.getByLabel('Button label', { exact: true }).fill('Keycloak preset');
  await d.getByLabel('Keycloak address', { exact: true }).fill(PRESET_KEYCLOAK);
  await d.getByLabel('Realm', { exact: true }).fill('helix');
  await expect(d.getByText(`Helix works out the issuer: ${PRESET_KEYCLOAK}/realms/helix`)).toBeVisible();
  await d.getByRole('button', { name: 'Test connection' }).click();
  await expect(d.getByText(/can reach this provider/)).toBeVisible();
  await d.getByLabel('Client ID', { exact: true }).fill('helix-server');
  await d.getByRole('radio', { name: 'Read it from an environment variable on the server' }).check();
  await d.getByLabel('Environment variable name', { exact: true }).fill(PRESET_SECRET_ENV);
  await d.getByRole('button', { name: 'Done' }).click();
  await saveSettings(page);

  // the file follows the preset: no issuer URL copied in
  const settings = await (await admin.get('/pentaho/plugin/helix-sso/api/settings')).json();
  const saved = settings.registrations.find((r: { id: string }) => r.id === 'kc-preset');
  expect(saved).toMatchObject({ provider: 'keycloak', issuerUriOverride: null, issuerUri: `${PRESET_KEYCLOAK}/realms/helix` });

  const context = await browser.newContext();
  try {
    const visitor = await context.newPage();
    await visitor.goto('/pentaho/Login');
    await visitor.getByRole('link', { name: 'Sign in with Keycloak preset' }).click();
    await visitor.locator('#username').fill('carol');
    await visitor.locator('#password').fill('carol-e2e-pw');
    await visitor.locator('#kc-login').click();
    await visitor.waitForURL((url) => url.pathname.startsWith('/pentaho/') && !url.pathname.includes('/login/oauth2/'));
    expect(await sessionUser(visitor)).toBe('carol');
  } finally {
    await context.close();
    // put things back: the provider (from the screen) and carol's SSO record (released for the next run)
    await page.getByRole('button', { name: 'Remove Keycloak preset' }).click();
    await page.getByRole('dialog', { name: 'Remove kc-preset?' }).getByRole('button', { name: 'Remove' }).click();
    await saveSettings(page);
    await admin.delete('/pentaho/plugin/helix-sso/api/users/carol', { headers: await csrf(page, '/pentaho/plugin/helix-sso/api/users/carol') });
  }
});

// Bearer tokens on the API (CWBA-294). Needs the plugin's bearer-audience and service-account settings
// (see helix-sso-plugin/README.md) and HELIX_SSO_AUTOMATION_SECRET (keycloak.sh secret automation).
const KEYCLOAK = process.env.HELIX_KEYCLOAK_URL ?? 'http://localhost:8180';
const AUTOMATION_SECRET = process.env.HELIX_SSO_AUTOMATION_SECRET ?? '';
const SERVICE_USER = process.env.HELIX_SSO_SERVICE_USER ?? 'svc-automation';

async function keycloakToken(form: Record<string, string>) {
  const kc = await apiRequest.newContext();
  const r = await kc.post(`${KEYCLOAK}/realms/helix/protocol/openid-connect/token`, { form });
  expect(r.status(), await r.text()).toBe(200);
  const token = (await r.json()).access_token as string;
  await kc.dispose();
  return token;
}

test('a service holding identity provider credentials calls the API with a bearer token, statelessly', async ({ baseURL, page }) => {
  test.skip(!AUTOMATION_SECRET, 'Set HELIX_SSO_AUTOMATION_SECRET to run the bearer-token checks.');
  const token = await keycloakToken({ grant_type: 'client_credentials', client_id: 'helix-automation', client_secret: AUTOMATION_SECRET });
  const service = await apiRequest.newContext({ baseURL, extraHTTPHeaders: { Authorization: `Bearer ${token}` } });
  expect((await (await service.get('/pentaho/api/session/userName')).text()).trim()).toBe(SERVICE_USER);
  expect((await service.get('/pentaho/api/repo/files/:public/children')).status()).toBe(200);
  // Stateless: the cookie of a bearer call signs nothing in.
  const cookies = (await service.storageState()).cookies;
  const replay = await apiRequest.newContext({ baseURL, storageState: { cookies, origins: [] } });
  expect((await replay.get('/pentaho/api/session/userName')).status()).toBe(401);
  // A token that has been tampered with is refused, with the bearer challenge.
  const [h, p, sig] = token.split('.');
  const forged = await apiRequest.newContext({ baseURL, extraHTTPHeaders: { Authorization: `Bearer ${h}.${p}x.${sig}` } });
  const refused = await forged.get('/pentaho/api/session/userName');
  expect(refused.status()).toBe(401);
  expect(refused.headers()['www-authenticate']).toBe('Bearer error="invalid_token"');
  // A bearer request that brings a session cookie (even an anonymous one) is refused, and the session stays anonymous.
  const browserish = await apiRequest.newContext({ baseURL });
  expect(await (await browserish.get('/pentaho/webcontext.js')).text()).toContain('SESSION_NAME = "anonymousUser"');
  expect((await browserish.get('/pentaho/api/session/userName', { headers: { Authorization: `Bearer ${token}` } })).status()).toBe(400);
  expect((await browserish.get('/pentaho/api/session/userName')).status()).toBe(401);
  expect(await (await browserish.get('/pentaho/webcontext.js')).text()).toContain('SESSION_NAME = "anonymousUser"');
  await browserish.dispose();
  // A user's own token works once they have signed in to Helix through the provider.
  await signInWithIdp(page, 'alice');
  const aliceToken = await keycloakToken({ grant_type: 'password', client_id: 'helix-cli', username: 'alice', password: 'alice-e2e-pw', scope: 'openid' });
  const alice = await apiRequest.newContext({ baseURL, extraHTTPHeaders: { Authorization: `Bearer ${aliceToken}` } });
  expect((await (await alice.get('/pentaho/api/session/userName')).text()).trim()).toBe('alice');
  for (const c of [service, replay, forged, alice]) await c.dispose();
});

