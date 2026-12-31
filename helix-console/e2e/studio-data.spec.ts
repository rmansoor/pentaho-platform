/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { readFileSync } from 'node:fs';
import { expect, type Download, type Locator } from '@playwright/test';
import { openFolder, REPORT, test } from './support';

/* Studio editors inside the console, a report in every format it offers, and data sources. */

// The New menu's names: Report, Analysis, Dashboard since CWBA-781; older plugin builds still say "Studio …".
for (const kind of ['Report', 'Analysis', 'Dashboard']) {
  test(`New > ${kind} opens in a tab of the console, and Home is one click away`, { tag: ['@TAB-01', '@SHL-02'] }, async ({ page }) => {
    await page.goto('/pentaho/console/home');
    await page.getByRole('banner').getByRole('button', { name: 'New', exact: true }).click();
    const entry = page.getByRole('menuitem', { name: new RegExp(`^(Studio )?${kind}$`) });
    const item = (await entry.textContent())!.trim();
    await entry.click();
    await expect(page).toHaveURL(/\/pentaho\/console\/content\?/);
    // the editor itself, not an error page: it has something to press
    await expect(page.frameLocator(`iframe[title="${item}"]`).getByRole('button').first()).toBeVisible({ timeout: 30_000 });
    // New › Report starts with its chooser open (CWBA-383). A plugin's dialog blocks the console until it closes
    // (CWBA-829), and Escape reaches it, because the console moves focus into the frame.
    const chooser = page.frameLocator(`iframe[title="${item}"]`).getByRole('dialog');
    // It opens once the designer knows whether Quick reports are on; then, or never.
    if (await chooser.waitFor({ state: 'visible', timeout: 5_000 }).then(() => true, () => false)) {
      await page.keyboard.press('Escape');
      await expect(chooser).toHaveCount(0);
    }

    await page.getByRole('navigation', { name: 'Areas' }).getByRole('link', { name: 'Home', exact: true }).click();
    await expect(page).toHaveURL(/\/pentaho\/console\/home$/);
    await expect(page.getByRole('heading', { level: 1, name: 'Home' })).toBeVisible();

    // and the document is still there
    await page.getByRole('tablist', { name: 'Open documents' }).getByRole('tab', { name: item }).click();
    await expect(page.frameLocator(`iframe[title="${item}"]`).getByRole('button').first()).toBeVisible({ timeout: 30_000 });
  });
}

/** How each kind of file starts, by extension. A server error saved as "report.pdf" fails here. */
const starts: Record<string, (bytes: Buffer) => boolean> = {
  pdf: (b) => b.subarray(0, 5).toString() === '%PDF-',
  xlsx: (b) => b.subarray(0, 4).toString('latin1') === 'PK\u0003\u0004',
  rtf: (b) => b.subarray(0, 5).toString() === '{\\rtf',
  html: (b) => /<html/i.test(b.toString()) && /<table/i.test(b.toString()),
  csv: (b) => b.includes('Garden') && !/<html/i.test(b.toString()),
  txt: (b) => b.includes('Garden') && !/<html/i.test(b.toString()),
  eml: (b) => /MIME-Version/i.test(b.toString()),
};

test('A report downloads in every format it offers', { tag: ['@RPT-07'] }, async ({ page }) => {
  test.setTimeout(120_000);
  await openFolder(page, REPORT.folder);
  await page.getByRole('row').filter({ hasText: REPORT.title }).dblclick();
  await page.getByRole('button', { name: 'Download', exact: true }).click();
  const formats = await page.getByRole('menuitem').allTextContents();
  await page.keyboard.press('Escape');

  const extensions: string[] = [];
  for (const format of formats) {
    await page.getByRole('button', { name: 'Download', exact: true }).click();
    const started: Promise<Download> = page.waitForEvent('download');
    await page.getByRole('menuitem', { name: format, exact: true }).click();
    const file = await started;
    const extension = file.suggestedFilename().split('.').at(-1)!;
    extensions.push(extension);
    const bytes = readFileSync(await file.path());
    expect.soft(starts[extension]?.(bytes), `${format} (${file.suggestedFilename()}, ${bytes.length} bytes)`).toBe(true);
  }
  expect(extensions).toEqual(expect.arrayContaining(['html', 'eml', 'pdf', 'xlsx', 'csv', 'rtf', 'txt']));
});

