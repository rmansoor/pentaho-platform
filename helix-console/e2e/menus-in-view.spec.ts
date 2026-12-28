/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { expect, test, type Locator, type Page } from '@playwright/test';

/*
 * CWBA-775, CWBA-776: menus open inside the window, whole, at 1024×768 and at desktop size. Read-only: menus are
 * opened and closed, nothing is chosen.
 */

const SIZES = [
  { width: 1024, height: 768 },
  { width: 1440, height: 900 },
];
const REPORTS = '/public/Retail/Reports';

/** Every item of the open menu lies inside the window, or the menu scrolls to it. */
async function expectWhollyInView(page: Page, menu: Locator) {
  const view = page.viewportSize()!;
  const box = (await menu.boundingBox())!;
  expect(box.y).toBeGreaterThanOrEqual(0);
  expect(box.x).toBeGreaterThanOrEqual(0);
  expect(box.y + box.height).toBeLessThanOrEqual(view.height);
  expect(box.x + box.width).toBeLessThanOrEqual(view.width);
  for (const item of await menu.getByRole('menuitem').all()) {
    await item.scrollIntoViewIfNeeded();
    // the topmost element at the item's centre is the item: nothing (a card's edge) covers it
    const hit = await item.evaluate((el) => {
      const r = el.getBoundingClientRect();
      const top = document.elementFromPoint(r.left + r.width / 2, r.top + r.height / 2);
      return !!top && (top === el || el.contains(top));
    });
    expect(hit, await item.textContent() ?? '').toBe(true);
  }
}

for (const size of SIZES) {
  test.describe(`at ${size.width}×${size.height}`, () => {
    test.use({ viewport: size });

    test('the account menu shows Sign out', { tag: ['@ACC-05'] }, async ({ page }) => {
      await page.goto('/pentaho/console/home');
      await page.getByRole('button', { name: /^Account/ }).first().click();
      const menu = page.getByRole('menu');
      await expect(menu.getByRole('menuitem', { name: 'Sign out' })).toBeVisible();
      await expectWhollyInView(page, menu);
      await page.keyboard.press('Escape');
    });

    // Rename (FIL-12) and Send to trash (FIL-13) were among the actions the cut-off menus hid.
    test('a file’s ⋯ menus are not cut off by the table', { tag: ['@FIL-12', '@FIL-13'] }, async ({ page }) => {
      await page.goto(`/pentaho/console/files?path=${encodeURIComponent(REPORTS)}`);
      const grid = page.getByRole('grid', { name: 'Files in Reports' });
      const rows = grid.getByRole('row');
      await expect(rows.nth(1)).toBeVisible();
      // the last row: the one whose menu ran past the table's card
      const last = rows.last();
      await last.getByRole('button', { name: /^Actions for / }).click();
      const menu = page.getByRole('menu');
      // its items depend on the file's permissions, which load as it opens
      await expect(menu.getByRole('menuitem').nth(3)).toBeVisible();
      await expectWhollyInView(page, menu);
      await page.keyboard.press('Escape');
      // and the toolbar's ⋯ menu for the selected file (14 actions)
      await last.click();
      await page.getByRole('button', { name: 'More actions' }).click();
      await expect(menu.getByRole('menuitem').nth(3)).toBeVisible();
      await expectWhollyInView(page, menu);
      await page.keyboard.press('Escape');
    });
  });
}
