/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { pathId } from './support';
import { BILLING, billing, contrast, evidence, expect, OPTIONS, requirePlugin, saveJson, test, viewDashboard } from './studio-support';

/*
 * Studio Dashboards on the SaaS sample, as the administrator: Show details under every filter, a widget too large for
 * the server, the restore notice for load-time queries, importing a Dashboard Designer file from Files, and the accent
 * colour in the dark theme.
 */

const NEW = '/pentaho/api/repos/studio-dashboards/dashboards.new?type=dashboard';
const editDashboard = (path: string) => `/pentaho/api/repos/${pathId(path)}/xboard.edit`;

// Show details and the widgets' queries come from Studio Analysis
test.beforeEach(async ({ page }) => {
  await requirePlugin(page, 'studio-dashboards');
  await requirePlugin(page, 'analytics-studio');
});

const page1 = (items: { i: string; x: number; y: number; w: number; h: number }[]) => [{ id: 'pg1', title: 'Page 1', layouts: { lg: items } }];
const dashboard = (title: string, rest: Record<string, unknown>) => ({ version: 2, kind: 'dashboard', title, theme: 'light', rowHeight: 40, parameters: [], widgets: [], pages: page1([]), ...rest });

test('Show details of a dashboard number lists the rows behind it under every filter', { tag: ['@DSH-01', '@CWBA-420'] }, async ({ page, folder }) => {
  test.setTimeout(180_000);
  // two countries chosen on the dashboard; on the widget a year, an excluded status and a Top 2
  const spec = billing('Invoices by payment method', [BILLING.payment], {
    filters: [
      { id: 'fy', kind: 'members', mode: 'include', ...BILLING.year, members: [{ u: '[Date].[2023]', c: '2023' }] },
      { id: 'fs', kind: 'members', mode: 'exclude', ...BILLING.status, members: [{ u: '[Invoice Status].[Failed]', c: 'Failed' }] },
      { id: 'ft', kind: 'topN', mode: 'top', count: 2, measure: '[Measures].[Invoices]', ...BILLING.payment },
    ],
  });
  const path = `${folder}/details.xboard`;
  await saveJson(page.request, path, dashboard('Details', {
    parameters: [{ name: 'country', label: 'Country', type: 'members', defaults: [{ u: '[Geography].[EMEA].[Italy]', c: 'Italy' }, { u: '[Geography].[EMEA].[Ireland]', c: 'Ireland' }] }],
    widgets: [
      { id: 'p1', type: 'prompt', title: 'Country', showTitle: true, prompt: { parameter: 'country', control: 'list', multi: true, source: { type: 'olap', catalog: 'SaaS', cube: 'Billing', ...BILLING.country } } },
      { id: 'w1', type: 'analysis', title: 'Invoices by payment method', showTitle: true, query: { kind: 'analysis', spec }, bindings: [{ parameter: 'country', target: { kind: 'olapLevel', ...BILLING.country } }] },
    ],
    pages: page1([{ i: 'p1', x: 0, y: 0, w: 3, h: 8 }, { i: 'w1', x: 3, y: 0, w: 6, h: 8 }]),
  }));
  await page.goto(viewDashboard(path));
  await expect(page.getByRole('region', { name: 'Active filters' })).toContainText('Country: Italy, Ireland');
  const rows = page.locator('table tbody tr').filter({ has: page.getByRole('rowheader') });
  await expect(rows.first()).toBeVisible({ timeout: 60_000 });
  const tiles = await rows.evaluateAll((trs) => trs.map((tr) => [tr.querySelector('th')?.textContent?.trim() ?? '', tr.querySelector('td')?.textContent?.trim() ?? ''] as [string, string]));
  for (const [member, text] of tiles.filter(([m]) => m !== 'Grand total')) {
    const clicked = Number(text.replace(/[^0-9.-]/g, ''));
    // a click on the number opens its details (or a menu with Show details, when there is more to offer), once the
    // widget knows its cube
    const showDetails = page.getByRole('menuitem', { name: /^Show details/ });
    const details = page.getByRole('dialog', { name: 'Details' });
    await expect(async () => {
      if (!(await showDetails.isVisible()) && !(await details.isVisible())) await page.getByRole('row', { name: `${member} ${text}`, exact: true }).getByRole('cell').first().click();
      await expect(showDetails.or(details)).toBeVisible({ timeout: 2_000 });
    }).toPass({ timeout: 60_000 });
    if (await showDetails.isVisible()) await showDetails.click();
    await expect(details).toContainText(`Invoices · ${member}`);
    const table = details.getByRole('table');
    await expect(table.locator('tbody tr').first()).toBeVisible({ timeout: 60_000 });
    const headers = (await table.locator('thead th').allTextContents()).map((h) => h.trim());
    const col = (name: string) => headers.indexOf(name);
    const read = await table.locator('tbody tr').evaluateAll((trs) => trs.map((tr) => [...tr.querySelectorAll('td,th')].map((c) => c.textContent?.trim() ?? '')));
    // every row is one of the chosen countries, in 2023, not Failed, of the clicked payment method
    for (const r of read) {
      expect(['Italy', 'Ireland']).toContain(r[col('Country')]);
      expect(r[col('Year')]).toBe('2023');
      expect(r[col('Invoice Status')]).not.toBe('Failed');
      expect(r[col('Payment Method')]).toBe(member);
    }
    // and they add up to the number that was clicked
    expect(read.reduce((s, r) => s + Number(r[col('Invoices')]), 0), `details of ${member}`).toBe(clicked);
    await evidence(page, 'CWBA-420', `details-${member}`);
    await page.keyboard.press('Escape');
    await expect(details).toBeHidden();
  }
});

