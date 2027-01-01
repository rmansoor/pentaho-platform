/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import type { Page } from '@playwright/test';

/*
 * Every screen the browser gates check. Each route in src/app/router.tsx needs at least one entry
 * (routes.test.ts fails otherwise); Administration has one per tab, because its tabs share an address.
 */
export interface Screen {
  /** Names the screen in reports and in axe-baseline.json. Keep it stable. */
  name: string;
  /** The route's path as router.tsx declares it. */
  route: string;
  /** The address to open, under /pentaho/console. */
  url: string;
  /** What is on the page once it has loaded its data. */
  ready: (page: Page) => Promise<void>;
}

const heading = (name: string) => async (page: Page) => page.getByRole('main').getByRole('heading', { name, exact: true, level: 1 }).waitFor();
const text = (value: string) => async (page: Page) => page.getByRole('main').getByText(value, { exact: true }).first().waitFor();

/** An Administration page (CWBA-786: grouped pages in a side list), opened from the side list. */
const adminTab = (name: string, tab: string, ready: (page: Page) => Promise<void>): Screen => ({
  name,
  route: '/admin',
  url: '/admin',
  ready: async (page) => {
    await page.getByRole('navigation', { name: 'Administration pages' }).getByRole('button', { name: tab, exact: true }).click();
    await ready(page);
  },
});
/** A page's own card, by its heading (the side list has headings too). */
const card = (name: string) => async (page: Page) => page.getByRole('main').getByRole('heading', { name, exact: true }).first().waitFor();

const REPORT = encodeURIComponent('/public/Steel Wheels/Reports/Top Customers.prpt');

export const SCREENS: Screen[] = [
  { name: 'home', route: '/home', url: '/home', ready: heading('Home') },
  {
    name: 'files',
    route: '/files',
    url: `/files?path=${encodeURIComponent('/public/Steel Wheels/Reports')}`,
    ready: text('Income Statement'),
  },
  { name: 'trash', route: '/files/trash', url: '/files/trash', ready: text('The trash is empty') },
  { name: 'schedules', route: '/schedules', url: '/schedules', ready: text('Orders refresh') },
  { name: 'datasources', route: '/connections', url: '/connections', ready: text('AgileBI') },
  { name: 'connections-cloud', route: '/connections', url: '/connections?tab=cloud', ready: text('Cloud storage an administrator shared with you, and what you may do with each.') },
  { name: 'datasets', route: '/datasets', url: '/datasets', ready: text('Steel Wheels orders') },
  { name: 'dataset-new', route: '/datasets/new', url: '/datasets/new', ready: text('Where does the data come from?') },
  { name: 'dataset-edit', route: '/datasets/$id', url: '/datasets/orders', ready: text('Where does the data come from?') },
  adminTab('admin-users', 'Users', text('tiffany')),
  adminTab('admin-roles', 'Roles', text('Business Analyst')),
  adminTab('admin-permissions', 'Permissions', text('Business Analyst')),
  adminTab('admin-connections', 'Connections', text('VFS connections')),
  adminTab('admin-storage', 'Data storage', text('Transformations for datasets')),
  adminTab('admin-maintenance', 'Maintenance', text('Automatic clean-up')),
  adminTab('admin-tokens', 'Tokens for scripts', card('Tokens for scripts')),
  adminTab('admin-pdi', 'Pipeline runs', card('Pipelines on this server')),
  // CWBA-1489: the sample brand (Acme Analytics) with its preview
  adminTab('admin-branding', 'Branding', text('Identity')),
  adminTab('admin-mail', 'Mail server', async (page) => page.getByRole('main').getByRole('textbox', { name: 'Mail server (SMTP host)' }).waitFor()),
  { name: 'report', route: '/view', url: `/view?path=${REPORT}`, ready: text('How many') },
  { name: 'content', route: '/content', url: '/content?url=/pentaho/plugin/sample/page&title=Sample', ready: heading('Sample') },
  // CWBA-829: the plugin in the frame has a dialog open, so the console's chrome is dimmed and inert.
  {
    name: 'content-plugin-dialog',
    route: '/content',
    url: '/content?url=/pentaho/plugin/sample/page&title=Sample',
    ready: async (page) => {
      await heading('Sample')(page);
      await page.waitForFunction(() => 'mantle_notifyGlasspaneListeners' in window);
      await page.evaluate(() => (window as unknown as { mantle_notifyGlasspaneListeners: (shown: boolean) => void }).mantle_notifyGlasspaneListeners(true));
      await page.getByTestId('console-dim').first().waitFor();
    },
  },
  // The sample session has no plugin areas, so this is the route's "not found" state. Its loaded
  // state is the same header and frame as `content`.
  { name: 'plugin-area', route: '/p/$id', url: '/p/sample', ready: heading('Not found') },
  { name: 'not-found', route: '(not found)', url: '/no-such-page', ready: text('Page not found') },
];

/** Routes that only send the browser on to another one. */
export const REDIRECTS = ['/', '/index.html', '/datasources'];
