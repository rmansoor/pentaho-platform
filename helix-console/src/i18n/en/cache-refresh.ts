/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

/** The texts for clearing server caches. The command palette uses them too, so they are in the first download. */
export const refresh = {
  title: 'Refresh caches',
  intro: 'Makes the server read again what it keeps in memory, after a change made outside the console: a settings file, a data model or an analysis schema edited on disk.',
  all: 'Refresh all',
  refreshingAll: 'Refreshing…',
  button: 'Refresh',
  refreshing: 'Refreshing…',
  one: 'Refresh {name}',
  done: '{name} refreshed',
  allDone: '{count, plural, one {# cache} other {All # caches}} refreshed',
  failed: "{name} couldn't be refreshed: {message}",
  lastRefreshed: 'Last refreshed {when}',
  caches: {
    systemSettings: { label: 'System settings', hint: 'Reads the files in pentaho-solutions/system again.' },
    metadata: { label: 'Reporting metadata', hint: 'Reloads the metadata models that reports and data sources use.' },
    globalActions: { label: 'Global variables', hint: 'Runs the global actions again, so session and global variables are current.' },
    mondrianSchemaCache: { label: 'Analysis schema cache', hint: 'Mondrian: reloads every analysis schema and drops its cached results.' },
    reportingDataCache: { label: 'Reporting data cache', hint: 'Drops the query results reports keep, so the next run reads the database.' },
    authorizationDecisionCache: { label: 'Authorization cache', hint: 'Forgets the permission decisions the server remembers, so changed roles and permissions apply at once.' },
  },
};
