/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { defineConfig } from '@playwright/test';

/*
 * The browser gates CI runs (quality/README.md). They need no server: `npm run build:sample` builds
 * the console with its sample data, and `vite preview` serves it.
 *
 * No retries: a gate that only passes the second time is broken, and should say so.
 */
const port = Number(process.env.GATES_PORT ?? 4391);

export default defineConfig({
  testDir: './quality',
  testMatch: '**/*.gate.ts',
  // The snapshots are only right in the image CI uses; VISUAL=1 runs them there (the visual job).
  testIgnore: process.env.VISUAL ? [] : '**/visual.gate.ts',
  snapshotPathTemplate: '{testDir}/snapshots/{arg}{ext}',
  // No pixel may differ beyond the colour tolerance (0.2), which absorbs anti-aliasing.
  expect: { toHaveScreenshot: { maxDiffPixels: 0 } },
  fullyParallel: true,
  forbidOnly: !!process.env.CI,
  retries: 0,
  timeout: 30_000,
  reporter: process.env.CI ? [['list'], ['github']] : [['list']],
  use: {
    baseURL: `http://localhost:${port}`,
    // CI uses the browser that comes with Playwright; a developer's machine its own Chrome.
    ...(process.env.CI ? {} : { channel: 'chrome' }),
    viewport: { width: 1280, height: 800 },
    locale: 'en-US',
    timezoneId: 'America/New_York',
    trace: 'retain-on-failure',
  },
  webServer: {
    command: `npx vite preview --outDir dist-sample --port ${port} --strictPort`,
    url: `http://localhost:${port}/pentaho/console/`,
    reuseExistingServer: false,
  },
});
