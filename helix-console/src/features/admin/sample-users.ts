/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import type { AdminSource } from '../../api/admin';

/**
 * Sample users (CWBA-525). A server ships with no sample user: an administrator makes them here, with passwords of their
 * own, so no password is ever published. Each user stands for one way people use the samples. CWBA-1123: the installed
 * samples packages say which users there are and their roles (names and roles only); the packages make the roles they
 * need when the server starts, so this makes users only.
 */
export interface SampleUser {
  /** Also the key of the message that says what a known user is for (`admin.samples.who.<name>`). */
  name: string;
  /** Roles the server has: its own, or a samples package's. */
  roles: string[];
}

/** The names with a text of their own; another name a package lists gets a generic line. */
export const KNOWN_SAMPLE_USERS: readonly string[] = ['power', 'analyst', 'author', 'viewer', 'regional'];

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

/** Of the users the installed packages offer, the ones a server has already and the ones still to make. */
export function sampleState(
  users: readonly string[],
  offered: readonly SampleUser[],
): { present: SampleUser[]; todo: SampleUser[] } {
  const have = new Set(users);
  return { present: offered.filter((u) => have.has(u.name)), todo: offered.filter((u) => !have.has(u.name)) };
}

/** A role the sample users need isn't on this server. Nothing was made. */
export class MissingRolesError extends Error {
  constructor(readonly roles: string[]) {
    super(`This server has no ${roles.join(', ')} role, so the sample users can't be made.`);
    this.name = 'MissingRolesError';
  }
}

/**
 * Makes the given sample users with their passwords and roles. Every role must be on the server already (its own, or one
 * a samples package made); nothing is made otherwise. Never touches a user that exists: one made by an earlier, cut-off
 * run is left as it is, and a person with the same name keeps their password.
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
  const missing = needed.filter((r) => !serverRoles.includes(r));
  if (missing.length) throw new MissingRolesError(missing);
  for (const u of todo) {
    const pw = passwords[u.name];
    if (pw === undefined || passwordProblem(u.name, pw)) throw new Error(`No acceptable password for ${u.name}`);
  }
  const made: string[] = [];
  for (const u of todo) {
    await source.createUser(u.name, passwords[u.name]!);
    made.push(u.name);
    if (u.roles.length) await source.assignRoles(u.name, u.roles);
  }
  return made;
}

/**
 * Removes the sample users that exist (never `me`). Their roles stay: a samples package's roles go with the package
 * (CWBA-1123). Their files and schedules stay in the repository, as for any deleted user.
 *
 * @returns the names removed
 */
export async function removeSampleUsers(source: AdminSource, present: readonly SampleUser[], me: string | null): Promise<string[]> {
  const names = present.map((u) => u.name).filter((n) => n !== me);
  if (names.length) await source.deleteUsers(names);
  return names;
}
