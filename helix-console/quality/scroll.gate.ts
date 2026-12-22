import { expect, test } from '@playwright/test';

/*
 * Scrolling budget (CWBA-705): a 10,000-item folder, every page loaded, scrolls without dropping frames.
 * The sample build makes the folder when localStorage says so (src/main.tsx). Sorting by size loads every
 * page, as it would on a server. Then the page scrolls 120 px a frame for three seconds and the gaps
 * between frames are measured.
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

  const result = await page.evaluate(async (stallMs) => {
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
  }, STALL_MS);
  console.log(`scroll: ${result.frames} frames, p95 ${result.p95.toFixed(1)} ms, ${result.stalls} over ${STALL_MS} ms, scrolled ${result.top} px`);

  // It really scrolled: about 180 frames of 120 px, past the first 400 rows.
  expect(result.top).toBeGreaterThan(15_000);
  // The rows at the new position are drawn.
  await expect(grid.getByRole('row').nth(1)).not.toHaveAttribute('aria-rowindex', '2');
  expect(result.p95, 'frame gap at the 95th percentile, ms').toBeLessThanOrEqual(P95_MS);
  expect(result.stalls, `frames more than ${STALL_MS} ms apart`).toBe(0);
});
