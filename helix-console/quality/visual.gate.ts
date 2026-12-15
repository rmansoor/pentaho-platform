import { expect, test } from '@playwright/test';
import { openScreen, THEMES } from './open-screen';
import { SCREENS } from './screens';

/*
 * Visual gate (CWBA-11): every screen, light and dark, against quality/snapshots. Text renders
 * differently on every system, so this runs only in CI's pinned Playwright image (see README.md).
 */
for (const theme of THEMES) {
  for (const screen of SCREENS) {
    test(`${screen.name}, ${theme}`, async ({ page }) => {
      await openScreen(page, screen, theme);
      await expect(page).toHaveScreenshot(`${screen.name}-${theme}.png`, { fullPage: true });
    });
  }
}
