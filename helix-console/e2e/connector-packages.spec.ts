/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { expect, type Page } from '@playwright/test';
import { readdirSync } from 'node:fs';
import { join } from 'node:path';
import { csrfHeaders, openAdmin, test } from './support';

/*
 * CWBA-1222: the DuckDB and Files connectors asked for Helix >=1.1.0-0, while every server build reports 1.0.0, so the
 * Plugin Manager refused them everywhere. Since helix-connectors #37 they ask for >=1.0.0-0 <2.0.0 like every connector.
 *
 * HELIX_E2E_CONNECTOR_PACKAGES names a folder with the signed release packages from github.com/rmansoor/helix-connectors
 * releases (for example files/v0.1.0: connector-files-0.1.0.hpk). The test only checks the package (the dialog that
 * opens after choosing it) and presses Cancel: nothing is staged, nothing is installed. Without the folder it skips.
 */

const PACKAGES = process.env.HELIX_E2E_CONNECTOR_PACKAGES;
const API = '/pentaho/api/plugin-manager/v1';

type Installed = { plugins?: Array<{ id: string; version?: string }> | null; pending?: Array<{ id: string }> | null };

async function installed(page: Page): Promise<Installed> {
  const response = await page.request.get(`${API}/installed`, { headers: { Accept: 'application/json' } });
  expect(response.ok(), `GET installed: ${response.status()}`).toBe(true);
  return (await response.json()) as Installed;
}

/** Cancels a change to this plugin left waiting by a run that was cut off. */
async function cancelLeftover(page: Page, id: string) {
  if (((await installed(page)).pending ?? []).some((c) => c.id === id)) {
    const cancelled = await page.request.delete(`${API}/pending/${id}`, { headers: await csrfHeaders(page.request, `${API}/pending/${id}`) });
    expect(cancelled.ok(), `DELETE pending: ${cancelled.status()}`).toBe(true);
  }
}

test.describe('Connector packages on a server that reports Helix 1.0 (CWBA-1222)', () => {
  test('the DuckDB connector is installed and running', { tag: ['@PM-07', '@CWBA-1222'] }, async ({ page }) => {
    const duckdb = ((await installed(page)).plugins ?? []).find((p) => p.id === 'connector-duckdb');
    test.skip(!duckdb, 'the DuckDB connector isn\'t installed on this server');
    await openAdmin(page, 'Installed plugins');
    const row = page.getByRole('table', { name: 'Installed plugins' }).getByRole('row').filter({ hasText: 'DuckDB connector' });
    await expect(row).toContainText('Running');
    await page.screenshot({ path: 'test-results/CWBA-1222-duckdb-running.png', fullPage: true });
  });

  // Files only: the DuckDB connector is installed here, so its package would be refused as "already installed" and
  // stay in the server's list of refused packages.
  for (const [id, name] of [['connector-files', 'Files in cloud storage connector']] as const) {
    test(`checking the signed ${id} release passes the Helix version check and stages nothing`, { tag: ['@PM-07', '@CWBA-1222'] }, async ({ page }) => {
      test.skip(!PACKAGES, 'needs HELIX_E2E_CONNECTOR_PACKAGES');
      const file = readdirSync(PACKAGES!).filter((f) => f.startsWith(`${id}-`) && f.endsWith('.hpk')).sort().pop();
      test.skip(!file, `no ${id}-*.hpk in HELIX_E2E_CONNECTOR_PACKAGES`);
      await cancelLeftover(page, id);
      const before = ((await installed(page)).plugins ?? []).find((p) => p.id === id)?.version;

      await openAdmin(page, 'Installed plugins');
      await page.getByLabel('Plugin package (.hpk)').setInputFiles(join(PACKAGES!, file!));
      // never the refusal dialog with "needs Helix >=1.1.0-0"
      const refused = page.getByRole('dialog', { name: `${file} can’t be installed` });
      const offered = page.getByRole('dialog', { name: new RegExp(`^(Install|Upgrade|Reinstall|Replace) ${name}`) });
      await expect(refused.or(offered)).toBeVisible();
      if (await refused.isVisible()) {
        const reason = (await refused.getByRole('alert').textContent()) ?? '';
        await page.screenshot({ path: `test-results/CWBA-1222-${id}-refused.png`, fullPage: true });
        // the only acceptable refusal is "this version is already installed / older", never the Helix version
        expect(reason).not.toMatch(/needs Helix/);
        await refused.getByRole('button', { name: 'Close' }).click();
      } else {
        await expect(offered).toContainText('helix-plugin-signing');
        await expect(offered).not.toContainText('needs Helix');
        await page.screenshot({ path: `test-results/CWBA-1222-${id}-check.png`, fullPage: true });
        await offered.getByRole('button', { name: 'Cancel' }).click();
        await expect(offered).toBeHidden();
      }
      const after = await installed(page);
      expect((after.pending ?? []).some((c) => c.id === id), 'nothing staged').toBe(false);
      expect((after.plugins ?? []).find((p) => p.id === id)?.version).toBe(before);
    });
  }
});
