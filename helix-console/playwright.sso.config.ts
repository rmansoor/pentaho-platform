import { defineConfig } from '@playwright/test';

/*
 * Live single sign-on checks (CWBA-292) against a running server with the Helix SSO plugin and the
 * test Keycloak (helix-sso-plugin/src/test/keycloak/keycloak.sh). Not part of `npm test` or CI.
 *
 *   HELIX_URL=http://localhost:8080 HELIX_ADMIN_USER=admin HELIX_ADMIN_PASSWORD=... npm run e2e:sso
 *
 * Each test signs in in its own browser context. Tests run one at a time, in order, with no retries:
 * a refused password sign-in counts towards the server's lock-out.
 */
export default defineConfig({
  testDir: './e2e-sso',
  fullyParallel: false,
  workers: 1,
  retries: 0,
  timeout: 60_000,
  reporter: [['list']],
  use: {
    baseURL: process.env.HELIX_URL ?? 'http://localhost:8080',
    channel: 'chrome',
    trace: 'retain-on-failure',
  },
});
