/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { expect, type Page } from '@playwright/test';
import { join } from 'node:path';
import { csrfHeaders, openAdmin, test } from './support';

/*
 * CWBA-615 (live check 2026-12-31, group M2): a server trusts packages signed with the Helix release key and refuses
 * the others, with allow-unsigned off. Run against a new server from the public zip (its own trusted-keys.json, no
 * plugin-manager.properties), never one that sets allow-unsigned.
 *
 * HELIX_E2E_SIGNING_PACKAGES names a folder with four copies of the released connector-redshift-0.1.1.hpk (from
 * github.com/rmansoor/helix-connectors, release redshift/v0.1.1), each in a folder of its own and keeping its file name
 * (the server refuses a package named otherwise):
 *   good/      as released (signed by helix-plugin-signing-2026)
 *   unsigned/  SHA256SUMS.sig taken out                      -> UNSIGNED
 *   foreign/   SHA256SUMS.sig made with another P-256 key   -> SIGNATURE
 *   tampered/  a file changed after signing                  -> BAD_CHECKSUM
 * The test only checks each package (the dialog that opens after choosing it) and cancels: nothing is installed, and
 * the refusals it leaves in Refused packages are cleared again. Without the folder it skips.
 */

const PACKAGES = process.env.HELIX_E2E_SIGNING_PACKAGES;
const FILE = 'connector-redshift-0.1.1.hpk';
const API = '/pentaho/api/plugin-manager/v1';
const SHOTS = process.env.HELIX_E2E_SHOTS ?? 'test-results';

test.skip(!PACKAGES, 'needs HELIX_E2E_SIGNING_PACKAGES');

async function pending(page: Page): Promise<string[]> {
  const response = await page.request.get(`${API}/installed`, { headers: { Accept: 'application/json' } });
  expect(response.ok(), `GET installed: ${response.status()}`).toBe(true);
  return (((await response.json()) as { pending?: Array<{ id: string }> | null }).pending ?? []).map((c) => c.id);
}

async function choose(page: Page, variant: string) {
  await openAdmin(page, 'Installed plugins');
  await expect(page.getByRole('table', { name: 'Installed plugins' })).toBeVisible();
  await page.getByLabel('Plugin package (.hpk)').setInputFiles(join(PACKAGES!, variant, FILE));
}

test('the released package shows its signer in the install preview', { tag: ['@PM-02', '@CWBA-615'] }, async ({ page }) => {
  await choose(page, 'good');
  const dialog = page.getByRole('dialog', { name: /^(Install|Upgrade|Reinstall) Amazon Redshift connector\?$/ });
  await expect(dialog).toBeVisible();
  await expect(dialog).toContainText('helix-plugin-signing-2026');
  await expect(dialog).not.toContainText('Not signed');
  await page.screenshot({ path: `${SHOTS}/CWBA-615-signed-preview.png`, fullPage: true });
  await dialog.getByRole('button', { name: 'Cancel' }).click();
  await expect(dialog).toBeHidden();
  expect(await pending(page)).not.toContain('connector-redshift');
});

for (const [variant, reason] of [
  ['unsigned', /not signed|unsigned/i],
  ['foreign', /signature/i],
  ['tampered', /checksum|changed|SHA-256/i],
] as const) {
  test(`a ${variant} copy is refused`, { tag: ['@PM-04', '@CWBA-615'] }, async ({ page }) => {
    await choose(page, variant);
    const refused = page.getByRole('dialog', { name: `${FILE} can’t be installed` });
    await expect(refused).toBeVisible();
    await expect(refused.getByRole('alert')).toContainText(reason);
    await page.screenshot({ path: `${SHOTS}/CWBA-615-${variant}-refused.png`, fullPage: true });
    console.log(`${variant}: ${await refused.getByRole('alert').textContent()}`);
    await refused.getByRole('button', { name: 'Close' }).click();
    expect(await pending(page)).not.toContain('connector-redshift');
  });
}

test.afterAll(async ({ browser }) => {
  // clear the refusals this run left (the list holds only checked packages; clear it only if they are all ours)
  const context = await browser.newContext({ storageState: 'e2e/.auth/session.json' });
  const request = context.request;
  const list = await request.get(`${API}/installed`, { headers: { Accept: 'application/json' } });
  if (list.ok()) {
    const items = ((await list.json()) as { refusals?: Array<{ id?: string | null; file?: string | null }> | null }).refusals ?? [];
    if (items.length > 0 && items.every((r) => r.id === 'connector-redshift' || r.file === FILE)) {
      await request.delete(`${API}/refusals`, { headers: await csrfHeaders(request, `${API}/refusals`) });
    }
  }
  await context.close();
});
