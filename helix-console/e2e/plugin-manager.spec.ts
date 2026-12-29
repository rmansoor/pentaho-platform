/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { expect, type Page } from '@playwright/test';
import { join } from 'node:path';
import { csrfHeaders, openAdmin, test } from './support';

/*
 * Administration > Plugins against the real Plugin Manager (CWBA-555..563): the list, checking a package, staging an
 * install and cancelling it. Nothing restarts the server here; the restart, rollback and removal at start-up are
 * covered by .github/ci-plugin-manager-e2e.sh.
 *
 * HELIX_E2E_PACKAGES names a folder with the test packages console-e2e.yml builds with the server's own PackageWriter:
 *   e2e-console-1.0.0.hpk  an unsigned server plugin (the server allows unsigned packages for this run)
 *   e2e-console-9.0.0.hpk  the same plugin, requiring a Helix that doesn't exist yet
 * Without it, the tests that need a package are skipped. Every test leaves no change waiting for the next start.
 */

const PACKAGES = process.env.HELIX_E2E_PACKAGES;
const NAME = 'E2E console demo';
const ID = 'e2e-console';
const API = '/pentaho/api/plugin-manager/v1';

const table = (page: Page) => page.getByRole('table', { name: 'Installed plugins' });

/** Cancels a change to the test plugin left by a run that was cut off. */
async function cancelLeftover(page: Page) {
  const installed = await page.request.get(`${API}/installed`, { headers: { Accept: 'application/json' } });
  expect(installed.ok(), `GET installed: ${installed.status()}`).toBe(true);
  const pending = ((await installed.json()) as { pending?: Array<{ id: string }> | null }).pending ?? [];
  if (pending.some((c) => c.id === ID)) {
    const cancelled = await page.request.delete(`${API}/pending/${ID}`, { headers: await csrfHeaders(page.request, `${API}/pending/${ID}`) });
    expect(cancelled.ok(), `DELETE pending: ${cancelled.status()}`).toBe(true);
  }
}

async function choosePackage(page: Page, file: string) {
  await openAdmin(page, 'Installed plugins');
  await expect(table(page)).toBeVisible();
  await page.getByLabel('Plugin package (.hpk)').setInputFiles(join(PACKAGES!, file));
}

test('Plugins lists the server’s plugins, the built-in ones running', { tag: ['@PM-01'] }, async ({ page }) => {
  await openAdmin(page, 'Installed plugins');
  const rows = table(page).getByRole('row');
  await expect(rows.filter({ hasText: 'Comes with Helix' }).first()).toBeVisible();
  await expect(rows.filter({ hasText: 'Comes with Helix' }).filter({ hasText: 'Running' }).first()).toBeVisible();
  await expect(table(page).getByText('Failed', { exact: true }), 'no plugin failed to load').toHaveCount(0);
});

test.describe('with test packages', () => {
  test.skip(!PACKAGES, 'needs HELIX_E2E_PACKAGES');
  test.beforeEach(async ({ page }) => cancelLeftover(page));
  test.afterEach(async ({ page }) => cancelLeftover(page));

  test('Checking a package says what would change and stages nothing', { tag: ['@PM-02'] }, async ({ page }) => {
    await choosePackage(page, `${ID}-1.0.0.hpk`);
    const dialog = page.getByRole('dialog', { name: `Install ${NAME}?` });
    await expect(dialog).toContainText('1.0.0');
    await expect(dialog).toContainText('Not signed');
    await expect(dialog).toContainText('Helix');
    await dialog.getByRole('button', { name: 'Cancel' }).click();
    await expect(dialog).toBeHidden();
    await expect(page.getByRole('status', { name: 'Waiting for the next start' })).toHaveCount(0);
  });

  test('Install stages the plugin for the next start, and Cancel takes it back', { tag: ['@PM-03'] }, async ({ page }) => {
    await choosePackage(page, `${ID}-1.0.0.hpk`);
    const dialog = page.getByRole('dialog', { name: `Install ${NAME}?` });
    await dialog.getByRole('button', { name: 'Install at the next start' }).click();
    await expect(page.getByText(`${NAME} 1.0.0 is installed at the next start.`)).toBeVisible();
    // the staged plugin is listed (restart needed) with its manifest's name, so the waiting list names it too
    const waiting = page.getByRole('status', { name: 'Waiting for the next start' });
    await expect(waiting).toContainText(`Install ${NAME} 1.0.0`);

    await waiting.getByRole('button', { name: `Cancel the change to ${NAME}` }).click();
    await expect(page.getByText(`The change to ${NAME} is cancelled.`)).toBeVisible();
    await expect(waiting).toHaveCount(0);
  });

  test('A package for a newer Helix is refused with the reason', { tag: ['@PM-04'] }, async ({ page }) => {
    await choosePackage(page, `${ID}-9.0.0.hpk`);
    // CWBA-1190: the refusal stays open in a dialog of its own, with the reason, until it is closed
    const refused = page.getByRole('dialog', { name: `${ID}-9.0.0.hpk can’t be installed` });
    await expect(refused).toBeVisible();
    await expect(refused.getByRole('alert')).toContainText('needs Helix >=9.0.0');
    await expect(page.getByRole('dialog', { name: `Install ${NAME}?` })).toHaveCount(0);
  });

  test('A refusal stays until closed and is listed under Refused packages until cleared', { tag: ['@PM-06'] }, async ({ page }) => {
    await choosePackage(page, `${ID}-9.0.0.hpk`);
    // CWBA-1223: the reason doesn't go away by itself
    const refused = page.getByRole('dialog', { name: `${ID}-9.0.0.hpk can’t be installed` });
    await expect(refused).toBeVisible();
    await page.waitForTimeout(6_000);
    await expect(refused.getByRole('alert')).toContainText('needs Helix >=9.0.0');
    await expect(refused.getByRole('button', { name: 'Copy' })).toBeVisible();
    await refused.getByRole('button', { name: 'Close' }).click();
    await expect(refused).toHaveCount(0);

    // the server kept it, with the plugin's id and version from the package
    const list = page.getByRole('region', { name: 'Refused packages' });
    const newest = list.getByRole('listitem').first();
    await expect(newest).toContainText(`${ID} 9.0.0`);
    await expect(newest).toContainText('checked');
    await expect(newest).toContainText('needs Helix >=9.0.0');

    // and after a reload too
    await page.reload();
    await expect(page.getByRole('region', { name: 'Refused packages' }).getByRole('listitem').first()).toContainText(`${ID} 9.0.0`);

    await page.getByRole('region', { name: 'Refused packages' }).getByRole('button', { name: 'Clear list' }).click();
    await expect(page.getByText('The list of refused packages is cleared.')).toBeVisible();
    await expect(page.getByRole('region', { name: 'Refused packages' })).toHaveCount(0);
  });
});
