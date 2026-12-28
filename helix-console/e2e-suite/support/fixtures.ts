/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { test as base, type APIRequestContext, type Page, type PlaywrightTestOptions, type PlaywrightWorkerArgs } from '@playwright/test';
import { csrfHeaders } from '../../e2e/support';
import { ACCOUNTS, type Role } from './accounts';
import { AdminApi } from './admin-api';

/*
 * The suite's fixtures (CWBA-973). Every role has a signed-in page and an API context of its own, from the sessions
 * auth.setup.ts kept; `admin` is the administrator's API for preparing and cleaning up.
 *
 *   test('a normal user cannot open Users', async ({ userPage, noRightsApi }) => { ... })
 */

/** An API context of a signed-in role, with a helper for writes that need the session's CSRF token (CWBA-746). */
export interface RoleApi {
  request: APIRequestContext;
  /** Sends a write with the CSRF header the server wants for session writes; does not check the answer. */
  write: (method: 'put' | 'post' | 'delete', path: string, options?: Parameters<APIRequestContext['put']>[1]) => ReturnType<APIRequestContext['put']>;
}

interface Fixtures {
  admin: AdminApi;
  adminPage: Page;
  userPage: Page;
  noRightsPage: Page;
  adminApi: RoleApi;
  userApi: RoleApi;
  noRightsApi: RoleApi;
}

const pageFor = (role: Role) =>
  async ({ browser }: PlaywrightWorkerArgs, use: (page: Page) => Promise<void>) => {
    const context = await browser.newContext({ storageState: ACCOUNTS[role].storageState });
    await use(await context.newPage());
    await context.close();
  };

const apiFor = (role: Role) =>
  async ({ playwright, baseURL }: PlaywrightWorkerArgs & PlaywrightTestOptions, use: (api: RoleApi) => Promise<void>) => {
    const request = await playwright.request.newContext({ baseURL, storageState: ACCOUNTS[role].storageState });
    await use({
      request,
      write: async (method, path, options = {}) =>
        request[method](path, { ...options, headers: { ...(options.headers ?? {}), ...(await csrfHeaders(request, path)) } }),
    });
    await request.dispose();
  };

export const test = base.extend<Fixtures>({
  admin: async ({}, use) => {
    const admin = await AdminApi.open();
    await use(admin);
    await admin.dispose();
  },
  adminPage: pageFor('admin'),
  userPage: pageFor('analyst'),
  noRightsPage: pageFor('norights'),
  adminApi: apiFor('admin'),
  userApi: apiFor('analyst'),
  noRightsApi: apiFor('norights'),
});

export { expect } from '@playwright/test';
export { ACCOUNTS } from './accounts';
