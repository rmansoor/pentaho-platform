/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { expect, test as base, type APIRequestContext, type Page } from '@playwright/test';

/*
 * What the end-to-end tests share. Each test makes its own users and content through these fixtures,
 * which remove them afterwards, also when the test failed. The `page` of a test is signed in as the
 * administrator (sign-in.setup.ts); everyone else signs in on a page of their own, from `visitor()`.
 */

/** For users that exist only during one test, on a server that is thrown away. */
export const PASSWORD = 'E2e-first-1';

/**
 * The start of every name a test makes (users, folders). A shared server's live check sets its own, e.g.
 * HELIX_E2E_PREFIX=lc-S, so its leftovers are easy to tell from anyone else's.
 */
export const PREFIX = process.env.HELIX_E2E_PREFIX ?? 'e2e';

const API = '/pentaho/api';

/** A password as the console sends it, so that it doesn't show in logs (src/api/admin.ts). */
const encoded = (password: string) => `ENC:${Buffer.from(password).toString('base64')}`;
/** A repository path as the file endpoints take it: ":" for "/". */
export const pathId = (path: string) => encodeURIComponent(path.replaceAll('/', ':'));

/**
 * The CSRF header for a write made through a signed-in session (CWBA-746): the server refuses such a write without
 * it (403, X-CSRF-REJECTED). GET /api/csrf/token?url=<absolute target> names the header and its token; a server
 * without the check answers with neither, and then nothing is sent.
 */
export async function csrfHeaders(request: APIRequestContext, path: string): Promise<Record<string, string>> {
  const target = new URL(path, process.env.HELIX_URL ?? 'http://localhost:8090').href;
  const response = await request.get(`${API}/csrf/token?url=${encodeURIComponent(target)}`);
  const h = response.headers();
  return response.ok() && h['x-csrf-header'] && h['x-csrf-token'] ? { [h['x-csrf-header']]: h['x-csrf-token'] } : {};
}

/** What only the administrator can do: prepare a test and clean up after it. */
export class Server {
  constructor(private readonly request: APIRequestContext) {}

  private async put(path: string, options: Parameters<APIRequestContext['put']>[1] = {}) {
    const headers = { ...(options.headers ?? {}), ...(await csrfHeaders(this.request, `${API}${path}`)) };
    const response = await this.request.put(`${API}${path}`, { ...options, headers });
    expect(response.ok(), `PUT ${path}: ${response.status()}`).toBe(true);
  }

  async createUser(name: string, roles: string[] = []) {
    await this.put('/userroledao/createUser', { data: { userName: name, password: encoded(PASSWORD) } });
    if (roles.length > 0) await this.put(`/userroledao/assignRoleToUser?userName=${name}&roleNames=${encodeURIComponent(roles.join('\t'))}`);
  }

  /** A role holding these permissions (logical role ids), made again if a cut-off run left it. */
  async createRole(name: string, permissions: string[]) {
    await this.deleteRole(name);
    await this.put(`/userroledao/createRole?roleName=${encodeURIComponent(name)}`);
    await this.put('/userroledao/roleAssignments', { data: { assignments: [{ roleName: name, logicalRoles: permissions }] } });
  }

  async names(kind: 'users' | 'roles'): Promise<string[]> {
    const response = await this.request.get(`${API}/userroledao/${kind}`, { headers: { Accept: 'application/json' } });
    expect(response.ok(), `GET ${kind}: ${response.status()}`).toBe(true);
    return [((await response.json()) as Record<string, string | string[] | null>)[kind] ?? []].flat();
  }

  /** Removes the user, if there still is one, and their home folder. */
  async deleteUser(name: string) {
    if ((await this.names('users')).includes(name)) await this.put(`/userroledao/deleteUsers?userNames=${name}`);
    await this.deleteFile(`/home/${name}`);
  }

  async deleteRole(name: string) {
    if ((await this.names('roles')).includes(name)) await this.put(`/userroledao/deleteRoles?roleNames=${name}`);
  }

  /** The file's ID, or null if it doesn't exist (the server answers 204). */
  private async idOf(path: string): Promise<string | null> {
    const response = await this.request.get(`${API}/repo/files/${pathId(path)}/properties`, { headers: { Accept: 'application/json' } });
    return response.status() === 200 ? ((await response.json()) as { id: string }).id : null;
  }

