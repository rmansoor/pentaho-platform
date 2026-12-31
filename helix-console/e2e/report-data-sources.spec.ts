/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { expect, type Locator } from '@playwright/test';
import { csrfHeaders, test } from './support';

/*
 * Studio Reporting's approved report data sources, as the console's Connections page and the server keep them
 * (live check 2026-12-31): a save names the version it was made from (CWBA-1283, CWBA-1391), and an allowed
 * connection that is deleted doesn't make a later one with the same name allowed (CWBA-1295).
 * Needs Studio Reporting on the server; skipped without it.
 */

const SOURCES = '/pentaho/plugin/studio-reporting/api/sources';
type Sources = { approved: { sql: { name: string }[]; olap: unknown[] } };

// the sample database that comes with the server (as in studio-data.spec.ts)
const fillConnection = async (sheet: Locator, name: string) => {
  await sheet.getByLabel('Connection name').fill(name);
  await sheet.getByLabel('Database type').selectOption({ label: 'Hypersonic' });
  await sheet.getByLabel('Server (host name)').fill('localhost');
  await sheet.getByLabel('Port').fill('9001');
  await sheet.getByLabel('Database name').fill('retail');
  await sheet.getByLabel('User name').fill('pentaho_user');
  await sheet.getByLabel('Password').fill('password');
};

test('A save of the report data sources must name the list it was made from', { tag: ['@CON-06', '@CWBA-1283', '@CWBA-1391'] }, async ({ page }) => {
  const request = page.request;
  const read = await request.get(SOURCES, { headers: { Accept: 'application/json' } });
  test.skip(read.status() === 404, 'Studio Reporting is not installed');
  expect(read.ok(), `GET sources: ${read.status()}`).toBe(true);
  const version = read.headers()['etag'];
  expect(version, 'the list has a version').toBeTruthy();
  const { approved } = (await read.json()) as Sources;
  // the same list again: nothing changes even when a save goes through
  const body = { sql: approved.sql, olap: approved.olap };
  const csrf = await csrfHeaders(request, SOURCES);

  const unnamed = await request.put(SOURCES, { data: body, headers: csrf });
  expect(unnamed.status(), 'no If-Match: refused (CWBA-1391)').toBe(428);
  const refusal = (await unnamed.json()) as Sources & { error: string; code: string };
  expect(refusal.code).toBe('required');
  expect(refusal.error).toContain('If-Match');
  expect(refusal.approved.sql.map((s) => s.name), 'the answer carries the list as it is').toEqual(approved.sql.map((s) => s.name));
  expect(unnamed.headers()['etag']).toBe(version);

  const stale = await request.put(SOURCES, { data: body, headers: { ...csrf, 'If-Match': '"not-the-version"' } });
  expect(stale.status(), 'an old version: refused (CWBA-1283)').toBe(409);
  expect(((await stale.json()) as { code: string }).code).toBe('changed');

  const saved = await request.put(SOURCES, { data: body, headers: { ...csrf, 'If-Match': version! } });
  expect(saved.status(), 'the current version: saved').toBe(200);
});

test('A deleted connection that was allowed in reports leaves no approval for a new one with its name', { tag: ['@CON-06', '@CWBA-1295', '@CWBA-1281'] }, async ({ page, server }) => {
  test.setTimeout(120_000);
  const read = await page.request.get(SOURCES, { headers: { Accept: 'application/json' } });
  test.skip(read.status() === 404, 'Studio Reporting is not installed');
  const name = 'e2e lc-R-1295 connection';
  await server.disallowInReports(name);
  await server.deleteConnection(name);
  const row = page.getByRole('list', { name: 'Databases and models' }).getByRole('listitem').filter({ hasText: name });
  const toggle = row.getByRole('switch', { name: `Allow ${name} in reports` });
  const create = async () => {
    await page.goto('/pentaho/console/connections');
    await page.getByRole('button', { name: 'New database connection' }).click();
    const sheet = page.getByRole('dialog', { name: 'New database connection' });
    await fillConnection(sheet, name);
    await sheet.getByRole('button', { name: 'Create connection' }).click();
    await expect(page.getByText(`Created connection "${name}"`)).toBeVisible();
  };
  const approvedNames = async () => {
    const r = await page.request.get(SOURCES, { headers: { Accept: 'application/json' } });
    return ((await r.json()) as Sources).approved.sql.map((s) => s.name);
  };
  try {
    await create();
    await toggle.click();
    await expect(page.getByText(`"${name}" is now allowed in reports`)).toBeVisible();
    expect(await approvedNames()).toContain(name);
    await page.screenshot({ path: test.info().outputPath('1-allowed.png') });

    // deleted on Connections, then made again with the same name
    await row.getByRole('button', { name: `More actions for ${name}`, exact: true }).click();
    await page.getByRole('menuitem', { name: 'Delete' }).click();
    await page.getByRole('dialog', { name: `Delete "${name}"?` }).getByRole('button', { name: 'Delete', exact: true }).click();
    await expect(row).toHaveCount(0);
    await create();

    await page.reload();
    await expect(toggle, 'the new connection starts not allowed').not.toBeChecked();
    await expect(row.getByText('Allowed in reports')).toHaveCount(0);
    expect(await approvedNames(), 'and the server no longer counts the old approval').not.toContain(name);
    await page.screenshot({ path: test.info().outputPath('2-recreated-not-allowed.png') });
  } finally {
    await server.disallowInReports(name);
    await server.deleteConnection(name);
  }
});
