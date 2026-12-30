/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { readFileSync } from 'node:fs';
import { expect, type Page } from '@playwright/test';
import { chooseFor, fileRow, openFolder, REPORT, type Server, signIn, test } from './support';

/*
 * Sharing a file, taking a folder to another place, and schedules that write output. Each test works in
 * a folder of its own with a copy of a sample report.
 */

test('A file shared with a user is there for them, and is gone once it is not shared any more', { tag: ['@PRP-02', '@PRP-03', '@PRP-04'] }, async ({ page, server, newFolder, newUser, visitor }) => {
  const folder = await newFolder('sharing');
  await server.copyInto(folder, `${REPORT.folder}/${REPORT.file}`);
  const user = await newUser('reader');
  const reader = await visitor();
  await signIn(reader, user);

  const sharing = async () => {
    await openFolder(page, folder);
    await chooseFor(page, REPORT.title, 'Share…');
    await expect(page.getByRole('table', { name: 'Who has access' })).toBeVisible();
  };
  const save = async () => {
    await page.getByRole('dialog').getByRole('button', { name: 'Save', exact: true }).click();
    await expect(page.getByText(/^Saved changes to /)).toBeVisible();
  };
  const readerSees = async (expected: boolean) => {
    await openFolder(reader, folder);
    if (expected) await expect(fileRow(reader, REPORT.title)).toBeVisible();
    else await expect(reader.getByText('This folder is empty.')).toBeVisible();
    const file = await reader.request.get(`/pentaho/api/repo/files/${encodeURIComponent(`${folder}/${REPORT.file}`.replaceAll('/', ':'))}/properties`);
    expect(file.status() === 200, 'the server gives the file itself').toBe(expected);
  };

  await readerSees(true); // everyone who signs in may read Public

  await sharing();
  await page.getByRole('switch', { name: "Use the folder's permissions" }).click();
  // the Authenticated role is shown as "Everyone who can sign in" in the Share dialog
  await page.getByRole('button', { name: 'Remove Everyone who can sign in' }).click();
  await save();
  await readerSees(false);

  await sharing();
  // names are found by typing their start (CWBA-952)
  await page.getByLabel('Find a user or role').fill(user);
  await expect(page.getByLabel('Add a user or role').getByRole('option', { name: user })).toBeAttached();
  await page.getByLabel('Add a user or role').selectOption({ label: user });
  await page.getByRole('button', { name: 'Add', exact: true }).click();
  await expect(page.getByRole('checkbox', { name: `Read for ${user}` })).toBeChecked();
  await expect(page.getByRole('checkbox', { name: `Write for ${user}` })).not.toBeChecked();
  await save();
  await readerSees(true);

  await sharing();
  await page.getByRole('button', { name: `Remove ${user}` }).click();
  await save();
  await readerSees(false);
});

test('A folder downloaded, deleted and uploaded again has the same files', { tag: ['@DWN-02', '@UPL-02'] }, async ({ page, server, newFolder }) => {
  const parent = await newFolder('round-trip');
  const folder = `${parent}/Monthly reports`;
  await server.createFolder(folder);
  const files = [REPORT.file, 'Stock-outs.prpt'];
  for (const file of files) await server.copyInto(folder, `${REPORT.folder}/${file}`);
  const before = await Promise.all(files.map((file) => server.read(`${folder}/${file}`)));

  await openFolder(page, parent);
  const download = page.waitForEvent('download');
  await chooseFor(page, 'Monthly reports', 'Download as .zip');
  const zip = await (await download).path();

  await chooseFor(page, 'Monthly reports', 'Send to trash');
  await expect(page.getByText('This folder is empty.')).toBeVisible();

  await page.getByRole('banner').getByRole('button', { name: 'New', exact: true }).click();
  await page.getByRole('menuitem', { name: 'Upload files' }).click();
  const dialog = page.getByRole('dialog', { name: 'Upload files' });
  await dialog.locator('input[type="file"]').setInputFiles({ name: 'Monthly reports.zip', mimeType: 'application/zip', buffer: readFileSync(zip) });
  await dialog.getByRole('button', { name: 'Upload' }).click();
  await expect(page.getByText('Uploaded "Monthly reports.zip"')).toBeVisible({ timeout: 30_000 });
  await expect(fileRow(page, 'Monthly reports')).toBeVisible();

  expect((await server.list(folder)).filter((name) => name.endsWith('.prpt'))).toEqual([...files].sort());
  const after = await Promise.all(files.map((file) => server.read(`${folder}/${file}`)));
  after.forEach((bytes, i) => expect(bytes.equals(before[i]!), `${files[i]} has the same content`).toBe(true));
});

/** A report whose HTML output is one file; others write each picture next to it. */
const SCHEDULED = { file: 'Returns by Reason.prpt', title: 'Returns by Reason' };

/** The files a schedule wrote: they have its name, with a number from the second one on. */
const outputs = async (server: Server, folder: string, name: string) => (await server.list(folder)).filter((file) => file.startsWith(name));

/**
 * Waits until a run that had already started has written its file: no new output for 10 seconds, or a minute in all.
 * Deleting the folder while a run writes into it fails, or the folder comes back (CWBA-484).
 */
async function settled(server: Server, folder: string, name: string) {
  let [count, quiet] = [-1, 0];
  for (let i = 0; i < 30 && quiet < 5; i++) {
    const now = (await outputs(server, folder, name)).length;
    quiet = now === count ? quiet + 1 : 0;
    count = now;
    await new Promise((done) => setTimeout(done, 2_000));
  }
}

