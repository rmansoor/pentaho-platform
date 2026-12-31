/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { defineConfig } from '@playwright/test';

/*
 * CWBA-1030 (engine plugins, rule 11): Helix core with no engine plugin installed, run by .github/workflows/core-only.yml.
 * Three starts of one server (.github/ci-core-only.sh):
 *
 *   start A, engines installed:  CORE_ONLY_PHASE=seed npm run e2e:core-only       (e2e-suite/core-only/seed.setup.ts)
 *   start B, engines taken out:  npm run e2e:core-only                             (e2e-suite/core-only/*.spec.ts)
 *   start C, engines put back:   CORE_ONLY_PHASE=reinstall npm run e2e:core-only   (e2e-suite/core-only/reinstall.check.ts)
 *
 * Same accounts, sign-ins and rules as the suite (playwright.suite.config.ts): one worker, no retries.
 */
const seed = process.env.CORE_ONLY_PHASE === 'seed';
const reinstall = process.env.CORE_ONLY_PHASE === 'reinstall';

export default defineConfig({
  testDir: './e2e-suite',
  globalSetup: seed ? undefined : './e2e-suite/core-only/global-setup.ts',
  outputDir: './e2e-suite/results-core-only',
  fullyParallel: false,
  workers: 1,
  retries: 0,
  timeout: 60_000,
  expect: { timeout: 15_000 },
  forbidOnly: !!process.env.CI,
  reporter: [
    ['list'],
    ['html', { open: 'never', outputFolder: './e2e-suite/report-core-only' }],
    ['junit', { outputFile: './e2e-suite/report-core-only/junit.xml' }],
  ],
  use: {
    baseURL: process.env.HELIX_URL ?? 'http://localhost:8960',
    channel: 'chrome',
    trace: 'retain-on-failure',
    screenshot: 'only-on-failure',
  },
  projects: seed
    ? [{ name: 'seed', testMatch: /core-only\/seed\.setup\.ts/ }]
    : [
        { name: 'sign-in', testMatch: /auth\.setup\.ts/ },
        reinstall
          ? { name: 'reinstall', testMatch: /core-only\/reinstall\.check\.ts/, dependencies: ['sign-in'] }
          : { name: 'core-only', testMatch: /core-only\/.*\.spec\.ts/, dependencies: ['sign-in'] },
      ],
});
