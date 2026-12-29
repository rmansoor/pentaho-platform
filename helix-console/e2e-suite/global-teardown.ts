/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { rmSync } from 'node:fs';
import { ACCOUNTS, AUTH_DIR, SEED_FOLDER } from './support/accounts';
import { AdminApi } from './support/admin-api';

/** Removes what global-setup.ts and the sign-ins made: the test users, their home folders, the seed folder, the sessions. */
export default async function globalTeardown() {
  try {
    const admin = await AdminApi.open();
    try {
      for (const account of [ACCOUNTS.analyst, ACCOUNTS.norights]) await admin.server.deleteUser(account.user);
      await admin.server.deleteFile(SEED_FOLDER);
    } finally {
      await admin.dispose();
    }
  } finally {
    rmSync(AUTH_DIR, { recursive: true, force: true });
  }
}
