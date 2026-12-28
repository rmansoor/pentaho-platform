/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { randomBytes } from 'node:crypto';

/*
 * The accounts the suite signs in with (CWBA-973). The administrator is the server's own; the other two are made by
 * global-setup.ts for the run, with passwords made up for the run. The passwords live only in this process's
 * environment (inherited by the test workers), never in a file.
 */

export type Role = 'admin' | 'analyst' | 'norights';

export interface Account {
  role: Role;
  user: string;
  /** The server roles the account gets; the administrator keeps its own. */
  roles: string[];
  /** Where the browser session of the account is kept for the run (deleted by global-teardown.ts). */
  storageState: string;
}

export const AUTH_DIR = 'e2e-suite/.auth';

export const ACCOUNTS: Record<Role, Account> = {
  admin: { role: 'admin', user: process.env.HELIX_USER ?? 'admin', roles: [], storageState: `${AUTH_DIR}/admin.json` },
  // a normal user: can create and run content, no administration
  analyst: { role: 'analyst', user: 'e2e-analyst', roles: ['Power User'], storageState: `${AUTH_DIR}/analyst.json` },
  // signed in, nothing else: only the Authenticated role every user has
  norights: { role: 'norights', user: 'e2e-norights', roles: [], storageState: `${AUTH_DIR}/norights.json` },
};

const ENV: Record<Role, string> = { admin: 'HELIX_PASSWORD', analyst: 'E2E_ANALYST_PASSWORD', norights: 'E2E_NORIGHTS_PASSWORD' };

export function password(role: Role): string {
  const value = process.env[ENV[role]];
  if (!value) throw new Error(`No password for ${role}: set ${ENV[role]}${role === 'admin' ? '' : ' (global-setup.ts makes it)'}.`);
  return value;
}

/** A new password for the run's test users, set in the environment the test workers inherit. */
export function makePasswords() {
  for (const role of ['analyst', 'norights'] as const) {
    process.env[ENV[role]] = `E2e-${randomBytes(12).toString('base64url')}-1`;
  }
}

export const baseURL = () => process.env.HELIX_URL ?? 'http://localhost:8960';

/** The folder the suite seeds for its tests; removed at the end of the run. */
export const SEED_FOLDER = '/public/e2e-suite';
