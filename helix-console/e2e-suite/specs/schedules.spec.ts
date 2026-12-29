/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import type { Page } from '@playwright/test';
import { chooseFor, openFolder, REPORT } from '../../e2e/support';
import { ACCOUNTS } from '../support/accounts';
import type { AdminApi } from '../support/admin-api';
import { expect, test } from '../support/fixtures';

/*
 * CWBA-977: schedules beyond the old suite's create / run now / delete / pause (e2e/sharing-schedules.spec.ts):
 * editing, the history of runs, e-mailed output (a throwaway mail catcher), a failed run, and who may do what.
 *
 * E-mail needs harness/mailpit.sh (E2E_SMTP_HOST, E2E_SMTP_PORT, E2E_MAILPIT_URL); without it that test skips.
 * Schedule values passed to pipelines belong with Studio Pipelines (no nightly coverage until that repository is public).
 */

/** A report whose HTML output is one file. */
const SCHEDULED = { file: 'Returns by Reason.prpt', title: 'Returns by Reason' };
const SMTP = { host: process.env.E2E_SMTP_HOST, port: process.env.E2E_SMTP_PORT, api: process.env.E2E_MAILPIT_URL };
const hasMail = !!(SMTP.host && SMTP.port && SMTP.api);

const outputs = async (admin: AdminApi, folder: string, name: string) => (await admin.server.list(folder)).filter((f) => f.startsWith(name));

/** Waits until runs have stopped writing (no new output for 10 seconds), so the folder can be deleted. */
async function settled(admin: AdminApi, folder: string, name: string) {
  let [count, quiet] = [-1, 0];
  for (let i = 0; i < 30 && quiet < 5; i++) {
    const now = (await outputs(admin, folder, name).catch(() => [])).length;
    quiet = now === count ? quiet + 1 : 0;
    count = now;
    await new Promise((done) => setTimeout(done, 2_000));
  }
}

/** A unique schedule name for this run: a left-over from an interrupted run, or another run on the server, can't match it. */
const unique = (name: string) => `${name} ${Date.now().toString(36)}`;

/**
 * The schedule's row, matched by its exact name. The scheduler's retry of a failed run is not listed (CWBA-1013), so a
 * name has one row.
 */
const scheduleRow = (page: Page, name: string) =>
  page.getByRole('table', { name: 'Schedules' }).getByRole('row')
    .filter({ has: page.getByRole('rowheader', { name: new RegExp(`^${name.replace(/[.*+?^${}()|[\]\\]/g, '\\$&')} `) }) });

/** Opens "New schedule" for the report `title` in `folder`, names it and sets the folder for its output. */
async function newSchedule(page: Page, folder: string, title: string, name: string, output: string) {
  await openFolder(page, folder);
  await chooseFor(page, title, 'Schedule…');
  const sheet = page.getByRole('dialog', { name: 'New schedule' });
  await sheet.getByLabel('Output file name').fill(name);
  await sheet.getByRole('button', { name: 'Browse…' }).click();
  const picker = page.getByRole('dialog', { name: 'Choose where to save the output' });
  await picker.getByLabel('Go to folder').fill(output);
  await picker.getByLabel('Go to folder').press('Enter');
  await picker.getByRole('button', { name: 'Choose', exact: true }).click();
  await expect(picker).toBeHidden();
  await expect(sheet.getByRole('heading', { name: 'Report parameters' })).toBeVisible();
  await expect(sheet.getByText("Loading the report's parameters…")).toHaveCount(0);
  return sheet;
}

/** A fresh folder `path` holding a copy of the sample report, with an output folder inside; deleted after the test. */
async function workspace(admin: AdminApi, path: string) {
  await admin.server.deleteFile(path);
  await admin.server.createFolder(path);
  await admin.server.createFolder(`${path}/output`);
  await admin.server.copyInto(path, `${REPORT.folder}/${SCHEDULED.file}`);
  return { folder: path, output: `${path}/output` };
}

