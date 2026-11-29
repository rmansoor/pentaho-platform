import { defineConfig } from '@playwright/test';

/*
 * Live checks against a running Pentaho server with the console installed at /pentaho/console/.
 * Not part of `npm test` or CI: they need a server and an account.
 *
 *   HELIX_URL=http://localhost:8090 HELIX_USER=admin HELIX_PASSWORD=... npm run e2e
 *
 * The sign-in happens once (e2e/sign-in.setup.ts) and is never retried: repeated failed sign-ins
 * lock the account. Tests run one at a time, in order, with no retries.
 */
export default defineConfig({
  testDir: './e2e',
  fullyParallel: false,
  workers: 1,
  retries: 0,
  timeout: 60_000,
  reporter: [['list']],
  use: {
    baseURL: process.env.HELIX_URL ?? 'http://localhost:8090',
    channel: 'chrome',
    trace: 'retain-on-failure',
    acceptDownloads: true,
  },
  projects: [
    { name: 'sign-in', testMatch: /sign-in\.setup\.ts/ },
    { name: 'console', testMatch: /.*\.spec\.ts/, dependencies: ['sign-in'], use: { storageState: 'e2e/.auth/session.json' } },
  ],
});
