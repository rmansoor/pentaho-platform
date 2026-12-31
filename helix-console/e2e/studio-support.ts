/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { expect, type APIRequestContext, type Browser, type Locator, type Page } from '@playwright/test';
import { csrfHeaders, PASSWORD, pathId, test as base } from './support';

/*
 * What the Studio checks (Studio Analysis, Studio Dashboards, Studio Models, XMLA) share. They run on the SaaS sample
 * (catalog SaaS, connection SaaS), which every Helix server has, and need no other sample package.
 *
 * Everything a test makes is named with E2E_PREFIX (default "e2e"; "lc-a" on a shared server's live check) and removed
 * after the test, also when it failed.
 */

export const PREFIX = process.env.E2E_PREFIX ?? 'e2e';

export const OLAP = '/pentaho/plugin/analytics-studio/api/olap';
export const CATALOGS = '/pentaho/plugin/data-access/api/datasource/analysis/catalog';

/** A write through the signed-in session, with the CSRF header the server asks for. */
export async function write(request: APIRequestContext, method: 'put' | 'post' | 'delete', path: string, options: Parameters<APIRequestContext['put']>[1] = {}) {
  const headers = { ...(options.headers ?? {}), ...(await csrfHeaders(request, path)) };
  return request.fetch(path, { ...options, method: method.toUpperCase(), headers });
}

/** Saves a Studio file (analysis, dashboard) as JSON at a repository path. */
export async function saveJson(request: APIRequestContext, path: string, body: unknown) {
  const r = await write(request, 'put', `/pentaho/api/repo/files/${pathId(path)}`, { headers: { 'Content-Type': 'text/plain' }, data: JSON.stringify(body) });
  expect(r.status(), `save ${path}`).toBe(200);
}

/** The catalogs Studio Analysis lists (its OLAP service's list, CWBA-1076). */
export async function listedCatalogs(request: APIRequestContext): Promise<Set<string>> {
  const response = await request.get(`${OLAP}/cubes`, { timeout: 60_000 });
  expect(response.ok(), `list the cubes: ${response.status()}`).toBe(true);
  return new Set(((await response.json()) as { catalog: string }[]).map((c) => c.catalog));
}

export const OPTIONS = { showEmpty: false, grandTotalRows: true, grandTotalCols: false, legend: 'top', dataLabels: false, palette: 'studio', emptyCellText: '-', autoRefresh: true };

const level = (hierarchy: string, name: string, caption = name) => ({ level: `[${hierarchy}].[${name}]`, hierarchy: `[${hierarchy}]`, caption });

/** SaaS / Billing fields. Account × Day × Payment Method × Invoice Status is about 97 million combinations; 27,000 have invoices. */
export const BILLING = {
  account: level('Account', 'Account'),
  day: level('Date', 'Day'),
  year: level('Date', 'Year'),
  payment: level('Payment Method', 'Payment Method'),
  status: level('Invoice Status', 'Invoice Status'),
  country: level('Geography', 'Country'),
  invoices: { id: 'm1', kind: 'base', base: '[Measures].[Invoices]', caption: 'Invoices' },
};

/** An analysis of SaaS / Billing invoices. */
export const billing = (title: string, rows: object[], extra: Record<string, unknown> = {}) => ({
  version: 1, kind: 'analysis', title, catalog: 'SaaS', cube: 'Billing', rows, columns: [], measures: [BILLING.invoices], filters: [],
  view: 'table', options: OPTIONS, ...extra,
});

export const editAnalysis = (path: string) => `/pentaho/api/repos/${pathId(path)}/xview.edit`;
export const viewDashboard = (path: string) => `/pentaho/api/repos/${pathId(path)}/xboard.view`;

/** The analysis' pivot table. */
export const pivot = (page: Page) => page.getByRole('main').getByRole('table');