test.describe('Schedules', { tag: ['@CWBA-977'] }, () => {
  test('a schedule is edited to repeat, runs by itself, pauses, and its history opens', async ({ adminPage: page, admin }) => {
    test.setTimeout(180_000);
    const name = unique('e2e 977 edited');
    const { folder, output } = await workspace(admin, '/public/e2e-s977-edit');
    await admin.server.deleteSchedules(name);
    try {
      const sheet = await newSchedule(page, folder, SCHEDULED.title, name, output);
      await sheet.getByRole('button', { name: 'Create schedule' }).click();
      await expect(page.getByText(`Scheduled "${name}"`)).toBeVisible();

      await page.goto('/pentaho/console/schedules');
      const row = scheduleRow(page, name);
      await expect(row).toContainText('Every day at');
      await row.getByRole('button', { name: `Edit ${name}` }).click();
      const edit = page.getByRole('dialog', { name: `Edit "${name}"` });
      await expect(edit.getByLabel('Output file name')).toHaveValue(name);
      // to repeat every 10 seconds from a minute ago, so it runs by itself within seconds
      await edit.getByRole('button', { name: 'More', exact: true }).click();
      await edit.getByText('Every few seconds').click();
      await edit.getByLabel('Every how many seconds').fill('10');
      const started = await page.evaluate(() => {
        const t = new Date(Date.now() - 60_000);
        const pad = (n: number) => String(n).padStart(2, '0');
        return { date: `${t.getFullYear()}-${pad(t.getMonth() + 1)}-${pad(t.getDate())}`, time: `${pad(t.getHours())}:${pad(t.getMinutes())}` };
      });
      await edit.getByLabel('Starting').fill(started.date);
      await edit.getByLabel('From').fill(started.time);
      await edit.getByRole('button', { name: 'Save changes' }).click();
      await expect(page.getByText(`Saved "${name}"`)).toBeVisible();
      await expect(row).toContainText('Every 10 seconds');
      await expect.poll(async () => (await outputs(admin, output, name)).length, { timeout: 60_000 }).toBeGreaterThanOrEqual(1);
      // pause it, so the history is read while nothing more runs
      await row.getByRole('button', { name: `Pause ${name}` }).click();
      await expect(row).toContainText('Paused');

      await row.getByRole('button', { name: `History of ${name}` }).click();
      const history = page.getByRole('dialog', { name: `History of ${name}` });
      // CWBA-1012: a single server lists the runs it made, and says it records no skipped runs; the cluster records both
      await expect(history).toContainText('What happened at each due time in the last 30 days');
      await expect(history.getByRole('listitem').filter({ hasText: /^Ran/ }).first()).toBeVisible({ timeout: 30_000 });
    } finally {
      await admin.server.deleteSchedules(name);
      await settled(admin, output, name);
      await admin.server.deleteFile(folder);
    }
  });

  test('a run that fails is marked on the schedule', async ({ adminPage: page, admin }) => {
    test.setTimeout(180_000);
    const name = unique('e2e 977 failing');
    const { folder, output } = await workspace(admin, '/public/e2e-s977-fail');
    await admin.server.deleteSchedules(name);
    try {
      const sheet = await newSchedule(page, folder, SCHEDULED.title, name, output);
      await sheet.getByRole('button', { name: 'Create schedule' }).click();
      await expect(page.getByText(`Scheduled "${name}"`)).toBeVisible();
      // the report goes away after the schedule is made: its next run can't succeed
      await admin.server.deleteFile(`${folder}/${SCHEDULED.file}`);

      await page.goto('/pentaho/console/schedules');
      const row = scheduleRow(page, name);
      await row.getByRole('button', { name: `Run ${name} now` }).click();
      await expect(page.getByText(`Started "${name}"`)).toBeVisible();
      await expect.poll(async () => {
        await page.getByRole('button', { name: 'Refresh' }).first().click();
        return (await row.textContent()) ?? '';
      }, { timeout: 60_000, intervals: [3_000] }).toMatch(/Last run failed/);
      expect(await outputs(admin, output, name)).toEqual([]);
      // CWBA-1013: the scheduler retries the failed run once; the retry is neither a second schedule of that name nor a
      // one-time schedule that failed. Refresh once more so the retry has run too.
      await page.getByRole('button', { name: 'Refresh' }).first().click();
      await expect(row).toHaveCount(1);
      await expect(row).toContainText(/Every day at/);
      await expect(page.getByRole('list', { name: 'One-time schedules that failed' }).getByText(name)).toHaveCount(0);
    } finally {
      await admin.server.deleteSchedules(name);
      await admin.server.deleteFile(folder);
    }
  });

  test('who may schedule: a user without the right to run in the background can still schedule, and sees only their own schedules', async ({ userPage: page, adminPage, admin }) => {
    test.setTimeout(180_000);
    const mine = unique('e2e 977 analyst');
    const theirs = unique('e2e 977 admin only');
    const user = ACCOUNTS.analyst.user;
    const home = `/home/${user}/e2e-s977`;
    const shared = await workspace(admin, '/public/e2e-s977-perm');
    await admin.server.deleteSchedules(mine);
    await admin.server.deleteSchedules(theirs);
    try {
      // the administrator's schedule
      const adminSheet = await newSchedule(adminPage, shared.folder, SCHEDULED.title, theirs, shared.output);
      await adminSheet.getByRole('button', { name: 'Create schedule' }).click();
      await expect(adminPage.getByText(`Scheduled "${theirs}"`)).toBeVisible();

      // the analyst: Schedule… but no Run in background (that needs the right to run schedules)
      await openFolder(page, shared.folder);
      await page.getByRole('grid', { name: /^Files in / }).getByRole('row').filter({ hasText: SCHEDULED.title }).getByRole('button', { name: /^Actions for / }).click();
      await expect(page.getByRole('menuitem', { name: 'Schedule…' })).toBeVisible();
      await expect(page.getByRole('menuitem', { name: 'Run in background' })).toHaveCount(0);
      await page.keyboard.press('Escape');

      await admin.server.deleteFile(home);
      await admin.server.createFolder(home);
      const sheet = await newSchedule(page, shared.folder, SCHEDULED.title, mine, home);
      await sheet.getByRole('button', { name: 'Create schedule' }).click();
      await expect(page.getByText(`Scheduled "${mine}"`)).toBeVisible();

      await page.goto('/pentaho/console/schedules');
      await expect(scheduleRow(page, mine)).toBeVisible();
      await expect(scheduleRow(page, theirs)).toHaveCount(0);

      await adminPage.goto('/pentaho/console/schedules');
      await expect(scheduleRow(adminPage, mine)).toContainText(user);
      await expect(scheduleRow(adminPage, theirs)).toBeVisible();
    } finally {
      await admin.server.deleteSchedules(mine);
      await admin.server.deleteSchedules(theirs);
      await admin.server.deleteFile(home);
      await admin.server.deleteFile(shared.folder);
    }
  });
});

