/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { expect, request as playwrightRequest, type APIRequestContext } from '@playwright/test';
import { csrfHeaders, Server } from '../../e2e/support';
import { ACCOUNTS, baseURL, password } from './accounts';

/*
 * The administrator's API, for setting up and cleaning up (CWBA-973). It builds on the console e2e's Server helpers
 * (e2e/support.ts) and adds what the suite needs on top: users with the run's own passwords.
 */

const API = '/pentaho/api';

/** A password as the console sends it, so that it doesn't show in logs (src/api/admin.ts). */
const encoded = (value: string) => `ENC:${Buffer.from(value).toString('base64')}`;

export class AdminApi {
  /** The console e2e's helpers: delete users and files, make folders, copy samples, list folders. */
  readonly server: Server;

  constructor(readonly request: APIRequestContext) {
    this.server = new Server(request);
  }

  /**
   * An API context signed in as the administrator with HTTP basic authentication. One request checks the password
   * first; a refused one stops the run, without a second try, as repeated refusals lock the account.
   */
  static async open(): Promise<AdminApi> {
    const request = await playwrightRequest.newContext({
      baseURL: baseURL(),
      httpCredentials: { username: ACCOUNTS.admin.user, password: password('admin'), send: 'always' },
    });
    const check = await request.get(`${API}/userroledao/users`, { headers: { Accept: 'application/json' } });
    if (!check.ok()) {
      await request.dispose();
      throw new Error(`The administrator's sign-in was refused (${check.status()}): check HELIX_USER/HELIX_PASSWORD. Not retrying.`);
    }
    return new AdminApi(request);
  }

  async write(method: 'put' | 'post' | 'delete', path: string, options: Parameters<APIRequestContext['put']>[1] = {}) {
    const target = path.startsWith('/pentaho/') ? path : `${API}${path}`;
    const headers = { ...(options.headers ?? {}), ...(await csrfHeaders(this.request, target)) };
    const response = await this.request[method](target, { ...options, headers });
    expect(response.ok(), `${method.toUpperCase()} ${path}: ${response.status()}`).toBe(true);
    return response;
  }

  /** Makes the user afresh (a left-over one from an interrupted run is removed first), with these roles. */
  async makeUser(user: string, userPassword: string, roles: string[]) {
    await this.server.deleteUser(user);
    await this.write('put', '/userroledao/createUser', { data: { userName: user, password: encoded(userPassword) } });
    if (roles.length > 0) {
      await this.write('put', `/userroledao/assignRoleToUser?userName=${encodeURIComponent(user)}&roleNames=${encodeURIComponent(roles.join('\t'))}`);
    }
  }

  async dispose() {
    await this.request.dispose();
  }
}