/** Opens "New schedule" for the report in `folder`, names it and sets the folder for its output. */
async function newSchedule(page: Page, folder: string, name: string, output: string) {
  await openFolder(page, folder);
  await chooseFor(page, SCHEDULED.title, 'Schedule…');
  const sheet = page.getByRole('dialog', { name: 'New schedule' });
  await sheet.getByLabel('Output file name').fill(name);
  await sheet.getByRole('button', { name: 'Browse…' }).click();
  const picker = page.getByRole('dialog', { name: 'Choose where to save the output' });
  await picker.getByLabel('Go to folder').fill(output);
  await picker.getByLabel('Go to folder').press('Enter');
  await picker.getByRole('button', { name: 'Choose', exact: true }).click();
  await expect(picker).toBeHidden();
  // the report has parameters (all with defaults); the schedule can be saved once they are there
  await expect(sheet.getByRole('heading', { name: 'Report parameters' })).toBeVisible();
  await expect(sheet.getByText("Loading the report's parameters…")).toHaveCount(0);
  return sheet;
}

const scheduleRow = (page: Page, name: string) => page.getByRole('table', { name: 'Schedules' }).getByRole('row').filter({ hasText: name });

test('A daily schedule run now writes its output to the chosen folder; deleting it keeps the output', { tag: ['@SWZ-01', '@SWZ-07', '@SCH-01', '@SCH-03', '@SCH-06'] }, async ({ page, server, newFolder }) => {
  const name = 'e2e daily inventory';
  const folder = await newFolder('schedule-daily');
  const output = `${folder}/output`;
  await server.createFolder(output);
  await server.copyInto(folder, `${REPORT.folder}/${SCHEDULED.file}`);
  await server.deleteSchedules(name);
  try {
    const sheet = await newSchedule(page, folder, name, output);
    await sheet.getByRole('button', { name: 'Create schedule' }).click();
    await expect(page.getByText(`Scheduled "${name}"`)).toBeVisible();

    await page.goto('/pentaho/console/schedules');
    const row = scheduleRow(page, name);
    await expect(row).toContainText('Active');
    await expect(row).toContainText('Not yet');
    expect(await outputs(server, output, name), 'no output before the first run').toEqual([]);

    await row.getByRole('button', { name: `Run ${name} now` }).click();
    await expect(page.getByText(`Started "${name}"`)).toBeVisible();
    await expect.poll(() => outputs(server, output, name), { timeout: 60_000, message: 'the run writes its output' }).toHaveLength(1);
    expect((await outputs(server, output, name))[0]).toMatch(new RegExp(`^${name}\\.\\w+$`));
    await page.getByRole('button', { name: 'Refresh' }).first().click();
    await expect(row, 'its last run').not.toContainText('Not yet');

    await row.getByRole('button', { name: `Delete ${name}` }).click();
    await page.getByRole('dialog', { name: `Delete "${name}"?` }).getByRole('button', { name: 'Delete schedule' }).click();
    await expect(page.getByText(`Deleted "${name}"`)).toBeVisible();
    await expect(row).toHaveCount(0);
    expect(await outputs(server, output, name)).toHaveLength(1);
  } finally {
    await server.deleteSchedules(name);
  }
});

test('A schedule that repeats runs by itself, and stops while it is paused', { tag: ['@SWZ-02', '@SCH-04'] }, async ({ page, server, newFolder }) => {
  test.setTimeout(240_000);
  const name = 'e2e repeating inventory';
  const folder = await newFolder('schedule-repeating');
  const output = `${folder}/output`;
  await server.createFolder(output);
  await server.copyInto(folder, `${REPORT.folder}/${SCHEDULED.file}`);
  await server.deleteSchedules(name);
  try {
    const sheet = await newSchedule(page, folder, name, output);
    await sheet.getByRole('button', { name: 'More', exact: true }).click(); // the rarer repeats wait behind More (CWBA-785)
    await sheet.getByText('Every few seconds').click();
    await sheet.getByLabel('Every how many seconds').fill('10');
    // the form starts at the next full hour; this starts at once
    const started = await page.evaluate(() => {
      const t = new Date(Date.now() - 60_000);
      const pad = (n: number) => String(n).padStart(2, '0');
      return { date: `${t.getFullYear()}-${pad(t.getMonth() + 1)}-${pad(t.getDate())}`, time: `${pad(t.getHours())}:${pad(t.getMinutes())}` };
    });
    await sheet.getByLabel('Starting').fill(started.date);
    await sheet.getByLabel('From').fill(started.time);
    await sheet.getByRole('button', { name: 'Create schedule' }).click();
    await expect(page.getByText(`Scheduled "${name}"`)).toBeVisible();
    // a start in the past moves to the schedule's next due time (CWBA-479), so two runs come within seconds
    await expect.poll(async () => (await outputs(server, output, name)).length, { timeout: 60_000, message: 'two runs by itself' }).toBeGreaterThanOrEqual(2);

    await page.goto('/pentaho/console/schedules');
    const row = scheduleRow(page, name);
    await row.getByRole('button', { name: `Pause ${name}` }).click();
    await expect(row).toContainText('Paused');
    await page.waitForTimeout(5_000); // a run that had already started may still write
    const paused = (await outputs(server, output, name)).length;
    await page.waitForTimeout(25_000);
    expect((await outputs(server, output, name)).length, 'no runs while paused').toBe(paused);

    await row.getByRole('button', { name: `Resume ${name}` }).click();
    await expect(row).toContainText('Active');
    await expect.poll(async () => (await outputs(server, output, name)).length, { timeout: 60_000, message: 'runs again' }).toBeGreaterThan(paused);
  } finally {
    await server.deleteSchedules(name);
    await settled(server, output, name);
  }
});
