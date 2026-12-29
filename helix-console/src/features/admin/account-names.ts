/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

// CWBA-951: the names a new local user or role may have, as the server checks them (AccountNames). Existing users and
// roles, and names from LDAP or single sign-on, are not checked.

const MAX = 100;
const USER = /^[\p{L}\p{N}][\p{L}\p{M}\p{N}._@+-]*$/u;
const ROLE = /^[\p{L}\p{N}](?:[\p{L}\p{M}\p{N}._@()-]| (?! ))*$/u;

/** True when a new local user may have this name (already trimmed). */
export function isValidUserName(name: string): boolean {
  return name.length <= MAX && USER.test(name);
}

/** True when a new role may have this name (already trimmed). */
export function isValidRoleName(name: string): boolean {
  return name.length <= MAX && ROLE.test(name) && !name.endsWith(' ');
}
