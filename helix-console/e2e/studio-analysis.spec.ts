/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { BILLING, billing, CATALOGS, editAnalysis, evidence, expect, listedCatalogs, OLAP, PREFIX, pivot, requirePlugin, roleUser, saveJson, test, write } from './studio-support';

/*
 * Studio Analysis on the SaaS sample, as the administrator: the New analysis list, models imported through Data Sources,
 * views too large for the server, and the grand total while a change loads.
 */

const NEW = '/pentaho/api/repos/analytics-studio/studio.new?type=analysis';

test.beforeEach(async ({ page }) => requirePlugin(page, 'analytics-studio'));

test('New analysis lists models and datasets in one list, and says why a dataset can’t be used', { tag: ['@ANA-01', '@CWBA-1271', '@CWBA-1039'] }, async ({ page }) => {
  await page.goto(NEW);
  const picker = page.getByRole('region', { name: 'New analysis' });
  const list = picker.getByRole('listbox', { name: 'Data you can open' });
  await expect(list.getByRole('group', { name: 'SaaS' }).getByRole('option', { name: 'Billing Data' })).toBeVisible({ timeout: 60_000 });
  // one list: no Datasets / All data switch (CWBA-1271)
  await expect(picker.getByRole('tab')).toHaveCount(0);

  // datasets that can't be analysed are listed with a reason (CWBA-1039), never dropped without a word
  const cant = picker.getByRole('region', { name: 'Can’t be used here' });
  if (await cant.isVisible()) {
    const items = cant.getByRole('listitem');
    for (const text of await items.allTextContents()) {
      expect(text, 'each dataset says why').toMatch(/Not offered for analysis|Nothing to analyse|Row security/);
    }
    // a dataset with row security says to use it in a report, with no link to change it (CWBA-1271)
    const rowSecurity = items.filter({ hasText: 'Row security' });
    for (const item of await rowSecurity.all()) {
      await expect(item).toContainText('Row security: an analysis would show every row. Use it in a report.');
      await expect(item.getByRole('link')).toHaveCount(0);
    }
    // the administrator may change the others: they link to Datasets
    for (const item of await items.filter({ hasNotText: 'Row security' }).all()) {
      await expect(item.getByRole('link', { name: 'Open in Datasets' })).toHaveAttribute('href', /\/pentaho\/console\/datasets\//);
    }
  }

  await evidence(page, 'CWBA-1271', 'one-list');
  await cant.scrollIntoViewIfNeeded().catch(() => undefined);
  await evidence(page, 'CWBA-1039', 'cant-be-used-here');
  // search narrows the one list, and Start opens the analysis
  await picker.getByLabel('Search data').fill('Billing');
  await list.getByRole('option', { name: 'Billing Data' }).click();
  await picker.getByRole('button', { name: 'Start analysis' }).click();
  await expect(page.getByRole('complementary').filter({ hasText: 'Fields' }).first()).toContainText('Billing', { timeout: 60_000 });
});

test('a user who may not change a dataset is told to ask its owner, with no link to change it', { tag: ['@ANA-01', '@CWBA-1039'] }, async ({ browser, newUser }) => {
  const page = await roleUser(browser, newUser, 'Report Author');
  try {
    await page.goto(NEW);
    const picker = page.getByRole('region', { name: 'New analysis' });
    await expect(picker.getByRole('listbox', { name: 'Data you can open' })).toBeVisible({ timeout: 60_000 });
    const cant = picker.getByRole('region', { name: 'Can’t be used here' });
    test.skip(!(await cant.isVisible()), 'no dataset that can’t be analysed on this server');
    await expect(cant.getByRole('link')).toHaveCount(0);
    for (const text of await cant.getByRole('listitem').allTextContents()) expect(text).toMatch(/Ask the dataset’s owner|Use it in a report/);
    await cant.scrollIntoViewIfNeeded();
    await evidence(page, 'CWBA-1039', 'report-author-ask-owner');
  } finally {
    await page.context().close();
  }
});

test('a model imported through Data Sources is listed at once, and leaves the list when it is removed', { tag: ['@ANA-02', '@CWBA-1076', '@CWBA-1072'] }, async ({ page }) => {
  test.setTimeout(180_000);
  const request = page.request;
  const name = `${PREFIX}-cwba1076 ${Date.now().toString(36)}`;
  const download = await request.get(`${CATALOGS}/SaaS`);
  expect(download.ok(), `download the SaaS model: ${download.status()}`).toBe(true);
  const schema = (await download.text()).replace('<Schema name="SaaS">', `<Schema name="${name}">`);
  expect(schema).toContain(`<Schema name="${name}">`);
  try {
    // let Studio Analysis read its list once, so that it is the import that has to change it
    await listedCatalogs(request);
    const imported = await write(request, 'put', `${CATALOGS}/${encodeURIComponent(name)}`, {
      multipart: {
        uploadInput: { name: `${name}.mondrian.xml`, mimeType: 'text/xml', buffer: Buffer.from(schema) },
        overwrite: 'true', xmlaEnabledFlag: 'false', parameters: 'DataSource=SaaS;EnableXmla=false',
      },
    });
    expect(imported.ok(), `import ${name}: ${imported.status()}`).toBe(true);

    // CWBA-1072: right after an import the list is empty and two requests fill it at once (as New analysis does);
    // both must answer, and both list the new model (CWBA-1076)
    const [a, b] = await Promise.all([listedCatalogs(request), listedCatalogs(request)]);
    expect(a).toContain(name);
    expect(b).toContain(name);

    await page.goto(NEW);
    const picker = page.getByRole('region', { name: 'New analysis' });
    await picker.getByLabel('Search data').fill(name);
    await expect(picker.getByRole('group', { name }).getByRole('option', { name: /^Billing\b/ })).toBeVisible({ timeout: 60_000 });
    await evidence(page, 'CWBA-1076', 'imported-model-listed');
  } finally {
    const ids = await request.get('/pentaho/plugin/data-access/api/datasource/analysis/ids', { headers: { Accept: 'application/json' } });
    if ((await ids.text()).includes(name)) {
      const removed = await write(request, 'delete', `${CATALOGS}/${encodeURIComponent(name)}`);
      expect(removed.ok(), `remove ${name}: ${removed.status()}`).toBe(true);
    }
  }
  expect(await listedCatalogs(request)).not.toContain(name);
});

const FOUR = [BILLING.account, BILLING.day, BILLING.payment, BILLING.status];

test('four row fields of 97 million combinations show their rows: plain, sorted by name, and filtered', { tag: ['@ANA-03', '@CWBA-1226', '@CWBA-1227'] }, async ({ page, folder }) => {
  test.setTimeout(300_000);
  const cases = {
    plain: billing('plain', FOUR),
    // CWBA-1227: a field sorted by name
    sorted: billing('sorted', [{ ...BILLING.account, sort: 'ASC' }, BILLING.day, BILLING.payment, BILLING.status]),
    // CWBA-1226 follow-up: a member-list filter on a field that is on rows, and one member of a level above another
    filtered: billing('filtered', FOUR, {
      filters: [
        { id: 'fp', kind: 'members', mode: 'include', ...BILLING.payment, members: [{ u: '[Payment Method].[Card]', c: 'Card' }, { u: '[Payment Method].[ACH]', c: 'ACH' }] },
        { id: 'fy', kind: 'members', mode: 'include', ...BILLING.year, members: [{ u: '[Date].[2023]', c: '2023' }] },
      ],
    }),
  };
  for (const [name, spec] of Object.entries(cases)) {
    const path = `${folder}/${name}.xview`;
    await saveJson(page.request, path, spec);
    await page.goto(editAnalysis(path));
    await expect(pivot(page).getByRole('rowheader').first(), `${name}: rows`).toBeVisible({ timeout: 120_000 });
    await expect(page.getByRole('main').getByRole('alert'), `${name}: no limit`).toHaveCount(0);
    await evidence(page, name === 'sorted' ? 'CWBA-1227' : 'CWBA-1226', `four-fields-${name}`);
  }
});

test('a view too large for the server says so in the browser’s language, names its fields and keeps the layout', { tag: ['@ANA-04', '@CWBA-1226'] }, async ({ page, browser, folder }) => {
  test.setTimeout(300_000);
  const path = `${folder}/show empty.xview`;
  await saveJson(page.request, path, billing('show empty', FOUR, { options: { ...billing('', []).options, showEmpty: true } }));

  await page.goto(editAnalysis(path));
  const box = page.getByRole('main').getByRole('alert');
  await expect(box).toContainText(/This view combines too many values \(about [\d,]+\)\. Add a filter or move a field to Filters\./, { timeout: 180_000 });
  await expect(box).toContainText('On rows: Account, Day, Payment Method, and Invoice Status');
  await expect(box).not.toContainText(/Mondrian|CrossJoin|Something went wrong/);
  await evidence(page, 'CWBA-1226', 'too-many-values-en');
  // the layout stays, so the view can be fixed
  const rowsZone = page.getByRole('complementary').filter({ hasText: 'Rows' }).last();
  for (const f of ['Account', 'Day', 'Payment Method', 'Invoice Status']) await expect(rowsZone.getByRole('button', { name: f, exact: true })).toBeVisible();

  // German
  const de = await browser.newContext({ storageState: 'e2e/.auth/session.json', locale: 'de-DE' });
  try {
    const page2 = await de.newPage();
    await page2.goto(editAnalysis(path));
    const box2 = page2.getByRole('main').getByRole('alert');
    await expect(box2).toBeVisible({ timeout: 180_000 });
    await expect(box2).not.toContainText(/too many values|Mondrian/);
    await evidence(page2, 'CWBA-1226', 'too-many-values-de');
  } finally {
    await de.close();
  }
});

test('the grand total never shows 0 while a filter change is still loading', { tag: ['@ANA-05', '@CWBA-1247'] }, async ({ page, folder }) => {
  test.setTimeout(180_000);
  const path = `${folder}/totals.xview`;
  await saveJson(page.request, path, { ...billing('totals', [BILLING.payment]), columns: [BILLING.status], options: { ...billing('', []).options, grandTotalCols: true } });
  // each answer comes late, so that the table would be drawn from part of them if it could
  await page.route(`**${OLAP}/query`, async (route) => {
    await new Promise((r) => setTimeout(r, 1_500));
    await route.continue();
  });
  await page.goto(editAnalysis(path));
  const table = pivot(page);
  await expect(table.getByRole('rowheader', { name: 'Grand total' })).toBeVisible({ timeout: 60_000 });

  // record every grand total the page shows from now on
  await page.evaluate(() => {
    const seen: string[] = [];
    (window as unknown as { __totals: string[] }).__totals = seen;
    const read = () => {
      const row = [...document.querySelectorAll('main table tbody tr')].find((tr) => tr.querySelector('th')?.textContent?.trim() === 'Grand total');
      const last = row ? [...row.querySelectorAll('td')].pop()?.textContent?.trim() : undefined;
      if (last !== undefined && seen[seen.length - 1] !== last) seen.push(last);
    };
    new MutationObserver(read).observe(document.body, { subtree: true, childList: true, characterData: true });
    read();
  });
  await table.getByRole('rowheader', { name: 'Card', exact: true }).click({ button: 'right' });
  await page.getByRole('menuitem', { name: 'Keep only Card' }).click();
  await expect(page.getByRole('main').getByRole('button', { name: 'Payment Method is Card' })).toBeVisible();
  await expect.poll(async () => (await table.locator('tbody tr th').allTextContents()).map((t) => t.trim()), { timeout: 60_000 }).toEqual(['Card', 'Grand total']);
  await page.waitForTimeout(2_000);
  await evidence(page, 'CWBA-1247', 'keep-only-card');
  const totals = await page.evaluate(() => (window as unknown as { __totals: string[] }).__totals);
  expect(totals.length).toBeGreaterThan(1);
  expect(totals.filter((t) => /^[$0.,\s]*$/.test(t) && !/[1-9]/.test(t)), `grand totals seen: ${totals.join(' → ')}`).toEqual([]);
});