  /** Deletes a file or folder for good; nothing happens if it doesn't exist. */
  async deleteFile(path: string) {
    const id = await this.idOf(path);
    if (id) await this.put('/repo/files/deletepermanent', { data: id, headers: { 'Content-Type': 'text/plain' } });
  }

  async createFolder(path: string) {
    await this.put(`/repo/dirs/${pathId(path)}`);
  }

  async copyInto(folder: string, path: string) {
    const id = await this.idOf(path);
    expect(id, `${path} is in the sample data`).not.toBeNull();
    await this.put(`/repo/files/${pathId(folder)}/children?mode=1`, { data: id!, headers: { 'Content-Type': 'text/plain' } });
  }

  /** The names of what is in a folder, sorted. */
  async list(folder: string): Promise<string[]> {
    const response = await this.request.get(`${API}/repo/files/${pathId(folder)}/children?showHidden=true&filter=*`, { headers: { Accept: 'application/json' } });
    expect(response.ok(), `list ${folder}: ${response.status()}`).toBe(true);
    // an empty folder has a null in place of its files
    const { repositoryFileDto } = (await response.json()) as { repositoryFileDto?: { name: string } | ({ name: string } | null)[] | null };
    return [repositoryFileDto].flat().flatMap((file) => file?.name ?? []).sort();
  }

  async read(path: string): Promise<Buffer> {
    const response = await this.request.get(`${API}/repo/files/${pathId(path)}/download?withManifest=false`);
    expect(response.ok(), `download ${path}: ${response.status()}`).toBe(true);
    return response.body();
  }

  /** Deletes a database connection; nothing happens if it doesn't exist. */
  async deleteConnection(name: string) {
    const connections = '/pentaho/plugin/data-access/api/datasource/jdbc/connection';
    const response = await this.request.get(connections, { headers: { Accept: 'application/json' } });
    expect(response.ok(), `list connections: ${response.status()}`).toBe(true);
    if (!(await response.text()).includes(`"${name}"`)) return;
    const target = `${connections}/${encodeURIComponent(name)}`;
    const removed = await this.request.delete(target, { headers: await csrfHeaders(this.request, target) });
    expect(removed.ok(), `delete connection ${name}: ${removed.status()}`).toBe(true);
  }

  /**
   * Takes a connection off Studio Reporting's approved data sources (CWBA-1281), keeping the rest of the list; nothing
   * happens without Studio Reporting or when it isn't there.
   */
  async disallowInReports(name: string) {
    const sources = '/pentaho/plugin/studio-reporting/api/sources';
    const response = await this.request.get(sources, { headers: { Accept: 'application/json' } });
    if (!response.ok()) return;
    const { approved } = (await response.json()) as { approved: { sql: { name: string }[]; olap: unknown[] } };
    if (!approved.sql.some((s) => s.name === name)) return;
    const body = { sql: approved.sql.filter((s) => s.name !== name), olap: approved.olap };
    // CWBA-1391: a save names the version it was made from
    const version = response.headers()['etag'];
    const saved = await this.request.put(sources, { data: body, headers: { ...(await csrfHeaders(this.request, sources)), ...(version ? { 'If-Match': version } : {}) } });
    expect(saved.ok(), `take ${name} off the report data sources: ${saved.status()}`).toBe(true);
  }

  /** Deletes the schedules with this name. */
  async deleteSchedules(name: string) {
    const jobs = '/pentaho/plugin/scheduler-plugin/api/scheduler';
    const response = await this.request.get(`${jobs}/getJobs`, { headers: { Accept: 'application/json' } });
    expect(response.ok(), `getJobs: ${response.status()}`).toBe(true);
    type Job = { jobId: string; jobName: string };
    const { job } = ((await response.json()) ?? {}) as { job?: Job | Job[] | null };
    for (const { jobId } of [job ?? []].flat().filter((j) => j.jobName === name)) {
      const removed = await this.request.delete(`${jobs}/removeJob`, {
        data: { jobId },
        headers: { Accept: 'text/plain', ...(await csrfHeaders(this.request, `${jobs}/removeJob`)) },
      });
      expect(removed.ok(), `removeJob ${name}: ${removed.status()}`).toBe(true);
    }
  }
}

interface Fixtures {
  server: Server;
  /** Makes a user for this test: `const ann = await newUser('ann')`. */
  newUser: (name: string, roles?: string[]) => Promise<string>;
  /** Makes a folder under Public for this test and gives its path. */
  newFolder: (name: string) => Promise<string>;
  /** A page in a browser of its own, where nobody is signed in. */
  visitor: () => Promise<Page>;
}