test('a dashboard widget too large for the server says so and names its fields', { tag: ['@DSH-02', '@CWBA-1227'] }, async ({ page, folder }) => {
  test.setTimeout(240_000);
  test.info().annotations.push({ type: 'bug', description: 'CWBA-1403' });
  test.fail(true, 'CWBA-1403: the widget shows "Something went wrong" with Mondrian’s CrossJoin text');
  const big = billing('Too many values', [BILLING.account, BILLING.day, BILLING.payment, BILLING.status], { options: { ...OPTIONS, showEmpty: true } });
  const xview = `${folder}/too many.xview`;
  await saveJson(page.request, xview, big);
  const path = `${folder}/limit.xboard`;
  await saveJson(page.request, path, dashboard('Limit', {
    widgets: [
      { id: 'w1', type: 'analysis', title: 'From a file', showTitle: true, path: xview },
      { id: 'w2', type: 'analysis', title: 'Kept in the dashboard', showTitle: true, query: { kind: 'analysis', spec: big } },
    ],
    pages: page1([{ i: 'w1', x: 0, y: 0, w: 6, h: 8 }, { i: 'w2', x: 6, y: 0, w: 6, h: 8 }]),
  }));
  await page.goto(viewDashboard(path));
  for (const title of ['From a file', 'Kept in the dashboard']) {
    const widget = page.locator('[data-widget-id], section, article').filter({ hasText: title }).last();
    await expect(page.getByText(/too many values|Something went wrong/).first()).toBeVisible({ timeout: 180_000 });
    await evidence(page, 'CWBA-1227', 'dashboard-widget-limit');
    await expect(widget).not.toContainText(/Mondrian|CrossJoin|Something went wrong/);
    await expect(widget).toContainText(/This view combines too many values/);
    await expect(widget).toContainText('Account, Day, Payment Method, and Invoice Status');
  }
});

