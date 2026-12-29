/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import type { FrameLocator, Locator, Page } from '@playwright/test';
import { expect, test as base } from '../support/fixtures';
import { ACCOUNTS } from '../support/accounts';

/*
 * CWBA-980: Studio Reporting, the designer (Quick and Designer modes) and the report viewer, on the retail sample
 * data. Export formats are compared with goldens by report-goldens.yml (CWBA-51), and every download format of a
 * sample report by the console e2e (RPT-07); they are not repeated here.
 *
 * The figures are never typed into the test: each check compares the report with itself (the rows add up to the
 * total, a prompt's rows equal that value's row in the unfiltered report), so new sample data doesn't break it.
 */

const DESIGNER = '/pentaho/api/repos/studio-reporting/reporting.new?type=designer';
const HOME = `/home/${ACCOUNTS.analyst.user}`;

/** `report(name)`: the path of a report the test saves in the analyst's home, deleted after the test. */
const test = base.extend<{ report: (name: string) => Promise<string> }>({
  report: async ({ admin }, use) => {
    const made: string[] = [];
    await use(async (name) => {
      const path = `${HOME}/${name}.prpt`;
      await admin.server.deleteFile(path);
      made.push(path);
      return path;
    });
    for (const path of made) await admin.server.deleteFile(path);
  },
});

const money = (text: string) => Number(text.replace(/[^0-9.-]/g, ''));

/** The Quick table's rows as [first cell, last cell]. */
async function rows(table: Locator): Promise<[string, number][]> {
  const out: [string, number][] = [];
  for (const row of await table.getByRole('rowgroup').nth(1).getByRole('row').all()) {
    const cells = await row.getByRole('cell').allTextContents();
    if (cells.length >= 2 && cells.at(-1)!.trim()) out.push([cells[0]!.trim(), money(cells.at(-1)!)]);
  }
  return out;
}

const total = (r: [string, number][], label = 'Grand total') => r.find(([name]) => name === label)?.[1];

/** A new Quick report on retail Returns with Return Reason and Refunds. */
async function newReturnsReport(page: Page) {
  await page.goto(DESIGNER);
  await page.getByRole('button', { name: 'New report' }).first().click();
  const dialog = page.getByRole('dialog', { name: 'New report' });
  await dialog.getByRole('radio', { name: /^Quick report/ }).check();
  await dialog.getByRole('region', { name: 'Data' }).getByRole('group', { name: 'retail' }).getByRole('option', { name: /^Returns/ }).click();
  const fields = dialog.getByRole('group', { name: 'Fields' });
  await fields.getByLabel('Return Reason', { exact: true }).check();
  await fields.getByLabel('Refunds', { exact: true }).check();
  await dialog.getByRole('button', { name: 'Create report' }).click();
  await expect(page.getByRole('tab', { name: 'New report (not saved)' })).toBeVisible();
  await expect(page.getByRole('group', { name: 'Editing mode' }).getByRole('button', { name: 'Quick' })).toHaveAttribute('aria-pressed', 'true');
  const table = page.getByRole('main').getByRole('table');
  await expect(table.getByRole('cell', { name: 'Grand total' })).toBeVisible({ timeout: 30_000 });
  return table;
}

async function saveAs(page: Page, path: string) {
  await page.getByRole('button', { name: 'Save', exact: true }).click();
  const save = page.getByRole('dialog', { name: 'Save the new report' });
  await save.getByLabel('File name').fill(path.split('/').at(-1)!);
  await save.getByRole('button', { name: 'Save', exact: true }).click();
  await expect(page.getByRole('tab', { name: path.split('/').at(-1)!.replace(/\.prpt$/, ''), exact: true })).toBeVisible();
  await expect(page.getByRole('button', { name: 'Save', exact: true })).toBeDisabled();
}

const fieldMenu = async (page: Page, field: string, item: string) => {
  await page.getByRole('complementary').getByRole('button', { name: `${field} actions`, exact: true }).click();
  await page.getByRole('menuitem', { name: item }).click();
};

/** The report viewer's output (HTML in a frame) as rows of cell texts. */
async function viewerRows(output: FrameLocator): Promise<string[][]> {
  await expect(output.getByRole('cell', { name: 'Grand total' })).toBeVisible({ timeout: 60_000 });
  const out: string[][] = [];
  for (const row of await output.getByRole('row').all()) {
    const cells = (await row.getByRole('cell').allTextContents()).map((c) => c.trim()).filter(Boolean);
    if (cells.length) out.push(cells);
  }
  return out;
}