/** `folder`: a new folder under Public for the test, removed after it. */
export const test = base.extend<{ folder: string }>({
  folder: async ({ server }, use, info) => {
    const story = info.tags.find((t) => /^@CWBA-\d+$/.test(t))?.slice(1).toLowerCase() ?? 'studio';
    const folder = `/public/${PREFIX}-${story}-${Date.now().toString(36)}`;
    await server.createFolder(folder);
    await use(folder);
    await server.deleteFile(folder);
  },
});
export { expect };

/** With E2E_EVIDENCE set (a live check), a screenshot of the step in <E2E_EVIDENCE>/<story>/<step>.png. */
export async function evidence(page: Page, story: string, step: string) {
  const dir = process.env.E2E_EVIDENCE;
  if (dir) await page.screenshot({ path: `${dir}/${story}/${step}.png` });
}

/** The contrast of an element's text with the first background behind it (WCAG 1.4.3). */
export async function contrast(locator: Locator): Promise<number> {
  await locator.waitFor({ timeout: 30_000 });
  return locator.evaluate((el) => {
    const parse = (c: string) => (c.match(/[\d.]+/g) ?? []).map(Number);
    const lum = ([r, g, b]: number[]) => {
      const f = (v: number) => ((v /= 255) <= 0.03928 ? v / 12.92 : ((v + 0.055) / 1.055) ** 2.4);
      return 0.2126 * f(r!) + 0.7152 * f(g!) + 0.0722 * f(b!);
    };
    let bg = [255, 255, 255];
    for (let e: Element | null = el; e; e = e.parentElement) {
      const p = parse(getComputedStyle(e).backgroundColor);
      if (p.length < 4 || p[3]! > 0) { bg = p; break; }
    }
    const [a, b] = [lum(parse(getComputedStyle(el).color)), lum(bg)];
    return (Math.max(a, b) + 0.05) / (Math.min(a, b) + 0.05);
  });
}

/**
 * A page signed in as a user who holds only `role` ('Power User' or 'Report Author'). On a shared server, name an
 * existing one: HELIX_POWER_USER / HELIX_POWER_USER_PASSWORD (or HELIX_REPORT_AUTHOR...), and with ..._STATE a saved
 * session of it, which saves a second sign-in. Otherwise a user is made for the test and removed after it.
 */
export async function roleUser(browser: Browser, newUser: (name: string, roles?: string[]) => Promise<string>, role: 'Power User' | 'Report Author'): Promise<Page> {
  const env = `HELIX_${role.toUpperCase().replace(' ', '_')}`;
  const state = process.env[`${env}_STATE`];
  if (state) return (await browser.newContext({ storageState: state })).newPage();
  const user = process.env[env] ?? (await newUser(role.toLowerCase().replace(' ', '-'), [role]));
  const password = process.env[env] ? process.env[`${env}_PASSWORD`]! : PASSWORD;
  const page = await (await browser.newContext({ storageState: { cookies: [], origins: [] } })).newPage();
  await page.goto('/pentaho/Login?local=1');
  await page.locator('input[name="j_username"]').fill(user);
  await page.locator('input[name="j_password"]').fill(password);
  await page.keyboard.press('Enter');
  await page.waitForURL((url) => !url.pathname.endsWith('/Login') || url.search.includes('login_error'), { timeout: 30_000 });
  // a refused sign-in is never retried: it counts towards the lock-out
  expect(page.url(), `the sign-in of ${user}`).not.toMatch(/login_error|\/Login$/);
  return page;
}

/** Skips the test when the server doesn't have this plugin (the Studio plugins are not on every server). */
export async function requirePlugin(page: Page, id: string) {
  const installed = await page.request.get('/pentaho/api/plugin-manager/v1/installed', { headers: { Accept: 'application/json' } });
  const ids = installed.ok() ? ((await installed.json()) as { plugins: { id: string }[] }).plugins.map((p) => p.id) : [];
  test.skip(!ids.includes(id), `${id} is not installed on this server`);
}
