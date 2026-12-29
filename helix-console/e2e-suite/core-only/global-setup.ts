/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { mkdirSync } from 'node:fs';
import { ACCOUNTS, makePasswords, password } from '../support/accounts';
import { AdminApi } from '../support/admin-api';

/*
 * CWBA-1030, start B: the suite's two test users with passwords made up for this run. Unlike the suite's own setup it
 * copies no sample report: the content is what start A left (seed.setup.ts). The server is thrown away after the job.
 */
export default async function globalSetup() {
  makePasswords();
  mkdirSync(ACCOUNTS.admin.storageState.replace(/\/[^/]+$/, ''), { recursive: true });
  const admin = await AdminApi.open();
  try {
    for (const account of [ACCOUNTS.analyst, ACCOUNTS.norights]) {
      await admin.makeUser(account.user, password(account.role), account.roles);
    }
  } finally {
    await admin.dispose();
  }
}
