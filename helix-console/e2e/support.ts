import { expect, test as base, type APIRequestContext, type Page } from '@playwright/test';

/*
 * What the end-to-end tests share. Each test makes its own users and content through these fixtures,
 * which remove them afterwards, also when the test failed. The `page` of a test is signed in as the
 * administrator (sign-in.setup.ts); everyone else signs in on a page of their own, from `visitor()`.
 */

/** For users that exist only during one test, on a server that is thrown away. */
export const PASSWORD = 'E2e-first-1';

const API = '/pentaho/api';

/** A password as the console sends it, so that it doesn't show in logs (src/api/admin.ts). */
const encoded = (password: string) => `ENC:${Buffer.from(password).toString('base64')}`;
/** A repository path as the file endpoints take it: ":" for "/". */
export const pathId = (path: string) => encodeURIComponent(path.replaceAll('/', ':'));

/** What only the administrator can do: prepare a test and clean up after it. */
export class Server {
  constructor(private readonly request: APIRequestContext) {}

  private async put(path: string, options: Parameters<APIRequestContext['put']>[1] = {}) {
    const response = await this.request.put(`${API}${path}`, options);
    expect(response.ok(), `PUT ${path}: ${response.status()}`).toBe(true);
  }

  async createUser(name: string, roles: string[] = []) {
    await this.put('/userroledao/createUser', { data: { userName: name, password: encoded(PASSWORD) } });
    if (roles.length > 0) await this.put(`/userroledao/assignRoleToUser?userName=${name}&roleNames=${encodeURIComponent(roles.join('\t'))}`);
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

  /** Deletes a file or folder for good; nothing happens if it doesn't exist (204). */
  async deleteFile(path: string) {
    const response = await this.request.get(`${API}/repo/files/${pathId(path)}/properties`, { headers: { Accept: 'application/json' } });
    if (response.status() !== 200) return;
    const { id } = (await response.json()) as { id: string };
    await this.put('/repo/files/deletepermanent', { data: id, headers: { 'Content-Type': 'text/plain' } });
  }
}

interface Fixtures {
  server: Server;
  /** Makes a user for this test: `const ann = await newUser('ann')`. */
  newUser: (name: string, roles?: string[]) => Promise<string>;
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
      const user = `e2e-${name}`;
      await server.deleteUser(user); // left over from a run that was cut off
      made.push(user);
      await server.createUser(user, roles);
      return user;
    });
    for (const user of made) await server.deleteUser(user);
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
  await page.getByLabel('User name').fill(user);
  await page.getByLabel('Password').fill(password);
  const answer = page.waitForResponse((r) => r.url().includes('/j_spring_security_check'));
  await page.getByRole('button', { name: 'Sign in' }).click();
  await answer;
  await page.waitForLoadState();
}

/** Signs in and opens the console's Home. */
export async function signIn(page: Page, user: string, password = PASSWORD) {
  await sendLogin(page, user, password);
  await page.goto('/pentaho/console/home');
  await expect(account(page, user)).toBeVisible();
}

/** The account button at the foot of the menu; it names who is signed in. */
export const account = (page: Page, user: string) => page.getByRole('button', { name: `Account: ${user}`, exact: true });

/** Opens Administration at one of its tabs. */
export async function openAdmin(page: Page, tab: string) {
  await page.goto('/pentaho/console/admin');
  await page.getByRole('tab', { name: tab, exact: true }).click();
}