test.describe('Schedules that e-mail their output', { tag: ['@CWBA-977'] }, () => {
  test.skip(!hasMail, 'No test mail catcher: start one with e2e-suite/harness/mailpit.sh up (see the README)');

  type Mail = { Subject: string; To: { Address: string }[]; Attachments: number };
  const mails = async (page: Page, query: string): Promise<Mail[]> => {
    const r = await page.request.get(`${SMTP.api}/api/v1/search?query=${encodeURIComponent(query)}`);
    return r.ok() ? ((await r.json()) as { messages: Mail[] }).messages : [];
  };

  test('with a mail server set up, a test e-mail arrives, and a run e-mails its output as an attachment', async ({ adminPage: page, admin }) => {
    test.setTimeout(180_000);
    const name = unique('e2e 977 mailed');
    const from = 'helix-e2e@example.test';
    const to = `e2e-977-${Date.now()}@example.test`;
    const config = '/pentaho/api/emailconfig/getEmailConfig';
    const before = await (await admin.request.get(config, { headers: { Accept: 'application/json' } })).text();
    const { folder, output } = await workspace(admin, '/public/e2e-s977-mail');
    await admin.server.deleteSchedules(name);
    try {
      await page.goto('/pentaho/console/admin?tab=mail');
      const form = page.getByRole('region', { name: 'Mail server' });
      await form.getByLabel('Mail server (SMTP host)').fill(SMTP.host!);
      await form.getByLabel('Port').fill(SMTP.port!);
      await form.getByRole('radio', { name: 'None' }).check();
      await form.getByLabel('From address').fill(from);
      await form.getByLabel('From name').fill('Helix e2e');
      await form.getByRole('button', { name: 'Send test email' }).click();
      await expect(page.getByText('Test email sent. Check the From address’s inbox.')).toBeVisible({ timeout: 30_000 });
      await expect.poll(async () => (await mails(page, `to:${from}`)).length, { timeout: 30_000 }).toBeGreaterThan(0);
      await form.getByRole('button', { name: 'Save', exact: true }).click();
      await expect(page.getByText('Mail server settings saved')).toBeVisible();

      const sheet = await newSchedule(page, folder, SCHEDULED.title, name, output);
      await sheet.getByLabel('Email the output').check();
      await sheet.getByLabel('To', { exact: true }).fill(to);
      await sheet.getByLabel('Subject').fill(`E2E ${name}`);
      await sheet.getByRole('button', { name: 'Create schedule' }).click();
      await expect(page.getByText(`Scheduled "${name}"`)).toBeVisible();

      await page.goto('/pentaho/console/schedules');
      await scheduleRow(page, name).getByRole('button', { name: `Run ${name} now` }).click();
      await expect(page.getByText(`Started "${name}"`)).toBeVisible();
      await expect.poll(async () => mails(page, `to:${to}`), { timeout: 90_000, intervals: [3_000] })
        .toEqual([expect.objectContaining({ Subject: `E2E ${name}`, Attachments: 1 })]);
    } finally {
      await admin.server.deleteSchedules(name);
      await settled(admin, output, name);
      await admin.server.deleteFile(folder);
      const restored = await admin.write('put', '/emailconfig/setEmailConfig', { headers: { 'Content-Type': 'application/json' }, data: before });
      expect(restored.ok(), `restore the mail settings: ${restored.status()}`).toBe(true);
    }
  });
});
