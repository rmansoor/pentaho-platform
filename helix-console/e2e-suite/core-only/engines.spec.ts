/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import type { Page } from '@playwright/test';
import { fileRow, openFolder } from '../../e2e/support';
import { expect, test } from '../support/fixtures';
import { CONTENT, FOLDER, PIPELINE_DATASET, path } from './content';

/*
 * CWBA-1032 (Reporting), CWBA-1034 (Pipelines), CWBA-1036 (Analysis) on a server without the engines (CWBA-1030, start
 * B): their content was made while the engines were installed (seed.setup.ts). Rule 8 of the engine-plugins design:
 * a missing engine is hidden, not broken. Files says which plugin a file needs and offers nothing that needs it;
 * opening the file says so (administrator: Install it; anyone else: ask the administrator); the engine's addresses
 * answer 404 engine-not-installed; its schedules are paused with that reason, never deleted.
 */

const viewer = (file: string) => `/pentaho/console/view?path=${encodeURIComponent(path(file))}`;
const scheduleRow = (page: Page, name: string) =>
  page.getByRole('table', { name: 'Schedules' }).getByRole('row').filter({ hasText: name });

for (const c of CONTENT) {
  test.describe(`without the ${c.name} plugin`, { tag: [`@${{ reporting: 'CWBA-1032', pipelines: 'CWBA-1034', analysis: 'CWBA-1036' }[c.engine]}`, '@core-only'] }, () => {
    test(`Files marks ${c.file} as needing the ${c.name} plugin`, async ({ userPage }) => {
      await openFolder(userPage, FOLDER);
      await expect(fileRow(userPage, c.title)).toContainText(`Needs the ${c.name} plugin`);
    });

    test(`opening ${c.file} says which plugin it needs`, async ({ adminPage, userPage }) => {
      await adminPage.goto(viewer(c.file));
      const forAdmin = adminPage.getByRole('status').filter({ hasText: `This needs the ${c.name} plugin.` });
      await expect(forAdmin).toBeVisible();
      await expect(forAdmin.getByRole('button', { name: 'Install it' })).toBeVisible();

      await userPage.goto(viewer(c.file));
      const forUser = userPage.getByRole('status').filter({ hasText: `This needs the ${c.name} plugin.` });
      await expect(forUser).toBeVisible();
      await expect(forUser).toContainText('Ask your administrator to install it.');
      await expect(forUser.getByRole('button', { name: 'Install it' })).toHaveCount(0);
    });
  });
}

test.describe('engine addresses', { tag: ['@CWBA-1032', '@CWBA-1034', '@CWBA-1036', '@core-only'] }, () => {
  test('a missing engine’s addresses answer 404 engine-not-installed', async ({ userApi }) => {
    for (const c of CONTENT) {
      const id = encodeURIComponent(path(c.file).replaceAll('/', ':'));
      const answer = await userApi.request.get(`/pentaho/api/repos/${id}/viewer`, { headers: { Accept: 'application/json' } });
      expect(answer.status(), c.file).toBe(404);
      expect(await answer.json(), c.file).toMatchObject({ code: 'engine-not-installed', engine: c.engine });
    }
  });
});

test.describe('schedules of a missing engine', { tag: ['@CWBA-1032', '@CWBA-1034', '@core-only'] }, () => {
  test('are paused with the reason, not deleted', async ({ adminPage }) => {
    await adminPage.goto('/pentaho/console/schedules');
    for (const c of CONTENT.filter((c) => c.schedule)) {
      const row = scheduleRow(adminPage, c.schedule!);
      await expect(row, c.schedule).toHaveCount(1);
      await expect(row).toContainText(`Paused: needs the ${c.name} plugin`);
    }
  });
});

test.describe('data of a missing engine', { tag: ['@core-only'] }, () => {
  test('a pipeline dataset keeps its data and says it needs the Pipelines plugin', { tag: '@CWBA-1034' }, async ({ adminPage }) => {
    await adminPage.goto(`/pentaho/console/datasets/${PIPELINE_DATASET.id}`);
    const note = adminPage.getByRole('status').filter({ hasText: 'This needs the Pipelines plugin.' });
    await expect(note).toBeVisible();
    await expect(note).toContainText("Its data stays as last loaded; it can't be loaded again until then.");
    await expect(note.getByRole('button', { name: 'Install it' })).toBeVisible();
  });

  test('Connections and models counts the analysis models that are kept, and Datasets marks published ones', { tag: '@CWBA-1036' }, async ({ adminPage }) => {
    await adminPage.goto('/pentaho/console/datasources');
    await expect(adminPage.getByText(/^\d+ analysis models? (is|are) kept\. They need the Analysis plugin\.$/)).toBeVisible();
    await adminPage.goto('/pentaho/console/datasets');
    // the samples packages' datasets are published with an analysis model
    await expect(adminPage.getByText('Needs the Analysis plugin', { exact: true }).first()).toBeVisible();
  });
});
