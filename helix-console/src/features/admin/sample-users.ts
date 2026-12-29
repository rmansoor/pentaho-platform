/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import type { AdminSource } from '../../api/admin';

/**
 * Sample users (CWBA-525). A server ships with no sample user: an administrator makes them here, with passwords of their
 * own, so no password is ever published. Each user stands for one way people use the samples.
 */
export type SampleName = 'power' | 'analyst' | 'author' | 'viewer' | 'regional';

export interface SampleUser {
  /** Also the key of the message that says what the user is for (`admin.samples.who.<name>`). */
  name: SampleName;
  /** Roles the server already has; the sample role is made on demand. */
  roles: string[];
}

/** The role of the user for the row security sample: a role that sees only part of the data. */
export const SAMPLE_ROLE = 'Regional Analyst';
/**
 * Roles the example models restrict data by (CWBA-700): Meridian Regions and Meridian Secure in the sample data, as
 * chapter 4 of the Studio Models guide makes them. They carry no permissions: what their members may do comes from
 * their other roles; these only decide which rows and members they see.
 */
export const DATA_ROLES = ['Regional Manager West', 'Regional Manager Midwest', 'Finance'] as const;
/** Every role the sample users bring, made on demand and removed with them. */
export const SAMPLE_ROLES: readonly string[] = [SAMPLE_ROLE, ...DATA_ROLES];
/** The role whose permissions {@link SAMPLE_ROLE} starts with. */
export const SAMPLE_ROLE_LIKE = 'Business Analyst';

export const SAMPLE_USERS: readonly SampleUser[] = [
  { name: 'power', roles: ['Power User', 'Regional Manager West'] },
  { name: 'analyst', roles: ['Business Analyst', 'Regional Manager Midwest'] },
  { name: 'author', roles: ['Report Author', 'Finance'] },
  // Only what everybody signed in may do: read what is shared.
  { name: 'viewer', roles: [] },
  { name: 'regional', roles: [SAMPLE_ROLE] },
];

export const MIN_PASSWORD_LENGTH = 10;

/** Passwords everyone tries first: refused, in any capitals. */
const WELL_KNOWN = new Set([
  'password',
  'password1',
  'password12',
  'password123',
  'passw0rd',
  'changeme',
  'changeit',
  'letmein',
  'welcome',
  'welcome1',
  'qwerty',
  'qwertyuiop',
  'administrator',
  'pentaho',
  'pentaho123',
  'helix',
  'helix123',
  'sample',
  'samples',
]);

export type PasswordProblem = 'short' | 'common' | 'name';

/**
 * Why a password isn't good enough for a sample user, or null. Not a full policy: the server's own rules still apply. This
 * keeps out what makes a published password a problem: short ones, well-known ones, and ones made of the user's name.
 */
export function passwordProblem(user: string, password: string): PasswordProblem | null {
  if (password.length < MIN_PASSWORD_LENGTH) return 'short';
  const lower = password.toLowerCase();
  const digitsStripped = lower.replace(/[0-9!@#$%^&*._-]+$/, '');
  if (WELL_KNOWN.has(lower) || WELL_KNOWN.has(digitsStripped)) return 'common';
  if (lower.includes(user.toLowerCase())) return 'name';
  return null;
}

/** The sample users a server has already, and the ones still to make. */
export function sampleState(users: readonly string[]): { present: SampleUser[]; todo: SampleUser[] } {
  const have = new Set(users);
  return { present: SAMPLE_USERS.filter((u) => have.has(u.name)), todo: SAMPLE_USERS.filter((u) => !have.has(u.name)) };
}

/** A role the sample users need isn't on this server. Nothing was made. */
export class MissingRolesError extends Error {
  constructor(readonly roles: string[]) {
    super(`This server has no ${roles.join(', ')} role, so the sample users can't be made.`);
    this.name = 'MissingRolesError';
  }
}

/**
 * Makes the given sample users with their passwords, and the sample role when it is missing (with the permissions of
 * {@link SAMPLE_ROLE_LIKE}). Never touches a user that exists: one made by an earlier, cut-off run is left as it is, and
 * a person with the same name keeps their password.
 *
 * @returns the names made
 */
export async function createSampleUsers(
  source: AdminSource,
  todo: readonly SampleUser[],
  passwords: Readonly<Record<string, string>>,
  serverRoles: readonly string[],
): Promise<string[]> {
  const needed = [...new Set(todo.flatMap((u) => u.roles))];
  const missing = needed.filter((r) => !SAMPLE_ROLES.includes(r) && !serverRoles.includes(r));
  if (missing.length) throw new MissingRolesError(missing);
  for (const u of todo) {
    const pw = passwords[u.name];
    if (pw === undefined || passwordProblem(u.name, pw)) throw new Error(`No acceptable password for ${u.name}`);
  }

  if (needed.includes(SAMPLE_ROLE) && !serverRoles.includes(SAMPLE_ROLE)) {
    await source.createRole(SAMPLE_ROLE);
    const like = (await source.getRolePermissions()).roles.find((r) => r.name === SAMPLE_ROLE_LIKE);
    if (like?.granted.length) await source.setRolePermissions(SAMPLE_ROLE, like.granted);
  }
  // a data role the server has already (made by hand, say for the guide) is used as it is
  for (const r of DATA_ROLES) if (needed.includes(r) && !serverRoles.includes(r)) await source.createRole(r);
  const made: string[] = [];
  for (const u of todo) {
    await source.createUser(u.name, passwords[u.name]!);
    made.push(u.name);
    if (u.roles.length) await source.assignRoles(u.name, u.roles);
  }
  return made;
}

/**
 * Removes the sample users that exist (never `me`), and each sample role that nobody else has. Their files and
 * schedules stay in the repository, as for any deleted user.
 *
 * @returns the names removed
 */
export async function removeSampleUsers(source: AdminSource, present: readonly SampleUser[], me: string | null): Promise<string[]> {
  const names = present.map((u) => u.name).filter((n) => n !== me);
  if (names.length) await source.deleteUsers(names);
  const roles = await source.listRoles();
  const unused: string[] = [];
  for (const r of SAMPLE_ROLES) if (roles.includes(r) && !(await source.membersOf(r)).length) unused.push(r);
  if (unused.length) await source.deleteRoles(unused);
  return names;
}
