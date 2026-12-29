/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { defineConfig } from '@playwright/test';

/*
 * CWBA-51: report export golden files (quality/golden/README.md). Renders sample reports on a real server in every
 * format the server offers and compares them with the goldens in quality/golden/expected.
 *
 *   GOLDEN_URL=http://localhost:8080 GOLDEN_SERVER_HOME=<…>/pentaho-server npm run golden
 *
 * The goldens are made only by the report-goldens workflow (GOLDEN_CI=1), on its pinned image: pictures and page
 * breaks depend on fonts and the system. A local run compares; it can't rewrite them (golden.golden.ts refuses).
 */
export default defineConfig({
  testDir: './quality/golden',
  testMatch: '*.golden.ts',
  fullyParallel: true,
  workers: 2,
  retries: 0,
  timeout: 180_000,
  // Nothing is written unless asked (--update-snapshots, which only the workflow's update may use): a missing golden
  // fails, it isn't quietly made.
  updateSnapshots: 'none',
  // one golden per report, format and part; no platform suffix: there is one platform, the workflow's
  snapshotPathTemplate: '{testDir}/expected/{arg}{ext}',
  expect: { toMatchSnapshot: { maxDiffPixelRatio: 0.002, threshold: 0.2 } },
  reporter: process.env.CI ? [['list'], ['github']] : [['list']],
  use: {
    baseURL: process.env.GOLDEN_URL ?? 'http://localhost:8080',
    // Pentaho answers an unauthenticated request with its login page, not a 401 challenge: send the credentials up front.
    extraHTTPHeaders: {
      Authorization: `Basic ${Buffer.from(`${process.env.GOLDEN_USER ?? 'admin'}:${process.env.GOLDEN_PASSWORD ?? 'password'}`).toString('base64')}`,
    },
    ...(process.env.CI ? {} : { channel: 'chrome' }),
    locale: 'en-US',
    timezoneId: 'UTC',
    viewport: { width: 1200, height: 900 },
  },
});
