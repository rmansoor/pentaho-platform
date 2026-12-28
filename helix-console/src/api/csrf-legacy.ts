/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

/*
 * Plugin editors that can't send the CSRF token (CWBA-746). While the server checks state-changing requests
 * (Session.csrfEnforced), the console hides their New entries and their Edit action, since they couldn't load or
 * save. Viewing their files keeps working. An administrator who needs one can add its save path to
 * csrf-exempt-paths in system.properties; the console then still hides it, until the plugin sends the token.
 */

/** CDE (pentaho-cdf-dd): its editor loads and saves through syncronizeDashboard without the token. */
const NEW_URLS = [/\/api\/repos\/wcdf\/new(?:[/?#]|$)/];
const EDIT_EXTENSIONS = new Set(['wcdf']);

/** Whether a plugin's New entry (its same-origin URL) opens an editor that can't send the token. */
export const newItemCantSendCsrf = (url: string) => NEW_URLS.some((re) => re.test(url));

/** The editor map without the editors that can't send the token. */
export function withoutCsrfLegacyEditors<T>(editors: Record<string, T>): Record<string, T> {
  return Object.fromEntries(Object.entries(editors).filter(([ext]) => !EDIT_EXTENSIONS.has(ext.toLowerCase())));
}
