/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { describe, expect, it } from 'vitest';
import { createFixtureAdminSource } from '../../api/mock/admin-fixture';
import {
  MIN_PASSWORD_LENGTH,
  MissingRolesError,
  DATA_ROLES,
  SAMPLE_ROLE,
  SAMPLE_ROLES,
  SAMPLE_USERS,
  createSampleUsers,
  passwordProblem,
  removeSampleUsers,
  sampleState,
} from './sample-users';

const GOOD = 'violet-lantern-47';
const everyone = (password = GOOD) => Object.fromEntries(SAMPLE_USERS.map((u) => [u.name, password]));

describe('Sample users (CWBA-525)', () => {
  it('refuses short and well-known passwords, and a password made of the user name', () => {
    expect(passwordProblem('power', 'short-1')).toBe('short');
    expect(passwordProblem('power', 'x'.repeat(MIN_PASSWORD_LENGTH - 1))).toBe('short');
    for (const known of ['password', 'Password123!', 'PASSWORD1234', 'changeme-', 'Pentaho12345', 'Helix123456']) {
      // the short ones are refused as short; the long ones, and the ones with a tail, as well known
      expect(passwordProblem('power', known), known).not.toBeNull();
    }
    expect(passwordProblem('power', 'Password1234!')).toBe('common');
    expect(passwordProblem('power', 'PentahoPentaho')).toBeNull(); // not on the list as it is: the list is no policy
    expect(passwordProblem('analyst', 'my-Analyst-2026!')).toBe('name');
    expect(passwordProblem('power', GOOD)).toBeNull();
  });

  it('says which sample users exist and which are still to make', () => {
    const { present, todo } = sampleState(['admin', 'suzy', 'power', 'viewer']);
    expect(present.map((u) => u.name)).toEqual(['power', 'viewer']);
    expect(todo.map((u) => u.name)).toEqual(['analyst', 'author', 'regional']);
    expect(sampleState([]).present).toEqual([]);
  });

  it('makes the five users with their roles and passwords, and the sample role with the permissions of Business Analyst', async () => {
    const admin = createFixtureAdminSource();
    const made = await createSampleUsers(admin, SAMPLE_USERS, everyone(), await admin.listRoles());
    expect(made).toEqual(['power', 'analyst', 'author', 'viewer', 'regional']);
    expect(await admin.rolesOf('power')).toEqual(['Power User', 'Regional Manager West']);
    expect(await admin.rolesOf('analyst')).toEqual(['Business Analyst', 'Regional Manager Midwest']);
    expect(await admin.rolesOf('author')).toEqual(['Report Author', 'Finance']);
    expect(await admin.rolesOf('viewer')).toEqual([]);
    expect(await admin.rolesOf('regional')).toEqual([SAMPLE_ROLE]);
    const permissions = await admin.getRolePermissions();
    const like = permissions.roles.find((r) => r.name === 'Business Analyst')!.granted;
    expect(like.length).toBeGreaterThan(0);
    expect(permissions.roles.find((r) => r.name === SAMPLE_ROLE)!.granted).toEqual(like);
    expect([...made].every((n) => admin.passwords.get(n) === GOOD)).toBe(true);
    // the roles the example models limit data by (CWBA-700) grant nothing
    for (const r of DATA_ROLES) expect(permissions.roles.find((x) => x.name === r)?.granted ?? []).toEqual([]);
  });

  it('uses a data role the server has already, as it is (CWBA-700)', async () => {
    const admin = createFixtureAdminSource();
    await admin.createRole('Finance');
    await admin.setRolePermissions('Finance', ['org.pentaho.repository.read']);
    await createSampleUsers(admin, SAMPLE_USERS, everyone(), await admin.listRoles());
    expect(await admin.rolesOf('author')).toEqual(['Report Author', 'Finance']);
    expect((await admin.getRolePermissions()).roles.find((r) => r.name === 'Finance')!.granted).toEqual(['org.pentaho.repository.read']);
  });

  it('can give each user a password of their own', async () => {
    const admin = createFixtureAdminSource();
    const passwords = Object.fromEntries(SAMPLE_USERS.map((u, i) => [u.name, `quartz-${i}-lantern-81`]));
    await createSampleUsers(admin, SAMPLE_USERS, passwords, await admin.listRoles());
    for (const u of SAMPLE_USERS) expect(admin.passwords.get(u.name)).toBe(passwords[u.name]);
  });

  it('never touches a user that exists: a person with the same name keeps their password', async () => {
    const admin = createFixtureAdminSource();
    await admin.createUser('power', 'their-own-secret-1');
    await admin.assignRoles('power', ['Report Author']);
    const { todo } = sampleState(await admin.listUsers());
    const made = await createSampleUsers(admin, todo, everyone(), await admin.listRoles());
    expect(made).toEqual(['analyst', 'author', 'viewer', 'regional']);
    expect(admin.passwords.get('power')).toBe('their-own-secret-1');
    expect(await admin.rolesOf('power')).toEqual(['Report Author']);
  });

  it('makes nothing when a role they need is missing, and says which', async () => {
    const admin = createFixtureAdminSource();
    await admin.deleteRoles(['Power User']);
    const error = await createSampleUsers(admin, SAMPLE_USERS, everyone(), await admin.listRoles()).catch((e: unknown) => e);
    expect(error).toBeInstanceOf(MissingRolesError);
    expect((error as MissingRolesError).roles).toEqual(['Power User']);
    expect(await admin.listUsers()).not.toContain('analyst');
    for (const r of SAMPLE_ROLES) expect(await admin.listRoles()).not.toContain(r);
  });

  it('makes nothing when a password is not good enough', async () => {
    const admin = createFixtureAdminSource();
    const before = await admin.listUsers();
    await expect(createSampleUsers(admin, SAMPLE_USERS, { ...everyone(), viewer: 'password' }, await admin.listRoles())).rejects.toThrow('viewer');
    expect(await admin.listUsers()).toEqual(before);
    expect(await admin.listRoles()).not.toContain(SAMPLE_ROLE);
  });

  it('carries on after a cut-off run: what was made stays, the rest is made next time', async () => {
    const admin = createFixtureAdminSource();
    const failing = { ...admin, createUser: async (n: string, p: string) => (n === 'viewer' ? Promise.reject(new Error('The server said no')) : admin.createUser(n, p)) };
    await expect(createSampleUsers(failing, SAMPLE_USERS, everyone(), await admin.listRoles())).rejects.toThrow('The server said no');
    expect(await admin.listUsers()).toEqual(expect.arrayContaining(['power', 'analyst', 'author']));
    expect(await admin.listUsers()).not.toContain('viewer');
    const { todo } = sampleState(await admin.listUsers());
    expect(todo.map((u) => u.name)).toEqual(['viewer', 'regional']);
    await createSampleUsers(admin, todo, everyone(), await admin.listRoles());
    expect(await admin.listUsers()).toEqual(expect.arrayContaining(SAMPLE_USERS.map((u) => u.name)));
  });

  it('removes the sample users and the sample role, but not yourself, and keeps the role while someone else has it', async () => {
    const admin = createFixtureAdminSource();
    await createSampleUsers(admin, SAMPLE_USERS, everyone(), await admin.listRoles());
    await admin.assignRoles('suzy', [SAMPLE_ROLE]);
    const kept = await removeSampleUsers(admin, sampleState(await admin.listUsers()).present, 'viewer');
    expect(kept).toEqual(['power', 'analyst', 'author', 'regional']);
    expect(await admin.listUsers()).toContain('viewer');
    expect(await admin.listRoles()).toContain(SAMPLE_ROLE); // suzy has it

    await admin.removeRoles('suzy', [SAMPLE_ROLE]);
    await removeSampleUsers(admin, sampleState(await admin.listUsers()).present, null);
    expect(await admin.listUsers()).toEqual(expect.not.arrayContaining(SAMPLE_USERS.map((u) => u.name)));
    expect(await admin.listRoles()).toEqual(expect.not.arrayContaining([...SAMPLE_ROLES]));
  });

  it('keeps a data role someone else has when removing the sample users (CWBA-700)', async () => {
    const admin = createFixtureAdminSource();
    await createSampleUsers(admin, SAMPLE_USERS, everyone(), await admin.listRoles());
    await admin.assignRoles('suzy', ['Finance']);
    await removeSampleUsers(admin, sampleState(await admin.listUsers()).present, null);
    const roles = await admin.listRoles();
    expect(roles).toContain('Finance');
    expect(roles).not.toContain('Regional Manager West');
    expect(roles).not.toContain(SAMPLE_ROLE);
  });
});