test.describe('Quick report', { tag: ['@CWBA-980'] }, () => {
  test('a Quick report is made from a table, its rows add up to the total, and it is saved and reopened', async ({ userPage: page, report }) => {
    const path = await report('e2e-r980-quick');
    const table = await newReturnsReport(page);
    const before = await rows(table);
    const reasons = before.filter(([name]) => name !== 'Grand total');
    expect(reasons.length).toBeGreaterThan(1);
    // the cells are rounded to whole units: at most half a unit off each
    expect(Math.abs(total(before)! - reasons.reduce((sum, [, v]) => sum + v, 0))).toBeLessThanOrEqual(reasons.length / 2);

    await saveAs(page, path);
    await page.goto(`${DESIGNER}&path=${encodeURIComponent(path)}`);
    const reopened = page.getByRole('main').getByRole('table');
    await expect(reopened.getByRole('cell', { name: 'Grand total' })).toBeVisible({ timeout: 30_000 });
    expect(await rows(reopened)).toEqual(before);
    await expect(page.getByRole('textbox', { name: 'Report title' })).toHaveValue('Returns');
  });

  test('a group gives subtotals that add up to the grand total, and is kept when saved', async ({ userPage: page, report }) => {
    const path = await report('e2e-r980-group');
    const table = await newReturnsReport(page);
    const grand = total(await rows(table))!;

    await fieldMenu(page, 'Channel', 'Group by');
    const groups = page.getByRole('main').getByLabel('Group by', { exact: true });
    await expect(groups).toContainText('1. Channel');
    await expect(table.getByRole('cell', { name: /^Channel: / }).first()).toBeVisible();
    const grouped = await rows(table);
    const subtotals = grouped.filter(([name]) => / total$/.test(name) && name !== 'Grand total');
    expect(subtotals.length).toBeGreaterThan(1);
    expect(Math.abs(subtotals.reduce((sum, [, v]) => sum + v, 0) - grand)).toBeLessThanOrEqual(subtotals.length / 2);
    expect(total(grouped)).toBe(grand);

    await saveAs(page, path);
    await page.goto(`${DESIGNER}&path=${encodeURIComponent(path)}`);
    await expect(page.getByRole('main').getByLabel('Group by', { exact: true })).toContainText('1. Channel', { timeout: 30_000 });
  });
});

test.describe('prompts and the report viewer', { tag: ['@CWBA-980'] }, () => {
  test('a prompt filters the report, and the viewer runs it again with another value', async ({ userPage: page, report }) => {
    test.setTimeout(120_000);
    const path = await report('e2e-r980-prompt');
    const table = await newReturnsReport(page);
    const all = new Map(await rows(table));

    await fieldMenu(page, 'Return Reason', 'Add as prompt…');
    const filter = page.getByRole('dialog', { name: 'Filter on Return Reason' });
    await expect(filter.getByRole('checkbox', { name: 'Ask for this value when the report is viewed (prompt)' })).toBeChecked();
    await filter.getByRole('checkbox', { name: 'Defective', exact: true }).check();
    await filter.getByRole('button', { name: 'Apply' }).click();
    await expect(page.getByRole('main').getByRole('button', { name: 'Remove prompt' })).toBeVisible();
    await expect(table.getByRole('cell', { name: 'Changed mind' })).toHaveCount(0);
    expect(total(await rows(table))).toBe(all.get('Defective'));
    await saveAs(page, path);

    // the console's viewer asks for the prompt, and another value gives that value's rows
    await page.goto(`/pentaho/console/files?path=${encodeURIComponent(HOME)}`);
    await page.getByRole('row').filter({ hasText: 'e2e-r980-prompt' }).dblclick();
    await expect(page).toHaveURL(/\/pentaho\/console\/view\?/);
    const prompt = page.getByRole('complementary', { name: 'Report parameters' }).getByRole('textbox', { name: 'Return Reason' });
    await expect(prompt).toHaveValue('Defective');
    const output = page.frameLocator('main iframe').first();
    const first = await viewerRows(output);
    expect(first.find((r) => r[0] === 'Grand total')?.map(money).at(-1)).toBe(all.get('Defective'));

    await prompt.fill('Changed mind');
    await prompt.press('Tab');
    await page.getByRole('toolbar', { name: 'Report' }).getByRole('button', { name: 'Refresh' }).click();
    await expect(output.getByRole('cell', { name: 'Changed mind' }).first()).toBeVisible({ timeout: 60_000 });
    const second = await viewerRows(output);
    expect(second.some((r) => r[0] === 'Defective')).toBe(false);
    expect(second.find((r) => r[0] === 'Grand total')?.map(money).at(-1)).toBe(all.get('Changed mind'));
  });
});

test.describe('Designer mode', { tag: ['@CWBA-980'] }, () => {
  test('a label placed in Designer mode is saved and shows in the viewer', async ({ userPage: page, report }) => {
    test.setTimeout(120_000);
    const path = await report('e2e-r980-designer');
    const text = `e2e label ${Date.now().toString(36)}`;
    await newReturnsReport(page);
    await page.getByRole('group', { name: 'Editing mode' }).getByRole('button', { name: 'Designer' }).click();
    await page.getByRole('main').getByRole('region', { name: 'Report Header' }).click();
    await page.getByRole('toolbar', { name: 'Insert' }).getByRole('button', { name: 'Label', exact: true }).click();
    const details = page.getByRole('complementary', { name: 'Details' });
    await details.getByRole('tab', { name: /^Attributes/ }).click();
    await details.getByRole('textbox', { name: 'Find a property' }).fill('value');
    await details.getByRole('textbox', { name: 'value', exact: true }).fill(text);
    await details.getByRole('textbox', { name: 'value', exact: true }).press('Enter');
    await saveAs(page, path);

    await page.goto(`/pentaho/console/view?path=${encodeURIComponent(path)}`);
    const output = page.frameLocator('main iframe').first();
    await expect(output.getByText(text)).toBeVisible({ timeout: 60_000 });
  });
});
