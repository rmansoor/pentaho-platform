import { defineConfig } from '@playwright/test';

/*
 * Live single sign-on checks (CWBA-292) against a running server with the Helix SSO plugin and the
 * test Keycloak (helix-sso-plugin/src/test/keycloak/keycloak.sh). Not part of `npm test` or CI.
 * The plugin ships with no identity provider: e2e-sso/configure.ts adds the test Keycloak through the
 * settings API before the checks (unless the server has it already) and removes it afterwards.
 *
 *   HELIX_URL=http://localhost:8080 HELIX_ADMIN_USER=admin HELIX_ADMIN_PASSWORD=... npm run e2e:sso
 *
 * Each test signs in in its own browser context. Tests run one at a time, in order, with no retries:
 * a refused password sign-in counts towards the server's lock-out.
 */
export default defineConfig({
  testDir: './e2e-sso',
  globalSetup: './e2e-sso/configure.ts',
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