test('the load-time queries notice shows only on a dashboard that reads its load time from one', { tag: ['@DSH-03', '@CWBA-1025'] }, async ({ page, folder }) => {
  const pending = ((await (await page.request.get('/pentaho/plugin/studio-dashboards/api/system/settings-restore')).json()) as { pending: { name: string }[] }).pending;
  const waiting = pending.some((p) => p.name === 'load-time-queries.json');

  // a new dashboard says nothing about load-time queries
  await page.goto(NEW);
  await expect(page.getByRole('button', { name: 'Add widget' })).toBeVisible({ timeout: 30_000 });
  await expect(page.getByRole('region', { name: 'Settings to restore' }).filter({ hasText: /load-time quer/i })).toHaveCount(0);
  await evidence(page, 'CWBA-1025', 'new-dashboard-no-notice');

  // one that reads its source's load time from a load-time query does, while saved queries wait to be restored
  test.skip(!waiting, 'no load-time queries wait to be restored on this server');
  const path = `${folder}/load time.xboard`;
  await saveJson(page.request, path, dashboard('Load time', { freshness: { sourceLoad: { kind: 'sql', query: 'orders-load', caption: 'Orders load' } } }));
  await page.goto(editDashboard(path));
  await expect(page.getByRole('region', { name: 'Settings to restore' })).toContainText(/load-time quer/i, { timeout: 30_000 });
  await evidence(page, 'CWBA-1025', 'sql-load-time-notice');
});

test('a Dashboard Designer file opened from Files is imported as a Helix dashboard next to it', { tag: ['@DSH-04', '@CWBA-1018'] }, async ({ page, server, folder }) => {
  test.setTimeout(120_000);
  // a Dashboard Designer file of the server's samples, copied into the test's folder
  const tree = await page.request.get(`/pentaho/api/repo/files/${pathId('/public')}/tree?depth=-1&filter=*.xdash`, { headers: { Accept: 'application/json' } });
  const xdash = (await tree.text()).match(/"path":"([^"]+\.xdash)"/)?.[1];
  test.skip(!xdash, 'no Dashboard Designer file on this server');
  await server.copyInto(folder, xdash!);
  const name = xdash!.slice(xdash!.lastIndexOf('/') + 1, -'.xdash'.length);

  await page.goto(`/pentaho/console/files?path=${encodeURIComponent(folder)}`);
  await page.getByRole('grid', { name: /^Files in / }).getByRole('row').filter({ hasText: name }).dblclick();
  await expect(page.getByRole('main')).toContainText('No viewer for .xdash files');
  await evidence(page, 'CWBA-1018', 'no-viewer-import-button');
  await page.getByRole('button', { name: 'Import as Helix dashboard' }).click();

  // Studio Dashboards asks first, and names where the copy goes
  const frame = page.frameLocator('iframe').first();
  const ask = frame.getByRole('dialog', { name: 'Import as a Helix dashboard' });
  await expect(ask).toContainText(`A copy goes in ${folder}/${name} (imported). The original is unchanged.`, { timeout: 60_000 });
  await evidence(page, 'CWBA-1018', 'confirm');
  await ask.getByRole('button', { name: 'Import', exact: true }).click();
  await expect(ask).toBeHidden({ timeout: 60_000 });
  await expect(frame.getByRole('button', { name: 'Add widget' })).toBeVisible({ timeout: 60_000 });
  await evidence(page, 'CWBA-1018', 'imported-opened');
  expect(await server.list(folder)).toEqual([`${name} (imported)`, `${name}.xdash`].sort());
  expect((await server.list(`${folder}/${name} (imported)`)).some((f) => f.endsWith('.xboard'))).toBe(true);
});

