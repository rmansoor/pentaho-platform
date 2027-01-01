/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import type { Permission, Permissions } from '../../api/bootstrap';
import type { PageId } from './admin-pages';

/**
 * CWBA-1231: what Administration's pages and cards need beyond opening Administration (Administer Security). One
 * table, read by the side list, the pages and the cards: to add or re-map a permission, edit only this file.
 *
 * A page or card whose permissions the user lacks stays listed with a lock; it says which permission is needed and
 * sends no request (the server would refuse it). The server still checks every request.
 */

/** Bootstrap permission → the permission's id, whose name (in the user's language) the Permissions page shows. */
export const PERMISSION_IDS: Partial<Record<Permission, string>> = {
  canRead: 'org.pentaho.repository.read',
  canCreate: 'org.pentaho.repository.create',
  canPublish: 'org.pentaho.security.publish',
  canAdminister: 'org.pentaho.security.administerSecurity',
  canSchedule: 'org.pentaho.scheduler.manage',
  canExecuteSchedules: 'org.pentaho.scheduler.execute',
  hasDataAccess: 'org.pentaho.platform.dataaccess.datasource.security.manage',
  canManagePlugins: 'org.pentaho.helix.plugins.manage',
  canManageBranding: 'org.pentaho.helix.branding.manage',
};

/** Pages that need more than Administer Security: the Plugin Manager's, and the connector drivers. */
export const PAGE_REQUIRES: Partial<Record<PageId, Permission[]>> = {
  plugins: ['canManagePlugins'],
  catalog: ['canManagePlugins'],
  drivers: ['canManagePlugins'],
  // CWBA-1489: Administration › Branding needs Manage Branding (CWBA-1482)
  branding: ['canManageBranding'],
};

/** Cards (on a page anyone in Administration opens) that need more: data-access reads them as a dataset manager. */
export const CARD_REQUIRES = {
  'api-connections': ['hasDataAccess', 'canCreate'],
  staging: ['hasDataAccess', 'canCreate'],
} satisfies Record<string, Permission[]>;

export type CardId = keyof typeof CARD_REQUIRES;

/**
 * The permissions in {@code needed} the user lacks. A permission the server doesn't send (an older server) counts as
 * granted, so nothing is locked that the server would allow.
 */
export function missingPermissions(permissions: Partial<Permissions> | undefined, needed: readonly Permission[] | undefined): Permission[] {
  if (!permissions || !needed) return [];
  return needed.filter((p) => permissions[p] === false);
}

export const missingForPage = (permissions: Partial<Permissions> | undefined, page: PageId) =>
  missingPermissions(permissions, PAGE_REQUIRES[page]);

export const missingForCard = (permissions: Partial<Permissions> | undefined, card: CardId) =>
  missingPermissions(permissions, CARD_REQUIRES[card]);
