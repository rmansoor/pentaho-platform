/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { createServer, type Server as HttpServer } from 'node:http';
import { randomBytes } from 'node:crypto';
import type { Locator, Page } from '@playwright/test';
import { pathId } from '../../e2e/support';
import { expect, test as base, ACCOUNTS } from '../support/fixtures';
import type { AdminApi } from '../support/admin-api';

/*
 * CWBA-982: Studio Dashboards on a real server, on the retail sample cube (Retail / Sales).
 *
 * The figures are never typed into the test: each check compares the dashboard with itself (a filtered widget's total
 * equals that member's row in the unfiltered widget, rows add up to their total), so new sample data doesn't break it.
 * The assistant uses a mock provider: an OpenAI-compatible endpoint this file starts on 127.0.0.1 (E2E_MOCK_AI_PORT,
 * 8971). It never calls a paid service.
 */

const HOME = `/home/${ACCOUNTS.analyst.user}/e2e-d982`;
const SHARED = '/public/e2e-d982';
const NEW = '/pentaho/api/repos/studio-dashboards/dashboards.new?type=dashboard';
const MOCK_PORT = Number(process.env.E2E_MOCK_AI_PORT ?? 8971);
const MOCK_ANSWER = 'E2E mock answer about this dashboard.';

const view = (path: string, hash = '') => `/pentaho/api/repos/${pathId(path)}/xboard.view${hash}`;
const money = (text: string) => Number(text.replace(/[^0-9.-]/g, ''));

/** An analysis of Net Sales by one level, shown as a table. */
const analysis = (title: string, level: string, hierarchy: string, caption: string) => ({
  version: 1, kind: 'analysis', title, catalog: 'Retail', cube: 'Sales',
  rows: [{ level, hierarchy, caption }], columns: [],
  measures: [{ id: 'm1', kind: 'base', base: '[Measures].[Net Sales]', caption: 'Net Sales', format: { category: 'number', decimals: 0 } }],
  filters: [], view: 'table', options: { showEmpty: false, grandTotalRows: true, grandTotalCols: false },
});

const CHANNEL = { kind: 'olapLevel', level: '[Channel].[Channel]', hierarchy: '[Channel]', caption: 'Channel' };

/** A Channel filter (buttons) and two tables listening to it; a click on a channel row filters the dashboard. */
const dashboard = (folder: string) => ({
  kind: 'dashboard', version: 2, title: 'E2E cross filter', rowHeight: 40,
  pages: [{ id: 'p1', title: 'Page 1', layouts: { lg: [{ i: 'f', x: 0, y: 0, w: 12, h: 2 }, { i: 'a', x: 0, y: 2, w: 6, h: 7 }, { i: 'b', x: 6, y: 2, w: 6, h: 7 }] } }],
  widgets: [
    { id: 'f', type: 'prompt', title: 'Channel', showTitle: true, prompt: { parameter: 'channel', control: 'buttons', multi: false,
      source: { type: 'olap', catalog: 'Retail', cube: 'Sales', level: '[Channel].[Channel]', hierarchy: '[Channel]' } } },
    { id: 'a', type: 'analysis', title: 'By channel', showTitle: true, path: `${folder}/by-channel.xview`, viewOverride: 'table',
      linkParameter: 'channel', bindings: [{ parameter: 'channel', target: CHANNEL }] },
    { id: 'b', type: 'analysis', title: 'By tier', showTitle: true, path: `${folder}/by-tier.xview`, viewOverride: 'table',
      bindings: [{ parameter: 'channel', target: CHANNEL }] },
  ],
  parameters: [{ name: 'channel', label: 'Channel', type: 'members', defaults: [] }],
});

type Writer = Pick<AdminApi, 'write'>;

async function put(api: Writer, path: string, body: unknown) {
  const r = await api.write('put', `/pentaho/api/repo/files/${pathId(path)}`, {
    headers: { 'Content-Type': 'text/plain' }, data: typeof body === 'string' ? body : JSON.stringify(body),
  });
  expect(r.status(), `save ${path}`).toBe(200);
}

