/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import type { Page } from '@playwright/test';
import { fileRow, openFolder } from '../../e2e/support';
import { expect, test } from '../support/fixtures';
import { CONTENT, FOLDER, PIPELINE_DATASET, path } from './content';

/*
 * CWBA-1032 (Reporting), CWBA-1034 (Pipelines), CWBA-1036 (Analysis), start C of the core-only job: the engine plugins
 * start B took out are put back (.github/ci-core-only.sh start-c), as an administrator reinstalling them would.
 * "Installing the plugin brings everything back": no file, schedule, dataset or model says it needs a plugin any more,
 * the engines' addresses answer again, New offers their items, and the paused schedules are active again.
 *
 * Run with CORE_ONLY_PHASE=reinstall npm run e2e:core-only (playwright.core-only.config.ts).
 */

const NEEDS = /needs the (Reporting|Pipelines|Analysis) plugin/i;
const viewer = (file: string) => `/pentaho/console/view?path=${encodeURIComponent(path(file))}`;
const scheduleRow = (page: Page, name: string) =>
  page.getByRole('table', { name: 'Schedules' }).getByRole('row').filter({ hasText: name });

test.describe('after the engine plugins are installed again', { tag: ['@CWBA-1032', '@CWBA-1034', '@CWBA-1036', '@core-only'] }, () => {
  test('the server says every engine is installed', async ({ adminApi }) => {
    const bootstrap = await (await adminApi.request.get('/pentaho/api/helix/bootstrap', { headers: { Accept: 'application/json' } })).json();
    expect(bootstrap.engines.map((e: { id: string; runtime: boolean }) => `${e.id}:${e.runtime}`).sort())
      .toEqual(['analysis:true', 'pipelines:true', 'reporting:true']);
  });

  test('Files no longer marks the files, and opening them shows no notice', async ({ adminPage, userPage }) => {
    await openFolder(userPage, FOLDER);
    for (const c of CONTENT) {
      await expect(fileRow(userPage, c.title)).toBeVisible();
      await expect(fileRow(userPage, c.title)).not.toContainText(`Needs the ${c.name} plugin`);
    }
    for (const c of CONTENT) {
      await adminPage.goto(viewer(c.file));
      // the viewer has started on the file (its title is shown) without the engine's notice
      await expect(adminPage.getByText(c.title).first()).toBeVisible();
      await expect(adminPage.getByRole('status').filter({ hasText: `This needs the ${c.name} plugin.` })).toHaveCount(0);
    }
  });

  test('the engines’ addresses no longer answer engine-not-installed', async ({ userApi }) => {
    for (const c of CONTENT) {
      const id = encodeURIComponent(path(c.file).replaceAll('/', ':'));
      const answer = await userApi.request.get(`/pentaho/api/repos/${id}/viewer`, { headers: { Accept: 'application/json' } });
      const body = await answer.text();
      expect(body, c.file).not.toContain('engine-not-installed');
    }
  });

  // New > Report and New > Pipeline come with the designer plugins (Studio Reporting, Studio Pipelines), which this job
  // doesn't install; New > Analysis comes with Analytics Studio, which start B took out and start C put back
  test('New offers Analysis again', async ({ adminPage }) => {
    await openFolder(adminPage, '/public');
    await adminPage.getByRole('banner').getByRole('button', { name: 'New', exact: true }).click();
    await expect(adminPage.getByRole('menuitem', { name: 'New folder', exact: true })).toBeVisible();
    await expect(adminPage.getByRole('menuitem', { name: 'Analysis', exact: true })).toBeVisible();
    await adminPage.keyboard.press('Escape');
  });

  test('the paused schedules are active again, and nothing is counted as paused', async ({ adminPage }) => {
    await adminPage.goto('/pentaho/console/schedules');
    for (const c of CONTENT.filter((c) => c.schedule)) {
      const row = scheduleRow(adminPage, c.schedule!);
      await expect(row, c.schedule).toHaveCount(1);
      // the scheduler resumes them once it sees the engine; give it a few refreshes
      await expect(async () => {
        await adminPage.reload();
        await expect(scheduleRow(adminPage, c.schedule!)).toContainText('Active', { timeout: 2_000 });
      }, c.schedule).toPass({ timeout: 60_000 });
      await expect(scheduleRow(adminPage, c.schedule!)).not.toContainText(NEEDS);
    }
    await expect(adminPage.getByText(/until the (Reporting|Pipelines|Analysis) plugin is installed/)).toHaveCount(0);
  });

  test('datasets and models no longer say they need a plugin', async ({ adminPage }) => {
    await adminPage.goto(`/pentaho/console/datasets/${PIPELINE_DATASET.id}`);
    await expect(adminPage.getByRole('textbox', { name: /^Transformation/ })).toHaveValue(PIPELINE_DATASET.transformation);
    await expect(adminPage.getByRole('status').filter({ hasText: 'This needs the Pipelines plugin.' })).toHaveCount(0);

    await adminPage.goto('/pentaho/console/datasets');
    await expect(adminPage.getByText(PIPELINE_DATASET.name).first()).toBeVisible();
    await expect(adminPage.getByText('Needs the Analysis plugin', { exact: true })).toHaveCount(0);

    await adminPage.goto('/pentaho/console/datasources');
    await expect(adminPage.getByRole('button', { name: /^Analysis/ }).first()).toBeVisible();
    await expect(adminPage.getByText(/analysis models? (is|are) kept/)).toHaveCount(0);
  });
});