test('dark theme: dark text on the accent colour, in the console’s dark mode and in a dashboard’s Dark theme', { tag: ['@DSH-05', '@CWBA-1092'] }, async ({ page, folder }) => {
  await page.emulateMedia({ colorScheme: 'dark' });
  await page.goto(NEW);
  for (const name of ['Add widget', 'Start from a cube or model']) expect(await contrast(page.getByRole('button', { name })), name).toBeGreaterThanOrEqual(4.5);
  await evidence(page, 'CWBA-1092', 'dashboards-dark-mode');

  // light mode: white text stays
  await page.emulateMedia({ colorScheme: 'light' });
  await page.goto(NEW);
  const add = page.getByRole('button', { name: 'Add widget' });
  expect(await contrast(add)).toBeGreaterThanOrEqual(4.5);
  expect(await add.evaluate((e) => getComputedStyle(e).color)).toBe('rgb(255, 255, 255)');

  // a dashboard with the Dark theme, in light mode
  const path = `${folder}/dark.xboard`;
  await saveJson(page.request, path, dashboard('Dark', { theme: 'dark' }));
  await page.goto(editDashboard(path));
  expect(await contrast(page.getByRole('button', { name: 'Start from a cube or model' }))).toBeGreaterThanOrEqual(4.5);
  await evidence(page, 'CWBA-1092', 'dashboard-dark-theme');
});

test('the widget assistant uses the shared AI provider: its settings only show it, and a built widget opens with its settings', { tag: ['@DSH-06', '@CWBA-967'] }, async ({ page }) => {
  test.setTimeout(120_000);
  // never calls the AI provider: the build answer is mocked, and the settings are only read
  const status = await page.request.get('/pentaho/plugin/studio-dashboards/api/assistant/status');
  const ai = status.ok() ? ((await status.json()) as { on?: boolean; ai?: { label?: string; model?: string; ready?: boolean } }) : {};
  test.skip(!ai.on || !ai.ai?.ready, 'no AI provider is set up for the widget assistant on this server');
  const writes: string[] = [];
  page.on('request', (r) => { if (r.method() !== 'GET' && r.url().includes('/assistant/settings')) writes.push(r.url()); });
  await page.route('**/plugin/studio-dashboards/api/assistant/widget', (route) => route.fulfill({ json: { answer: {
    title: 'Invoices by payment method', problem: null, chart: 'bar', rows: [BILLING.payment.level], columns: [], measures: ['[Measures].[Invoices]'], filters: [], latest: null, top: null } } }));
  const askForWidget = async () => {
    await page.goto('/pentaho/api/repos/studio-dashboards/dashboards.new?type=dashboard');
    await page.getByRole('button', { name: 'Add widget' }).click();
    await page.getByRole('menuitem', { name: /Ask for a widget/ }).click();
    return page.getByRole('dialog', { name: 'Ask for a widget' });
  };
  // a request turned into a widget that opens with its settings to check
  let dialog = await askForWidget();
  const from = dialog.getByLabel('From');
  await expect(from.locator('option', { hasText: 'SaaS · Billing' })).toHaveCount(1, { timeout: 60_000 });
  await from.selectOption({ label: 'SaaS · Billing' });
  await dialog.getByLabel('Describe the widget').fill('Invoices by payment method as a bar chart');
  await dialog.getByRole('button', { name: 'Build widget' }).click();
  const widget = page.getByRole('dialog', { name: 'Widget settings' });
  await expect(widget.getByRole('textbox', { name: 'Title', exact: true })).toHaveValue('Invoices by payment method', { timeout: 60_000 });
  await evidence(page, 'CWBA-967', 'built-widget-mocked');
  // the settings show the Console's provider and only the switches; Save is never pressed here
  page.once('dialog', (d) => void d.accept());
  dialog = await askForWidget();
  await dialog.getByRole('button', { name: 'Assistant settings' }).click();
  await expect(dialog).toContainText('Widget assistant settings');
  await expect(dialog).toContainText(`${ai.ai?.label} · ${ai.ai?.model}`);
  await expect(dialog.getByRole('link', { name: 'Open AI providers in the Console' })).toHaveAttribute('href', /tab=ai-providers/);
  await expect(dialog.getByRole('textbox')).toHaveCount(0);
  await expect(dialog.getByRole('combobox')).toHaveCount(0);
  await expect(dialog.getByRole('checkbox')).toHaveCount(3);
  await evidence(page, 'CWBA-967', 'settings-shared-provider');
  expect(writes).toEqual([]);
});
