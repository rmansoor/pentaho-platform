/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { describe, expect, it } from 'vitest';
import { createFixtureAdminSource } from '../../api/mock/admin-fixture';
import { offeredUsers, type SamplePackage } from '../../api/sample-packages';
import {
  MIN_PASSWORD_LENGTH,
  MissingRolesError,
  createSampleUsers,
  passwordProblem,
  removeSampleUsers,
  sampleState,
  type SampleUser,
} from './sample-users';

const GOOD = 'violet-lantern-47';
/** Meridian Health's users (packages.properties, CWBA-1123); its package makes the data roles at the start. */
const MERIDIAN: SamplePackage = {
  id: 'samples-meridian-health',
  version: '1.0.0',
  business: 'Meridian Health',
  sampleUsers: [
    { name: 'power', roles: ['Power User', 'Regional Manager West'] },
    { name: 'analyst', roles: ['Business Analyst', 'Regional Manager Midwest'] },
    { name: 'author', roles: ['Report Author', 'Finance'] },
    { name: 'viewer', roles: [] },
    { name: 'regional', roles: ['Regional Analyst'] },
  ],
};
const RETAIL: SamplePackage = {
  id: 'samples-retail',
  version: '1.0.0',
  business: 'Retail',
  sampleUsers: [
    { name: 'power', roles: ['Power User'] },
    { name: 'analyst', roles: ['Business Analyst'] },
    { name: 'author', roles: ['Report Author'] },
    { name: 'viewer', roles: [] },
  ],
};
const PACKAGE_ROLES = ['Regional Manager West', 'Regional Manager Midwest', 'Finance', 'Regional Analyst'];
const USERS: SampleUser[] = offeredUsers([MERIDIAN]);
const everyone = (password = GOOD) => Object.fromEntries(USERS.map((u) => [u.name, password]));

async function withPackageRoles() {
  const admin = createFixtureAdminSource();
  for (const r of PACKAGE_ROLES) await admin.createRole(r);
  return admin;
}

