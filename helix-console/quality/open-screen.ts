/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { expect, type Page } from '@playwright/test';
import type { Screen } from './screens';

export const THEMES = ['light', 'dark'] as const;
export type Theme = (typeof THEMES)[number];

/** Just after the sample data's latest dates, so "Today", next runs and ages never change. */
const NOW = new Date('2026-11-25T18:30:00-05:00');

const frame = (title: string) => `<!doctype html><html lang="en"><head><title>${title}</title></head><body><main><h1>${title}</h1></main></body></html>`;

/** The few server answers the sample sources (src/api/mock) don't cover. */
const ANSWERS: Array<{ path: RegExp; type: string; body: string }> = [
  // brand.css (CWBA-1487), which index.html links: empty, as the server answers without a brand, so the gates see Helix
  { path: /^\/pentaho\/api\/helix\/brand\.css$/, type: 'text/css', body: '' },
  { path: /^\/pentaho\/plugin\/reporting\/api\/jobs\/config$/, type: 'application/json', body: '{"supportAsync":false}' },
  { path: /^\/pentaho\/api\/repos\/[^/]+\/report$/, type: 'text/html', body: frame('Sample report') },
  { path: /^\/pentaho\/plugin\/sample\/page$/, type: 'text/html', body: frame('Sample plugin page') },
  // Studio Reporting's approved data sources (CWBA-1281): one connection allowed in reports, seen by an administrator
  { path: /^\/pentaho\/plugin\/studio-reporting\/api\/sources$/, type: 'application/json', body: '{"approved":{"sql":[{"name":"SampleData","label":"SampleData"}],"olap":[]},"admin":true}' },
  // the old samples' preview (CWBA-525): nothing left, as on a new server, so Maintenance shows no clean-up card
  { path: /^\/pentaho\/api\/system\/legacy-samples$/, type: 'application/json', body: '{"items":[],"dryRun":true,"applied":false}' },
  // connector data folders (CWBA-1371), seen by an administrator: DuckDB at its default, SQLite in a folder chosen here
  {
    path: /^\/pentaho\/api\/connectors\/v1\/data-folders$/,
    type: 'application/json',
    body: JSON.stringify({
      connectors: [
        { id: 'duckdb', name: 'DuckDB', folder: '/opt/pentaho-server/pentaho-solutions/system/connector-duckdb-data', source: 'default', chosen: null, property: 'helix.duckdb.root', environment: 'HELIX_DUCKDB_ROOT', error: null },
        { id: 'sqlite', name: 'SQLite', folder: '/srv/helix/sqlite', source: 'administration', chosen: '/srv/helix/sqlite', property: 'helix.sqlite.root', environment: 'HELIX_SQLITE_ROOT', error: null },
      ],
    }),
  },
];

/** Opens a screen with its data loaded and nothing moving, and fails if it needs a real server. */
export async function openScreen(page: Page, screen: Screen, theme: Theme) {
  const unanswered: string[] = [];
  await page.route((url) => /^\/pentaho\/(?!console\/)/.test(url.pathname), (route) => {
    const { pathname } = new URL(route.request().url());
    const answer = ANSWERS.find((a) => a.path.test(pathname));
    if (answer) return route.fulfill({ contentType: answer.type, body: answer.body });
    unanswered.push(`${route.request().method()} ${pathname}`);
    return route.abort();
  });
  await page.clock.setFixedTime(NOW);
  await page.emulateMedia({ colorScheme: theme, reducedMotion: 'reduce' });
  await page.goto(`/pentaho/console${screen.url}`);
  await page.addStyleTag({ content: '*,*::before,*::after{transition:none!important;animation:none!important;caret-color:transparent!important}' });
  await screen.ready(page);
  await expect(page.getByText('Loading…', { exact: true })).toHaveCount(0);
  await page.waitForLoadState('networkidle');
  await page.evaluate(() => document.fonts.ready);
  // A text whose area's texts weren't loaded (loadTexts in src/i18n) shows as its key.
  expect(await page.locator('body').innerText()).not.toMatch(/\b(admin|datasets)\.[a-z]+[A-Za-z.]*/);
  expect(unanswered, 'Requests with no sample answer: add them to src/api/mock, or to ANSWERS in quality/open-screen.ts').toEqual([]);
}