export const test = base.extend<Fixtures>({
  server: async ({ playwright, baseURL }, use) => {
    const request = await playwright.request.newContext({ baseURL, storageState: 'e2e/.auth/session.json' });
    await use(new Server(request));
    await request.dispose();
  },
  newUser: async ({ server }, use) => {
    const made: string[] = [];
    await use(async (name, roles) => {
      const user = `${PREFIX}-${name}`;
      await server.deleteUser(user); // left over from a run that was cut off
      made.push(user);
      await server.createUser(user, roles);
      return user;
    });
    for (const user of made) await server.deleteUser(user);
  },
  newFolder: async ({ server }, use) => {
    const made: string[] = [];
    await use(async (name) => {
      const folder = `/public/${PREFIX}-${name}`;
      await server.deleteFile(folder);
      made.push(folder);
      await server.createFolder(folder);
      return folder;
    });
    for (const folder of made) await server.deleteFile(folder);
  },
  visitor: async ({ browser }, use) => {
    const pages: Page[] = [];
    await use(async () => {
      const context = await browser.newContext({ storageState: { cookies: [], origins: [] } });
      const page = await context.newPage();
      pages.push(page);
      return page;
    });
    for (const page of pages) await page.context().close();
  },
});

/** Sends the login page's form once, and waits for the answer. Opens the login page if the browser isn't there. */
export async function sendLogin(page: Page, user: string, password = PASSWORD) {
  if (!new URL(page.url(), 'http://none').pathname.endsWith('/Login')) await page.goto('/pentaho/Login');
  await showPasswordForm(page);
  await page.getByLabel('User name').fill(user);
  await page.getByLabel('Password').fill(password);
  const answer = page.waitForResponse((r) => r.url().includes('/j_spring_security_check'));
  await page.getByRole('button', { name: 'Sign in' }).click();
  await answer;
  await page.waitForLoadState();
}

/** With single sign-on set up, the sign-in page folds the password form under "Use a password instead". */
export async function showPasswordForm(page: Page) {
  const folded = page.getByText('Use a password instead');
  if (await folded.isVisible() && !(await page.getByLabel('User name').isVisible())) await folded.click();
}

/** Signs in and opens the console's Home. */
export async function signIn(page: Page, user: string, password = PASSWORD) {
  await sendLogin(page, user, password);
  await page.goto('/pentaho/console/home');
  await expect(account(page, user)).toBeVisible();
}

/** The account button at the foot of the menu; it names who is signed in. */
export const account = (page: Page, user: string) => page.getByRole('button', { name: `Account: ${user}`, exact: true });

/**
 * Opens Administration at one of its pages, by its name in the side list (CWBA-786: grouped pages instead of tabs). A
 * page that needs attention has a dot after its name, so the name is matched at the start.
 */
export async function openAdmin(page: Page, name: string) {
  await page.goto('/pentaho/console/admin');
  const escaped = name.replace(/[.*+?^${}()|[\]\\]/g, '\\$&');
  await adminPage(page, new RegExp(`^${escaped}(\\s|$)`)).click();
  await expect(adminPage(page, new RegExp(`^${escaped}(\\s|$)`))).toHaveAttribute('aria-current', 'page');
}

/** A page's button in Administration's side list. */
export const adminPage = (page: Page, name: string | RegExp, nav = 'Administration pages') =>
  page.getByRole('navigation', { name: nav }).getByRole('button', { name });

/** A report of the sample data that runs without choosing anything: its parameters have defaults. */
// CWBA-525: the retail sample (a Quick report saved as .prpt, no prompt)
export const REPORT = { folder: '/public/Retail/Reports', file: 'Top Products.prpt', title: 'Top Products' };

/** The rows of the folder's file table. */
export const fileRow = (page: Page, text: string) => page.getByRole('grid', { name: /^Files in / }).getByRole('row').filter({ hasText: text });

export async function openFolder(page: Page, folder: string) {
  await page.goto(`/pentaho/console/files?path=${encodeURIComponent(folder)}`);
  await expect(page.getByRole('heading', { level: 1, name: folder.slice(folder.lastIndexOf('/') + 1) })).toBeVisible();
}

/** Opens the menu of a file in the folder on screen, and chooses from it. */
export async function chooseFor(page: Page, title: string, action: string | RegExp) {
  await fileRow(page, title).getByRole('button', { name: /^Actions for / }).click();
  await page.getByRole('menuitem', { name: action }).click();
}
