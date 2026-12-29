/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import type { Permissions } from '../api/bootstrap';

/**
 * Whether the user has every permission a plugin's New item says it needs (CWBA-777). A name this console doesn't
 * know is left out of the check: the plugin still checks on its own page.
 */
export function hasRequired(p: Permissions, requires: string[] | undefined): boolean {
  return (requires ?? []).every((name) => !(name in p) || p[name as keyof Permissions]);
}