describe('Sample users (CWBA-525, CWBA-1123)', () => {
  it('refuses short and well-known passwords, and a password made of the user name', () => {
    expect(passwordProblem('power', 'short-1')).toBe('short');
    expect(passwordProblem('power', 'x'.repeat(MIN_PASSWORD_LENGTH - 1))).toBe('short');
    for (const known of ['password', 'Password123!', 'PASSWORD1234', 'changeme-', 'Pentaho12345', 'Helix123456']) {
      expect(passwordProblem('power', known), known).not.toBeNull();
    }
    expect(passwordProblem('power', 'Password1234!')).toBe('common');
    expect(passwordProblem('power', 'PentahoPentaho')).toBeNull(); // not on the list as it is: the list is no policy
    expect(passwordProblem('analyst', 'my-Analyst-2026!')).toBe('name');
    expect(passwordProblem('power', GOOD)).toBeNull();
  });

  it('offers no user without a package, and each user once, with the roles of every package that lists it', () => {
    expect(offeredUsers([])).toEqual([]);
    expect(offeredUsers([RETAIL]).map((u) => u.name)).toEqual(['power', 'analyst', 'author', 'viewer']);
    const all = offeredUsers([RETAIL, MERIDIAN]);
    expect(all.map((u) => u.name)).toEqual(['power', 'analyst', 'author', 'viewer', 'regional']);
    expect(all.find((u) => u.name === 'power')).toEqual({
      name: 'power',
      roles: ['Power User', 'Regional Manager West'],
      businesses: ['Retail', 'Meridian Health'],
    });
    expect(all.find((u) => u.name === 'regional')?.businesses).toEqual(['Meridian Health']);
  });

  it('says which offered users exist and which are still to make', () => {
    const { present, todo } = sampleState(['admin', 'suzy', 'power', 'viewer'], USERS);
    expect(present.map((u) => u.name)).toEqual(['power', 'viewer']);
    expect(todo.map((u) => u.name)).toEqual(['analyst', 'author', 'regional']);
    expect(sampleState([], []).todo).toEqual([]);
  });

  it('makes the users with their roles and passwords, and makes no role', async () => {
    const admin = await withPackageRoles();
    const rolesBefore = await admin.listRoles();
    const made = await createSampleUsers(admin, USERS, everyone(), rolesBefore);
    expect(made).toEqual(['power', 'analyst', 'author', 'viewer', 'regional']);
    expect(await admin.rolesOf('power')).toEqual(['Power User', 'Regional Manager West']);
    expect(await admin.rolesOf('regional')).toEqual(['Regional Analyst']);
    expect(await admin.rolesOf('viewer')).toEqual([]);
    expect([...made].every((n) => admin.passwords.get(n) === GOOD)).toBe(true);
    expect(await admin.listRoles()).toEqual(rolesBefore);
  });

  it('can give each user a password of their own', async () => {
    const admin = await withPackageRoles();
    const passwords = Object.fromEntries(USERS.map((u, i) => [u.name, `quartz-${i}-lantern-81`]));
    await createSampleUsers(admin, USERS, passwords, await admin.listRoles());
    for (const u of USERS) expect(admin.passwords.get(u.name)).toBe(passwords[u.name]);
  });

  it('never touches a user that exists: a person with the same name keeps their password', async () => {
    const admin = await withPackageRoles();
    await admin.createUser('power', 'their-own-secret-1');
    await admin.assignRoles('power', ['Report Author']);
    const { todo } = sampleState(await admin.listUsers(), USERS);
    const made = await createSampleUsers(admin, todo, everyone(), await admin.listRoles());
    expect(made).toEqual(['analyst', 'author', 'viewer', 'regional']);
    expect(admin.passwords.get('power')).toBe('their-own-secret-1');
    expect(await admin.rolesOf('power')).toEqual(['Report Author']);
  });

  it('makes nothing when a role they need is missing, a package role too, and says which', async () => {
    const admin = createFixtureAdminSource();                     // no package made its roles (read-only user store)
    await admin.deleteRoles(['Power User']);
    const error = await createSampleUsers(admin, USERS, everyone(), await admin.listRoles()).catch((e: unknown) => e);
    expect(error).toBeInstanceOf(MissingRolesError);
    expect((error as MissingRolesError).roles).toEqual(['Power User', 'Regional Manager West', 'Regional Manager Midwest', 'Finance', 'Regional Analyst']);
    expect(await admin.listUsers()).not.toContain('analyst');
    for (const r of PACKAGE_ROLES) expect(await admin.listRoles()).not.toContain(r);
  });

  it('makes nothing when a password is not good enough', async () => {
    const admin = await withPackageRoles();
    const before = await admin.listUsers();
    await expect(createSampleUsers(admin, USERS, { ...everyone(), viewer: 'password' }, await admin.listRoles())).rejects.toThrow('viewer');
    expect(await admin.listUsers()).toEqual(before);
  });

  it('carries on after a cut-off run: what was made stays, the rest is made next time', async () => {
    const admin = await withPackageRoles();
    const failing = { ...admin, createUser: async (n: string, p: string) => (n === 'viewer' ? Promise.reject(new Error('The server said no')) : admin.createUser(n, p)) };
    await expect(createSampleUsers(failing, USERS, everyone(), await admin.listRoles())).rejects.toThrow('The server said no');
    expect(await admin.listUsers()).toEqual(expect.arrayContaining(['power', 'analyst', 'author']));
    const { todo } = sampleState(await admin.listUsers(), USERS);
    expect(todo.map((u) => u.name)).toEqual(['viewer', 'regional']);
    await createSampleUsers(admin, todo, everyone(), await admin.listRoles());
    expect(await admin.listUsers()).toEqual(expect.arrayContaining(USERS.map((u) => u.name)));
  });

  it('removes the sample users but not yourself, and leaves every role: the packages own them', async () => {
    const admin = await withPackageRoles();
    await createSampleUsers(admin, USERS, everyone(), await admin.listRoles());
    const rolesBefore = await admin.listRoles();
    const gone = await removeSampleUsers(admin, sampleState(await admin.listUsers(), USERS).present, 'viewer');
    expect(gone).toEqual(['power', 'analyst', 'author', 'regional']);
    expect(await admin.listUsers()).toContain('viewer');
    expect(await admin.listUsers()).not.toContain('regional');
    expect(await admin.listRoles()).toEqual(rolesBefore);
  });
});
