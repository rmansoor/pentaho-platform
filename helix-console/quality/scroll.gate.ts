/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { expect, test } from '@playwright/test';

/*
 * Scrolling budget (CWBA-705): a 10,000-item folder, every page loaded, scrolls without dropping frames.
 * The sample build makes the folder when localStorage says so (src/main.tsx). Sorting by size loads every
 * page, as it would on a server. Then the page scrolls 120 px a frame, three times for three seconds, and the
 * gaps between frames are measured.
 */
const FILES = 10_000;
/** A frame every 16.7 ms is 60 frames a second; 25 ms leaves room for a busy CI runner, not for a dropped frame. */
const P95_MS = 25;
/** A gap this long is a visible stall. */
const STALL_MS = 50;

test('scrolling a 10,000-item folder', async ({ page }) => {
  // Fifty pages of 200 at the sample data's 250 ms each, before any scrolling.
  test.setTimeout(120_000);
  await page.addInitScript((n) => localStorage.setItem('helix.sample.largeFolder', String(n)), FILES);
  // Not openScreen: its fixed clock would distort the frame times measured here.
  await page.goto(`/pentaho/console/files?path=${encodeURIComponent('/public/Ten thousand')}`);
  await expect(page.getByRole('grid', { name: 'Files in Ten thousand' })).toBeVisible();

  await page.getByRole('columnheader', { name: 'Size' }).getByRole('button').click();
  const grid = page.getByRole('grid', { name: 'Files in Ten thousand' });
  await expect(grid).toHaveAttribute('aria-rowcount', String(FILES + 1), { timeout: 100_000 });

  // Only the rows in view are drawn, whatever the folder's size.
  expect(await grid.getByRole('row').count()).toBeLessThan(150);

  // Three passes of three seconds, each further down. A shared CI runner sometimes stalls for reasons of its own,
  // which only ever adds delay: the budget is met if one pass meets it. Drawing too much fails every pass.
  const passes = [];
  for (let i = 0; i < 3; i++) {
    passes.push(
      await page.evaluate(async (stallMs) => {
        const scroller = document.querySelector<HTMLElement>('main')!;
        const gaps: number[] = [];
        let last = performance.now();
        const end = last + 3000;
        await new Promise<void>((done) => {
          const step = (t: number) => {
            gaps.push(t - last);
            last = t;
            scroller.scrollTop += 120;
            if (t < end) requestAnimationFrame(step);
            else done();
          };
          requestAnimationFrame(step);
        });
        gaps.shift();
        const sorted = [...gaps].sort((a, b) => a - b);
        return { frames: gaps.length, p95: sorted[Math.floor(sorted.length * 0.95)]!, stalls: gaps.filter((g) => g > stallMs).length, top: scroller.scrollTop };
      }, STALL_MS),
    );
    const r = passes.at(-1)!;
    console.log(`scroll pass ${i + 1}: ${r.frames} frames, p95 ${r.p95.toFixed(1)} ms, ${r.stalls} over ${STALL_MS} ms, at ${r.top} px`);
  }

  // It really scrolled: about 180 frames of 120 px a pass.
  expect(passes.at(-1)!.top).toBeGreaterThan(45_000);
  // The rows at the new position are drawn, and still only those.
  await expect(grid.getByRole('row').nth(1)).not.toHaveAttribute('aria-rowindex', '2');
  expect(await grid.getByRole('row').count()).toBeLessThan(150);
  const best = passes.reduce((a, b) => (b.stalls < a.stalls || (b.stalls === a.stalls && b.p95 < a.p95) ? b : a));
  expect(best.p95, 'frame gap at the 95th percentile in the best pass, ms').toBeLessThanOrEqual(P95_MS);
  expect(best.stalls, `frames more than ${STALL_MS} ms apart in the best pass`).toBe(0);
});