/** The test dashboard and its two analyses in `folder`, written by `api` (its user owns them). */
async function makeBoard(api: Writer, folder: string): Promise<string> {
  await api.write('put', `/pentaho/api/repo/dirs/${pathId(folder)}`);
  await put(api, `${folder}/by-channel.xview`, analysis('E2E by channel', '[Channel].[Channel]', '[Channel]', 'Channel'));
  await put(api, `${folder}/by-tier.xview`, analysis('E2E by tier', '[Loyalty Tier].[Loyalty Tier]', '[Loyalty Tier]', 'Loyalty Tier'));
  await put(api, `${folder}/e2e-cross-filter.xboard`, dashboard(folder));
  return `${folder}/e2e-cross-filter.xboard`;
}

/** `board`: the test dashboard in the analyst's home; `sharedBoard`: the same in /public, made by the administrator. */
const test = base.extend<{ board: string; sharedBoard: string }>({
  board: async ({ admin, userApi }, use) => {
    await admin.server.deleteFile(HOME);
    await use(await makeBoard(userApi, HOME));
    await admin.server.deleteFile(HOME);
  },
  sharedBoard: async ({ admin }, use) => {
    await admin.server.deleteFile(SHARED);
    await use(await makeBoard(admin, SHARED));
    await admin.server.deleteFile(SHARED);
  },
});

/** The widget table whose first column is `header`. */
const table = (scope: Page | Locator, header: string) => {
  // the inner locator of `has` is relative to the table, so it must not carry the scope's own selector
  const root = 'page' in scope && typeof scope.page === 'function' ? scope.page() : (scope as Page);
  return scope.getByRole('table').filter({ has: root.getByRole('columnheader', { name: header, exact: true }) });
};

/** A table's body rows as [label, value], "Grand total" included. */
async function rows(t: Locator): Promise<Map<string, number>> {
  await expect(t.getByRole('rowheader', { name: 'Grand total' })).toBeVisible({ timeout: 60_000 });
  const out = new Map<string, number>();
  for (const row of await t.getByRole('rowgroup').nth(1).getByRole('row').all()) {
    const label = (await row.getByRole('rowheader').textContent())?.trim();
    const value = await row.getByRole('cell').last().textContent();
    if (label && value) out.set(label, money(value));
  }
  return out;
}

const sumOf = (r: Map<string, number>) => [...r].filter(([k]) => k !== 'Grand total').reduce((s, [, v]) => s + v, 0);

/** Waits until a table shows `total` as its grand total, then returns its rows. */
async function rowsWithTotal(t: Locator, total: number) {
  await expect(t.getByRole('row').filter({ has: t.page().getByRole('rowheader', { name: 'Grand total' }) }).getByRole('cell').last())
    .toHaveText(new RegExp(`^\\$?${total.toLocaleString('en-US')}$`), { timeout: 60_000 });
  return rows(t);
}

const activeFilters = (page: Page) => page.getByRole('region', { name: 'Active filters' });

