/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { defineConfig } from '@playwright/test';

/*
 * The Helix e2e suite (epic CWBA-972, harness CWBA-973): browser and API tests of every feature against a fresh,
 * throwaway server, signed in as three accounts (administrator, a normal user, a user with no rights).
 * See e2e-suite/README.md. Locally:
 *
 *   e2e-suite/harness/server.sh up <pentaho-server-ce zip> <plugins folder>     (port 8960)
 *   HELIX_URL=http://localhost:8960 HELIX_PASSWORD=<the server's admin password> npm run e2e:suite
 *   e2e-suite/harness/server.sh down
 *
 * `npm run e2e:smoke` runs only the tests tagged @smoke (the pull request set). Tests run one at a time, in order, and
 * are never retried: a flaky test is fixed or quarantined with a bug, and repeated sign-ins could lock an account.
 */
export default defineConfig({
  testDir: './e2e-suite',
  globalSetup: './e2e-suite/global-setup.ts',
  globalTeardown: './e2e-suite/global-teardown.ts',
  outputDir: './e2e-suite/results',
  fullyParallel: false,
  workers: 1,
  retries: 0,
  timeout: 60_000,
  expect: { timeout: 15_000 },
  forbidOnly: !!process.env.CI,
  reporter: [
    ['list'],
    ['./e2e-suite/support/story-report.ts'],
    ['html', { open: 'never', outputFolder: './e2e-suite/report' }],
    ['junit', { outputFile: './e2e-suite/report/junit.xml' }],
  ],
  use: {
    baseURL: process.env.HELIX_URL ?? 'http://localhost:8960',
    channel: 'chrome',
    trace: 'retain-on-failure',
    screenshot: 'only-on-failure',
    acceptDownloads: true,
  },
  projects: [
    { name: 'sign-in', testMatch: /auth\.setup\.ts/ },
    { name: 'suite', testMatch: /specs\/.*\.spec\.ts/, dependencies: ['sign-in'] },
  ],
});