test('The sample data sources are listed, and an analysis can be exported', { tag: ['@DS-01', '@DS-03'] }, async ({ page }) => {
  await page.goto('/pentaho/console/connections');
  const list = page.getByRole('list', { name: 'Databases and models' });
  await page.getByRole('searchbox', { name: 'Search data sources' }).fill('retail');
  const analysis = list.getByRole('listitem').filter({ hasText: 'Analysis' });
  await expect(analysis).toContainText('Retail');
  // CWBA-785: Export and Delete are in the row's More actions menu
  const started = page.waitForEvent('download');
  await analysis.getByRole('button', { name: 'More actions for Retail', exact: true }).click();
  await page.getByRole('menuitem', { name: 'Export' }).click();
  const bytes = readFileSync(await (await started).path());
  // the Mondrian schema, alone or in a zip
  expect(bytes.includes('<Schema') || bytes.subarray(0, 2).toString() === 'PK').toBe(true);
});

// the sample database that comes with the server
const fillConnection = async (sheet: Locator, name: string, password: string) => {
  await sheet.getByLabel('Connection name').fill(name);
  await sheet.getByLabel('Database type').selectOption({ label: 'Hypersonic' });
  await sheet.getByLabel('Server (host name)').fill('localhost');
  await sheet.getByLabel('Port').fill('9001');
  await sheet.getByLabel('Database name').fill('retail');
  await sheet.getByLabel('User name').fill('pentaho_user');
  await sheet.getByLabel('Password').fill(password);
};

test('A new connection is saved, listed, opened again without its password, and deleted', { tag: ['@CON-01', '@CON-02', '@CON-04'] }, async ({ page, server }) => {
  const name = 'e2e sample connection';
  await server.deleteConnection(name);
  try {
    await page.goto('/pentaho/console/connections');
    await page.getByRole('button', { name: 'New database connection' }).click();
    const sheet = page.getByRole('dialog', { name: 'New database connection' });
    await fillConnection(sheet, name, 'password');
    await sheet.getByRole('button', { name: 'Create connection' }).click();
    await expect(page.getByText(`Created connection "${name}"`)).toBeVisible();

    await page.reload();
    const row = page.getByRole('list', { name: 'Databases and models' }).getByRole('listitem').filter({ hasText: name });
    await row.getByRole('button', { name: `Edit ${name}` }).click();
    const edit = page.getByRole('dialog', { name: `Edit "${name}"` });
    await expect(edit.getByLabel('Database name')).toHaveValue('retail');
    await expect(edit.getByLabel('Password'), 'the saved password is never sent back').toHaveValue('');
    await page.keyboard.press('Escape');
    await expect(edit).toBeHidden();

    await row.getByRole('button', { name: `More actions for ${name}`, exact: true }).click();
    await page.getByRole('menuitem', { name: 'Delete' }).click();
    await page.getByRole('dialog', { name: `Delete "${name}"?` }).getByRole('button', { name: 'Delete', exact: true }).click();
    await expect(row).toHaveCount(0);
  } finally {
    await server.deleteConnection(name);
  }
});

