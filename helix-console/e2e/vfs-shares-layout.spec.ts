/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { expect, test, type Page } from '@playwright/test';
import { adminPage } from './support';
import { datasets as de } from '../src/i18n/de/datasets';
import { datasets as en } from '../src/i18n/en/datasets';
import { datasets as es } from '../src/i18n/es/datasets';
import { datasets as fr } from '../src/i18n/fr/datasets';
import { datasets as zh } from '../src/i18n/zh-CN/datasets';
import { admin as deAdmin } from '../src/i18n/de/admin';
import { admin as enAdmin } from '../src/i18n/en/admin';
import { admin as esAdmin } from '../src/i18n/es/admin';
import { admin as frAdmin } from '../src/i18n/fr/admin';
import { admin as zhAdmin } from '../src/i18n/zh-CN/admin';

/*
 * CWBA-753: in the VFS connection dialog, each share is one line: its name, then Read, Write and Scheduled output in
 * aligned columns under a header. Checked at the dialog's real width in each language (VFS_LAYOUT_LANGS, default
 * en; German is the longest). Nothing is saved: the dialog is cancelled. Screenshots go to test-results/.
 */
const LANGS: Record<string, [typeof en, typeof enAdmin]> = {
  en_US: [en, enAdmin], de_DE: [de as typeof en, deAdmin as typeof enAdmin], es_ES: [es as typeof en, esAdmin as typeof enAdmin],
  fr_FR: [fr as typeof en, frAdmin as typeof enAdmin], zh_CN: [zh as typeof en, zhAdmin as typeof enAdmin],
};
const wanted = (process.env.VFS_LAYOUT_LANGS ?? 'en_US').split(',');

async function setLocale(page: Page, locale: string) {
  const url = new URL('/pentaho/api/system/locale', page.url() === 'about:blank' ? 'http://x' : page.url());
  const token = await page.request.get(`/pentaho/api/csrf/token?url=${encodeURIComponent(url.pathname)}`);
  const h = token.headers();
  const r = await page.request.post('/pentaho/api/system/locale', {
    data: locale,
    headers: { 'Content-Type': 'text/plain', ...(h['x-csrf-header'] ? { [h['x-csrf-header']]: h['x-csrf-token']! } : {}) },
  });
  expect(r.ok(), `locale ${locale}`).toBeTruthy();
}

for (const locale of wanted) {
  // @CON-05: what each role or user a VFS connection is shared with may do (CWBA-392, layout CWBA-753).
  test(`VFS shares: one line each, columns aligned (${locale})`, { tag: ['@CON-05'] }, async ({ page }, info) => {
    const [t, a] = LANGS[locale]!;
    await setLocale(page, locale);
    try {
      await page.goto('/pentaho/console/admin');
      // CWBA-786: the VFS connections card is on the Connections page
      await adminPage(page, a.pages.connections, a.pages.nav).click();
      await page.getByRole('button', { name: t.vfs.add }).click();
      const dialog = page.getByRole('dialog');
      await expect(dialog).toBeVisible();
      for (const role of ['Business Analyst', 'Report Author']) {
        await dialog.getByRole('combobox', { name: t.vfs.roles, exact: true }).fill(role.split(' ')[0]!);
        await dialog.getByRole('option', { name: role }).click();
      }
      await dialog.getByRole('combobox', { name: t.vfs.users, exact: true }).fill('admin');
      await dialog.getByRole('option', { name: 'admin', exact: true }).click();

      // Close the users' suggestions, so the screenshot shows the shares alone.
      await dialog.getByText(t.vfs.sharesHint).click();
      const table = dialog.getByRole('table');
      await table.scrollIntoViewIfNeeded();
      const rows = table.locator('tbody tr');
      await expect(rows).toHaveCount(3);
      for (let i = 0; i < 3; i++) {
        const row = rows.nth(i);
        const name = (await row.locator('th').boundingBox())!;
        const boxes = await row.getByRole('checkbox').evaluateAll((cs) => cs.map((c) => c.getBoundingClientRect().top));
        expect(boxes).toHaveLength(3);
        // On the name's line: each checkbox's top within the name cell's height.
        for (const top of boxes) {
          expect(top).toBeGreaterThanOrEqual(name.y - 2);
          expect(top).toBeLessThan(name.y + name.height);
        }
        expect(name.height, 'a single line').toBeLessThan(40);
      }
      // The columns line up with their headers.
      const heads = await table.locator('thead th').evaluateAll((hs) => hs.slice(1).map((h) => h.getBoundingClientRect()));
      const first = await rows.first().getByRole('checkbox').evaluateAll((cs) => cs.map((c) => c.getBoundingClientRect()));
      first.forEach((c, i) => expect(Math.abs(c.left + c.width / 2 - (heads[i]!.left + heads[i]!.width / 2))).toBeLessThan(2));
      await dialog.screenshot({ path: info.outputPath(`vfs-shares-${locale}.png`) });
      await page.keyboard.press('Escape');
    } finally {
      await setLocale(page, 'en_US');
    }
  });
}
