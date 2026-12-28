/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { getText } from '../api/http';

/** The user's Pentaho locale ("de_DE"), or null when the server can't say. Same source as the console's. */
export async function fetchServerLocale(): Promise<string | null> {
  try {
    return (await getText('/pentaho/api/system/locale', undefined, 'text/plain')).trim() || null;
  } catch {
    return null;
  }
}
