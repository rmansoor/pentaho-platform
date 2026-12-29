/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { mkdirSync } from 'node:fs';
import { REPORT } from '../e2e/support';
import { ACCOUNTS, makePasswords, password, SEED_FOLDER } from './support/accounts';
import { AdminApi } from './support/admin-api';

/*
 * Seeds the server for the run (CWBA-973): the test users with passwords made up for this run, and a folder with one
 * sample report. global-teardown.ts removes all of it. The browser sign-ins are in auth.setup.ts, a project of their
 * own, so that they have traces like any test.
 */
export default async function globalSetup() {
  makePasswords();
  mkdirSync(ACCOUNTS.admin.storageState.replace(/\/[^/]+$/, ''), { recursive: true });
  const admin = await AdminApi.open();
  try {
    for (const account of [ACCOUNTS.analyst, ACCOUNTS.norights]) {
      await admin.makeUser(account.user, password(account.role), account.roles);
    }
    await admin.server.deleteFile(SEED_FOLDER);
    await admin.server.createFolder(SEED_FOLDER);
    await admin.server.copyInto(SEED_FOLDER, `${REPORT.folder}/${REPORT.file}`);
  } finally {
    await admin.dispose();
  }
}