test.describe('Studio Dashboards', { tag: ['@CWBA-982'] }, () => {
  test('a filter control narrows every widget bound to it, and Clear all puts them back', async ({ userPage: page, board }) => {
    await page.goto(view(board));
    const byChannel = table(page, 'Channel');
    const byTier = table(page, 'Loyalty Tier');
    const channels = await rows(byChannel);
    const all = channels.get('Grand total')!;
    const web = channels.get('Web')!;
    expect(sumOf(channels)).toBe(all);
    expect(web).toBeGreaterThan(0);
    expect((await rows(byTier)).get('Grand total')).toBe(all);

    await page.getByRole('button', { name: 'Web', exact: true }).click();
    await expect(activeFilters(page)).toContainText('Channel: Web');
    await expect(page).toHaveURL(/#f\.channel=/);
    const tiers = await rowsWithTotal(byTier, web);
    expect(Math.abs(sumOf(tiers) - web)).toBeLessThanOrEqual(tiers.size / 2); // rounding of the shown values
    expect([...(await rows(byChannel)).keys()]).toEqual(['Web', 'Grand total']);

    await activeFilters(page).getByRole('button', { name: 'Clear all' }).click();
    await expect(activeFilters(page)).toHaveCount(0);
    await rowsWithTotal(byTier, all);
  });

  test('a click on a row filters the dashboard, and Show details lists only the rows behind the clicked number', async ({ userPage: page, board }) => {
    await page.goto(view(board));
    const byChannel = table(page, 'Channel');
    const byTier = table(page, 'Loyalty Tier');
    const web = (await rows(byChannel)).get('Web')!;
    await rows(byTier);

    await byChannel.getByRole('rowheader', { name: 'Web', exact: true }).click();
    await expect(activeFilters(page).getByRole('button', { name: 'Channel: Web · from By channel' })).toBeVisible();
    const tiers = await rowsWithTotal(byTier, web);
    const tier = [...tiers.keys()][0]!;

    await byTier.getByRole('row').filter({ has: page.getByRole('rowheader', { name: tier, exact: true }) }).getByRole('cell').last().click();
    const details = page.getByRole('dialog', { name: 'Details' });
    await expect(details.getByRole('table')).toBeVisible({ timeout: 60_000 });
    await expect(details).toContainText(`Net Sales · ${tier}`);
    const headers = (await details.getByRole('columnheader').allTextContents()).map((h) => h.trim());
    const channelAt = headers.indexOf('Channel');
    const tierAt = headers.indexOf('Loyalty Tier');
    expect(channelAt).toBeGreaterThanOrEqual(0);
    expect(tierAt).toBeGreaterThanOrEqual(0);
    const sample = await details.getByRole('rowgroup').nth(1).getByRole('row').evaluateAll((trs, [c, t]) =>
      trs.slice(0, 100).map((tr) => [tr.children[c as number]?.textContent?.trim(), tr.children[t as number]?.textContent?.trim()]), [channelAt, tierAt]);
    expect(sample.length).toBeGreaterThan(0);
    for (const [channel, rowTier] of sample) {
      expect(channel).toBe('Web');
      expect(rowTier).toBe(tier);
    }
    await details.getByRole('button', { name: 'Close details' }).click();
  });

  test('a dashboard built in the browser (table from data, filter for a level) is saved, and its filter works when opened again', async ({ userPage: page, admin }) => {
    test.setTimeout(150_000);
    const path = `/home/${ACCOUNTS.analyst.user}/e2e-d982-built.xboard`;
    await admin.server.deleteFile(path);
    try {
      await page.goto(NEW);
      await expect(page.getByText('An empty dashboard')).toBeVisible({ timeout: 60_000 });

      await page.getByRole('button', { name: 'Add widget' }).click();
      await page.getByRole('menuitem', { name: 'Chart or table from data…' }).click();
      const pick = page.getByRole('dialog', { name: 'Chart or table from data' });
      await pick.getByRole('textbox', { name: 'Search data' }).fill('Retail');
      await pick.getByRole('listbox', { name: 'Data you can open' }).getByRole('group', { name: 'Retail', exact: true }).getByRole('option', { name: /^Sales · Retail/ }).click();
      await pick.getByRole('button', { name: 'Add', exact: true }).click();

      const chart = page.getByRole('dialog', { name: 'New chart' });
      const settings = chart.getByRole('complementary', { name: 'Chart settings' });
      // start from Net Sales alone, then Channel on the rows
      await expect(settings.getByRole('button', { name: 'Remove Net Sales' })).toBeVisible({ timeout: 30_000 });
      for (const remove of await settings.getByRole('button', { name: /^Remove (?!Net Sales$)/ }).all()) await remove.click();
      await expect(settings.getByRole('button', { name: /^Remove / })).toHaveCount(1);
      const fields = chart.getByRole('complementary', { name: 'Fields' });
      // the Channel group's button, then its Channel level (named with its member count once that is known)
      const channel = fields.getByRole('button', { name: /^Channel( \d+)?$/ });
      await expect(channel).toHaveCount(2);
      await channel.last().dblclick();
      await expect(settings.getByRole('button', { name: 'Remove Channel' })).toBeVisible();
      await chart.getByRole('region', { name: 'Preview' }).getByRole('tab', { name: 'Table' }).click();
      // the preview re-runs its query after each change: wait for the Channel rows before reading it
      const previewTable = table(chart.getByRole('region', { name: 'Preview' }), 'Channel');
      for (const member of ['Store', 'Web']) await expect(previewTable.getByRole('rowheader', { name: member, exact: true })).toBeVisible({ timeout: 60_000 });
      await expect.poll(async () => { const p = await rows(previewTable); return p.size === 3 && Math.abs(sumOf(p) - (p.get('Grand total') ?? -9)) <= 1; }, { timeout: 30_000 }).toBe(true);
      await chart.getByRole('textbox', { name: 'Title' }).fill('E2E built by channel');
      await chart.getByRole('button', { name: 'Add', exact: true }).click();
      await expect(chart).toHaveCount(0);

      await page.getByRole('button', { name: 'Add widget' }).click();
      await page.getByRole('menuitem', { name: 'Filter for a level or column of this data…' }).click();
      const filter = page.getByRole('dialog', { name: 'Add a filter for…' });
      await filter.getByRole('button', { name: 'Loyalty Tier › Loyalty Tier' }).click();
      await expect(filter.getByRole('checkbox', { name: 'E2E built by channel' })).toBeChecked();
      await filter.getByRole('button', { name: 'Add filter' }).click();

      await page.getByRole('button', { name: 'Save as…' }).click();
      const save = page.getByRole('dialog', { name: 'Save dashboard as' });
      await save.getByRole('textbox', { name: 'File name' }).fill('e2e-d982-built');
      await save.getByRole('button', { name: 'Save', exact: true }).click();
      await expect(page).toHaveURL(/e2e-d982-built\.xboard\/xboard\.edit/);

      const saved = JSON.parse(await (await admin.request.get(`/pentaho/api/repo/files/${pathId(path)}/download?withManifest=false`)).text()) as {
        widgets: { type: string; title: string; query?: { spec?: { cube?: string } }; bindings?: unknown[] }[]; parameters: { name: string }[];
      };
      const built = saved.widgets.find((w) => w.title === 'E2E built by channel');
      expect(built?.query?.spec?.cube).toBe('Sales');
      expect(built?.bindings?.length).toBe(1);
      expect(saved.parameters.length).toBe(1);

      // opened again in view mode: the filter narrows the table to one tier
      await page.goto(view(path));
      const t = table(page, 'Channel');
      const all = (await rows(t)).get('Grand total')!;
      await page.getByRole('button', { name: 'All', exact: true }).click();
      await page.getByRole('menuitem', { name: 'Gold', exact: true }).click();
      await expect(activeFilters(page)).toContainText('Loyalty Tier: Gold');
      // the table runs again with the filter: its total drops below the unfiltered one
      await expect.poll(async () => (await rows(t)).get('Grand total') ?? Infinity, { timeout: 60_000 }).toBeLessThan(all);
      const gold = await rows(t);
      expect(gold.get('Grand total')!).toBeLessThan(all);
      expect(Math.abs(sumOf(gold) - gold.get('Grand total')!)).toBeLessThanOrEqual(1);
    } finally {
      await admin.server.deleteFile(path);
    }
  });

  test('a link to a filtered view opens with the same filters for another user', async ({ adminPage, userPage: page, sharedBoard }) => {
    await adminPage.goto(view(sharedBoard));
    await rows(table(adminPage, 'Channel'));
    await adminPage.getByRole('button', { name: 'Store', exact: true }).click();
    await expect(activeFilters(adminPage)).toContainText('Channel: Store');
    const link = adminPage.url();
    expect(link).toContain('#f.channel=');

    await page.goto(link);
    await expect(activeFilters(page)).toContainText('Channel: Store');
    expect([...(await rows(table(page, 'Channel'))).keys()]).toEqual(['Store', 'Grand total']);
  });

  test('a page on this server shows a dashboard with the filters it sets, and hears when the viewer changes them', async ({ userPage: page, userApi, board }) => {
    const html = `${HOME}/e2e-embed.html`;
    await put(userApi, html, `<!doctype html><html><head><meta charset="utf-8"><title>E2E embed</title>
<script src="/pentaho/content/studio-dashboards/resources/web/sdk/studio-dashboard.js"></script></head>
<body><p id="log">waiting</p>
<studio-dashboard id="d" server="/pentaho" path="${board}" parameters='{"channel":["[Channel].[Web]"]}'></studio-dashboard>
<script>
const d = document.getElementById('d'), log = document.getElementById('log');
d.addEventListener('ready', (e) => { log.textContent = 'ready ' + JSON.stringify(e.detail.parameters); });
d.addEventListener('parameterschange', (e) => { log.textContent = 'changed ' + JSON.stringify(e.detail.parameters); });
</script></body></html>`);
    await page.goto(`/pentaho/api/repos/${pathId(html)}/content`);
    const frame = page.frameLocator('studio-dashboard iframe');
    await expect(frame.getByRole('region', { name: 'Active filters' })).toContainText('Channel: Web');
    expect([...(await rows(table(frame.locator('body'), 'Channel'))).keys()]).toEqual(['Web', 'Grand total']);
    // events need this server's own origin in embed-host-origins (harness/server.sh sets it)
    await expect(page.locator('#log')).toContainText('ready', { timeout: 30_000 });
    await expect(page.locator('#log')).toContainText('[Channel].[Web]');
    await frame.getByRole('button', { name: 'Store', exact: true }).click();
    await expect(page.locator('#log')).toContainText('changed');
    await expect(page.locator('#log')).toContainText('[Channel].[Store]');
  });
});

/** An OpenAI-compatible chat endpoint that answers every question in the dashboard assistant's structured form. */
function startMockProvider(): Promise<{ server: HttpServer; calls: string[] }> {
  const calls: string[] = [];
  const server = createServer((req, res) => {
    let body = '';
    req.on('data', (c) => (body += c));
    req.on('end', () => {
      calls.push(body);
      const content = JSON.stringify({ action: 'answer', queries: [], text: MOCK_ANSWER, figures: [], problem: null });
      res.writeHead(200, { 'Content-Type': 'application/json' });
      res.end(JSON.stringify({ id: `e2e-${calls.length}`, object: 'chat.completion', model: 'e2e-mock',
        choices: [{ index: 0, message: { role: 'assistant', content }, finish_reason: 'stop' }], usage: { prompt_tokens: 10, completion_tokens: 10 } }));
    });
  });
  return new Promise((resolve) => server.listen(MOCK_PORT, '127.0.0.1', () => resolve({ server, calls })));
}

test.describe('Studio Dashboards assistant (mock provider)', { tag: ['@CWBA-982'] }, () => {
  test('Ask this dashboard answers from the configured provider, with the viewer\'s filters in the question it sends', async ({ adminPage: page, admin, sharedBoard }) => {
    test.setTimeout(120_000);
    const providers = '/pentaho/plugin/data-access/api/v2/settings/ai-providers';
    const settings = '/pentaho/plugin/studio-dashboards/api/assistant/settings';
    const status = '/pentaho/plugin/studio-dashboards/api/assistant/status';
    const before = (await (await admin.request.get(providers, { headers: { Accept: 'application/json' } })).json()) as { provider?: string };
    test.skip(!!before.provider, 'An AI provider is already set on this server: the test leaves real settings alone');
    const was = (await (await admin.request.get(status)).json()) as { on?: boolean; askSendsData?: boolean };

    const mock = await startMockProvider();
    try {
      await admin.write('put', providers, { data: { provider: 'openai-compatible', model: 'e2e-mock', endpoint: `http://127.0.0.1:${MOCK_PORT}/v1`, apiKey: randomBytes(12).toString('hex') } });
      await admin.write('put', settings, { data: { enabled: true, askSendsData: true } });
      // each plugin reads the shared provider again after a few seconds
      await expect.poll(async () => ((await (await admin.request.get(status)).json()) as { ask?: boolean }).ask, { timeout: 30_000 }).toBe(true);

      await page.goto(view(sharedBoard, '#f.channel=[Channel].[Web]'));
      await expect(activeFilters(page)).toContainText('Channel: Web');
      await page.getByRole('button', { name: 'Ask this dashboard' }).click();
      const panel = page.getByRole('dialog', { name: 'Ask this dashboard' });
      await panel.getByRole('textbox', { name: 'Your question' }).fill('Which loyalty tier sells the most?');
      await panel.getByRole('textbox', { name: 'Your question' }).press('Enter');
      await expect(panel.getByText(MOCK_ANSWER)).toBeVisible({ timeout: 60_000 });
      expect(mock.calls.length).toBeGreaterThanOrEqual(1);
      const sent = mock.calls.join('\n');
      expect(sent).toContain('Which loyalty tier sells the most?');
      expect(sent).toMatch(/Filters the viewer has set[^\n]*Web/);
    } finally {
      await admin.write('put', settings, { data: { enabled: !!was.on, askSendsData: !!was.askSendsData } });
      await admin.write('put', providers, { data: { provider: '' } });
      await new Promise((resolve) => mock.server.close(resolve));
    }
  });
});