test('Test connection tells a right password from a wrong one, and uses the saved one only for the saved address', { tag: ['@CON-03'] }, async ({ page, server }) => {
  const name = 'e2e tested connection';
  await server.deleteConnection(name);
  try {
    await page.goto('/pentaho/console/connections');
    await page.getByRole('button', { name: 'New database connection' }).click();
    const sheet = page.getByRole('dialog', { name: 'New database connection' });
    const answer = sheet.getByRole('status');
    const test = async () => {
      await page.getByRole('dialog').getByRole('button', { name: 'Test connection' }).click();
    };
    await fillConnection(sheet, name, 'not-the-password');
    await test();
    await expect(answer).toContainText('refused the user name or password', { timeout: 30_000 });
    await sheet.getByLabel('Password').fill('password');
    await test();
    await expect(answer).toContainText('Connected to "retail".', { timeout: 30_000 });
    await sheet.getByRole('button', { name: 'Create connection' }).click();
    await expect(sheet).toBeHidden();

    await page.getByRole('button', { name: `Edit ${name}` }).click();
    const edit = page.getByRole('dialog', { name: `Edit "${name}"` });
    await expect(edit.getByLabel('Password')).toHaveValue('');
    await test();
    await expect(edit.getByRole('status'), 'the saved password').toContainText('Connected to "retail".', { timeout: 30_000 });
    await edit.getByLabel('Server (host name)').fill('127.0.0.1');
    await test();
    await expect(edit.getByRole('status'), 'another address').toContainText('Type the password to test this');
  } finally {
    await server.deleteConnection(name);
  }
});

test('An administrator allows a connection in reports on Connections, and the Report Designer offers it', { tag: ['@CON-06', '@CWBA-1281', '@CWBA-1279', '@CWBA-1280'] }, async ({ page, server }) => {
  test.setTimeout(120_000); // the Report Designer loads in the middle
  const name = 'e2e report connection';
  await server.disallowInReports(name);
  await server.deleteConnection(name);
  try {
    await page.goto('/pentaho/console/connections');
    await page.getByRole('button', { name: 'New database connection' }).click();
    const sheet = page.getByRole('dialog', { name: 'New database connection' });
    await fillConnection(sheet, name, 'password');
    await sheet.getByRole('button', { name: 'Create connection' }).click();
    await expect(page.getByText(`Created connection "${name}"`)).toBeVisible();

    const row = page.getByRole('list', { name: 'Databases and models' }).getByRole('listitem').filter({ hasText: name });
    const toggle = row.getByRole('switch', { name: `Allow ${name} in reports` });
    await expect(toggle).not.toBeChecked();
    await toggle.click();
    await expect(page.getByText(`"${name}" is now allowed in reports`)).toBeVisible();
    await page.reload();
    await expect(toggle).toBeChecked();
    await expect(row.getByText('Allowed in reports')).toBeVisible();

    // the Report Designer reads the same list: a new SQL data source can use the connection
    await page.getByRole('banner').getByRole('button', { name: 'New', exact: true }).click();
    const entry = page.getByRole('menuitem', { name: /^(Studio )?Report$/ });
    const item = (await entry.textContent())!.trim();
    await entry.click();
    const designer = page.frameLocator(`iframe[title="${item}"]`);
    const chooser = designer.getByRole('dialog', { name: 'New report' });
    await chooser.getByRole('radio', { name: /^Blank canvas/ }).check({ timeout: 30_000 });
    await chooser.getByRole('button', { name: 'Create report' }).click();
    await designer.getByRole('tablist', { name: 'Structure' }).getByRole('tab', { name: 'Data' }).click({ timeout: 30_000 });
    // CWBA-1279: one Add data source menu. CWBA-1280: an administrator sees every server connection; one not allowed in
    // reports is disabled there, with its own Approve for reports button
    await designer.getByRole('button', { name: 'Add data source' }).click();
    await designer.getByRole('menu').getByRole('menuitem', { name: /SQL/ }).click();
    const offered = designer.getByRole('listbox', { name: 'Server connections' }).getByRole('option', { name: new RegExp(`^${name}`) });
    await expect(offered).toHaveAttribute('aria-disabled', 'false');
    await expect(offered.getByRole('button', { name: 'Approve for reports' })).toHaveCount(0);

    // and taking it off here takes it off there
    await page.goto('/pentaho/console/connections');
    await toggle.click();
    await expect(page.getByText(`"${name}" is no longer allowed in reports`)).toBeVisible();
    await expect(toggle).not.toBeChecked();
  } finally {
    await server.disallowInReports(name);
    await server.deleteConnection(name);
  }
});
