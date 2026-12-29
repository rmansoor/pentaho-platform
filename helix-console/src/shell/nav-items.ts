/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import type { LucideIcon } from 'lucide-react';
import type { MessageKey } from '../i18n';
import type { Permission, Session } from '../api/bootstrap';
import { CalendarClock, Database, FolderClosed, House, Settings, Table2 } from 'lucide-react';

export interface NavItem {
  to: '/home' | '/files' | '/schedules' | '/datasets' | '/connections' | '/admin';
  /** Message key of the label; call t() at render time. */
  label: MessageKey;
  icon: LucideIcon;
  /** The permission the area needs; areas without one are for every signed-in user. */
  requires?: Permission;
}

/**
 * The console's areas, in rail order (Helix Console Rebuild, "Navigation"), each with the
 * permission it needs from the bootstrap (SHL-01). A Business Analyst sees Home and Files.
 */
export const NAV_ITEMS: readonly NavItem[] = [
  { to: '/home', label: 'shell.nav.home', icon: House },
  { to: '/files', label: 'shell.nav.files', icon: FolderClosed },
  { to: '/schedules', label: 'shell.nav.schedules', icon: CalendarClock, requires: 'canSchedule' },
  { to: '/datasets', label: 'shell.nav.datasets', icon: Table2, requires: 'hasDataAccess' },
  { to: '/connections', label: 'shell.nav.datasources', icon: Database, requires: 'hasDataAccess' },
  { to: '/admin', label: 'shell.nav.admin', icon: Settings, requires: 'canAdminister' },
];

/**
 * The areas this user may open. While the session is unknown (loading, or signed out) every area
 * shows, so the rail doesn't jump; the server refuses what the user may not do either way.
 */
export function visibleNavItems(session: Session | undefined): readonly NavItem[] {
  if (!session) return NAV_ITEMS;
  return NAV_ITEMS.filter((n) => !n.requires || session.permissions[n.requires]);
}
