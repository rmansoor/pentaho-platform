/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { randomBytes } from 'node:crypto';
import type { Page } from '@playwright/test';
import { account, adminPage, openAdmin, sendLogin } from '../../e2e/support';
import { expect, test } from '../support/fixtures';
import type { AdminApi } from '../support/admin-api';
import { password } from '../support/accounts';

/*
 * CWBA-975: Administration of users, roles and permissions, and what someone without administration rights can
 * and can't do. Creating and deleting users and roles through the screens, and a role's effect at the next sign-in,
 * are in the console e2e (USR-01..05, ROL-02, ROL-04) and are not repeated here.
 */

const newPassword = () => `E2e-${randomBytes(12).toString('base64url')}-1`;

async function rolesOf(admin: AdminApi, user: string): Promise<string[]> {
  const r = await admin.request.get(`/pentaho/api/userroledao/userRoles?userName=${encodeURIComponent(user)}`, { headers: { Accept: 'application/json' } });
  expect(r.ok(), `roles of ${user}: ${r.status()}`).toBe(true);
  return [((await r.json()) as { roles?: string | string[] }).roles ?? []].flat();
}

async function membersOf(admin: AdminApi, role: string): Promise<string[]> {
  const r = await admin.request.get(`/pentaho/api/userroledao/roleMembers?roleName=${encodeURIComponent(role)}`, { headers: { Accept: 'application/json' } });
  expect(r.ok(), `members of ${role}: ${r.status()}`).toBe(true);
  return [((await r.json()) as { users?: string | string[] }).users ?? []].flat();
}

/** A user of this test only, removed afterwards also when it fails. */
async function withUser(admin: AdminApi, name: string, roles: string[], body: (user: string, pw: string) => Promise<void>) {
  const user = `e2e-${name}`;
  const pw = newPassword();
  await admin.makeUser(user, pw, roles);
  try {
    await body(user, pw);
  } finally {
    await admin.server.deleteUser(user);
  }
}

const selectIn = (page: Page, list: 'Users' | 'Roles', name: string) =>
  page.getByRole('list', { name: list }).getByRole('button', { name: new RegExp(`^${name}( ,|$)`) });

test.describe('users and roles', { tag: ['@CWBA-975'] }, () => {
  test("a user's roles are ticked on and off on the user's page", async ({ adminPage: page, admin }) => {
    await withUser(admin, 'a975-roles', [], async (user) => {
      await openAdmin(page, 'Users');
      await selectIn(page, 'Users', user).click();
      await expect(page.getByRole('heading', { level: 2, name: user })).toBeVisible();
      const roles = page.getByRole('group', { name: 'Roles' });
      // the box changes once the server has saved it
      await roles.getByRole('checkbox', { name: 'Report Author' }).click();
      await expect(roles.getByRole('checkbox', { name: 'Report Author' })).toBeChecked();
      await expect(page.getByRole('list', { name: 'Roles this user has' })).toContainText('Report Author');
      await expect.poll(() => rolesOf(admin, user)).toContain('Report Author');
      await roles.getByRole('checkbox', { name: 'Report Author' }).click();
      await expect(roles.getByRole('checkbox', { name: 'Report Author' })).not.toBeChecked();
      await expect.poll(() => rolesOf(admin, user)).not.toContain('Report Author');
    });
  });

  test("a role's members are ticked on and off on the role's page", async ({ adminPage: page, admin }) => {
    const role = 'e2e-a975-members';
    await admin.server.deleteRole(role);
    await admin.write('put', `/userroledao/createRole?roleName=${role}`);
    try {
      await withUser(admin, 'a975-member', [], async (user) => {
        await openAdmin(page, 'Roles');
        await selectIn(page, 'Roles', role).click();
        await expect(page.getByRole('heading', { level: 2, name: role })).toBeVisible();
        const members = page.getByRole('group', { name: 'Members' });
        await members.getByRole('checkbox', { name: user, exact: true }).click();
        await expect(members.getByRole('checkbox', { name: user, exact: true })).toBeChecked();
        await expect.poll(() => membersOf(admin, role)).toContain(user);
        await expect(selectIn(page, 'Roles', role)).toContainText('1 member');
        await members.getByRole('checkbox', { name: user, exact: true }).click();
        await expect(members.getByRole('checkbox', { name: user, exact: true })).not.toBeChecked();
        await expect.poll(() => membersOf(admin, role)).not.toContain(user);
      });
    } finally {
      await admin.server.deleteRole(role);
    }
  });

  test("an administrator sets a user's password, and the user signs in with the new one", async ({ adminPage: page, admin, browser }) => {
    await withUser(admin, 'a975-password', ['Power User'], async (user) => {
      await openAdmin(page, 'Users');
      await selectIn(page, 'Users', user).click();
      await page.getByRole('button', { name: 'Change password' }).click();
      const dialog = page.getByRole('dialog', { name: `Change password for ${user}` });
      const changed = newPassword();
      await dialog.getByLabel('New password', { exact: true }).fill(changed);
      await dialog.getByLabel('Confirm new password').fill(changed);
      await dialog.getByLabel('Your password').fill(password('admin'));
      await dialog.getByRole('button', { name: 'Change password' }).click();
      await expect(dialog).toBeHidden();

      const context = await browser.newContext({ storageState: { cookies: [], origins: [] } });
      try {
        const visitor = await context.newPage();
        await visitor.goto('/pentaho/Login?local=1');
        await sendLogin(visitor, user, changed);
        await visitor.goto('/pentaho/console/home');
        await expect(account(visitor, user)).toBeVisible();
      } finally {
        await context.close();
      }
    });
  });

  test('a built-in user and role cannot be deleted', async ({ adminPage: page }) => {
    await openAdmin(page, 'Users');
    await selectIn(page, 'Users', 'admin').click();
    await expect(page.getByRole('button', { name: 'Delete user' })).toBeDisabled();
    await openAdmin(page, 'Roles');
    await selectIn(page, 'Roles', 'Administrator').click();
    await expect(page.getByText('Built-in role: it can’t be deleted')).toBeVisible();
  });
});

test.describe('permissions', { tag: ['@CWBA-975'] }, () => {
  test('each permission shows its description from the server', async ({ adminPage: page }) => {
    await openAdmin(page, 'Permissions');
    const table = page.getByRole('table', { name: 'Permissions by role' });
    await expect(table).toBeVisible();
    const headers = table.getByRole('row').nth(1).getByRole('button');
    const count = await headers.count();
    expect(count, 'permission columns').toBeGreaterThanOrEqual(10);
    for (let i = 0; i < count; i++) {
      const header = headers.nth(i);
      const name = (await header.textContent())?.trim();
      await header.click();
      const tip = page.getByRole('tooltip');
      await expect(tip, `the description of ${name}`).toBeVisible();
      expect((await tip.textContent())?.trim().length, `the description of ${name}`).toBeGreaterThan(10);
      await page.keyboard.press('Escape');
    }
    await table.getByRole('button', { name: 'Execute', exact: true }).click();
    await expect(page.getByRole('tooltip')).toHaveText('Run pipelines (transformations and jobs), directly or on a schedule.');
  });

  test("a role's permission is saved and read back, and the Administrator's can't be changed", async ({ adminPage: page, admin }) => {
    // a new name each run: permissions are kept by role name (see the finally)
    const role = `e2e-a975-perm-${Date.now().toString(36)}`;
    await admin.write('put', `/userroledao/createRole?roleName=${role}`);
    try {
      await openAdmin(page, 'Permissions');
      const box = page.getByRole('checkbox', { name: `Schedule Content for ${role}` });
      await expect(box).not.toBeChecked();
      // the box changes once the server has saved it
      await box.click();
      await expect(box).toBeChecked();
      await expect(page.getByRole('status').filter({ hasText: `Saved permissions for ${role}` })).toBeVisible();
      await page.reload();
      await expect(page.getByRole('checkbox', { name: `Schedule Content for ${role}` })).toBeChecked();
      await expect(page.getByRole('checkbox', { name: 'Administer Security for Administrator' })).toBeDisabled();
    } finally {
      // take the permission away before the role goes, so nothing is left in the role map
      await admin.write('put', '/userroledao/roleAssignments', { data: { assignments: [{ roleName: role, logicalRoles: [] }] } });
      await admin.server.deleteRole(role);
    }
  });
});

test.describe('without administration rights', { tag: ['@CWBA-975'] }, () => {
  const json = { headers: { Accept: 'application/json' } };

  test('administration reads are refused (403) to a normal user and a user with no rights', async ({ userApi, noRightsApi }) => {
    for (const api of [userApi, noRightsApi]) {
      expect((await api.request.get('/pentaho/api/userroledao/logicalRoleMap', json)).status()).toBe(403);
      expect((await api.request.get('/pentaho/api/userroledao/roleMembers?roleName=Administrator', json)).status()).toBe(403);
    }
  });

  test('administration writes are refused (403) and change nothing', async ({ userApi, noRightsApi, admin }) => {
    for (const [who, api] of [['user', userApi], ['norights', noRightsApi]] as const) {
      const name = `e2e-a975-sneaky-${who}`;
      const made = await api.write('put', '/pentaho/api/userroledao/createUser', { data: { userName: name, password: `ENC:${Buffer.from(newPassword()).toString('base64')}` } });
      expect(made.status(), `createUser as ${who}`).toBe(403);
      const role = await api.write('put', `/pentaho/api/userroledao/createRole?roleName=${name}`);
      expect(role.status(), `createRole as ${who}`).toBe(403);
      const grant = await api.write('put', `/pentaho/api/userroledao/assignRoleToUser?userName=${encodeURIComponent(process.env.HELIX_USER ?? 'admin')}&roleNames=Power%20User`);
      expect(grant.status(), `assignRoleToUser as ${who}`).toBe(403);
      expect(await admin.server.names('users')).not.toContain(name);
      expect(await admin.server.names('roles')).not.toContain(name);
    }
  });

  test("another user's roles are refused (403), not a server error", async ({ userApi, noRightsApi }) => {
    for (const api of [userApi, noRightsApi]) {
      expect((await api.request.get('/pentaho/api/userroledao/userRoles?userName=admin', json)).status()).toBe(403);
    }
  });

  test('Administration is not offered, and its address does not open it', async ({ userPage, noRightsPage }) => {
    for (const page of [userPage, noRightsPage]) {
      await page.goto('/pentaho/console/admin');
      await expect(page.getByRole('navigation', { name: 'Areas' }).first().getByRole('link', { name: 'Home' })).toBeVisible();
      await expect(adminPage(page, 'Users')).toHaveCount(0);
      await expect(page.getByRole('list', { name: 'Users' })).toHaveCount(0);
    }
  });
});

test.describe('settings pages', { tag: ['@CWBA-975'] }, () => {
  test('every Administration page opens without an error', async ({ adminPage: page }) => {
    await page.goto('/pentaho/console/admin');
    const buttons = page.getByRole('navigation', { name: 'Administration pages' }).getByRole('button');
    await expect(buttons.first()).toBeVisible();
    const names = (await buttons.allTextContents()).map((n) => n.trim()).filter(Boolean);
    expect(names).toEqual(expect.arrayContaining(['Users', 'Roles', 'Permissions', 'Mail server', 'Maintenance', 'Installed plugins']));
    const errors: string[] = [];
    page.on('pageerror', (e) => errors.push(e.message));
    for (const name of names) {
      await adminPage(page, new RegExp(`^${name.replace(/[.*+?^${}()|[\]\\]/g, '\\$&')}`)).first().click();
      await expect(page.getByRole('main').getByRole('alert').filter({ hasText: /couldn.t|failed|error/i }), `page ${name}`).toHaveCount(0);
    }
    expect(errors, 'script errors').toEqual([]);
  });
});

test.describe('pages that need another permission', { tag: ['@CWBA-1231'] }, () => {
  test('a security administrator without Manage Plugins or Manage Data Sources sees those pages locked, and they ask nothing', async ({ admin, browser }) => {
    // a new role and user each run; both are removed in the finally, whatever happened
    const run = `${Date.now().toString(36)}${randomBytes(3).toString('hex')}`;
    const role = `e2e-1231-sec-${run}`;
    const user = `e2e-1231-user-${run}`;
    const secret = newPassword();
    const context = await browser.newContext();
    try {
      await admin.write('put', `/userroledao/createRole?roleName=${role}`);
      await admin.write('put', '/userroledao/roleAssignments', {
        data: { assignments: [{ roleName: role, logicalRoles: ['org.pentaho.repository.read', 'org.pentaho.repository.create', 'org.pentaho.security.administerSecurity'] }] },
      });
      await admin.makeUser(user, secret, [role]);

      const page = await context.newPage();
      const asked: string[] = [];
      page.on('request', (r) => {
        if (/\/plugin-manager\/v1\/|\/connector-drivers|\/data-access\/api\/v2\/settings\/(staging|api-connections)/.test(r.url())) asked.push(r.url());
      });
      await sendLogin(page, user, secret);

      await openAdmin(page, 'Installed plugins');
      await expect(adminPage(page, /^Installed plugins/)).toHaveAccessibleName(/needs a permission you don't have/);
      await expect(page.getByText('This page needs the Manage Plugins permission.', { exact: false })).toBeVisible();
      await openAdmin(page, 'Plugins from the portal');
      await expect(page.getByText('This page needs the Manage Plugins permission.', { exact: false })).toBeVisible();

      await openAdmin(page, 'Data storage');
      await expect(page.getByRole('heading', { level: 2, name: 'Uploaded files' })).toBeVisible();
      await expect(page.getByText('This needs the Manage Data Sources permission.', { exact: false })).toBeVisible();
      await openAdmin(page, 'Connections');
      await expect(page.getByText('This needs the Manage Data Sources permission.', { exact: false })).toBeVisible();

      // no raw refusal anywhere, and the locked pages and cards never asked the server
      await expect(page.getByText(/\b403\b|Forbidden/)).toHaveCount(0);
      expect(asked).toEqual([]);
    } finally {
      await context.close();
      await admin.server.deleteUser(user);
      await admin.write('put', '/userroledao/roleAssignments', { data: { assignments: [{ roleName: role, logicalRoles: [] }] } });
      await admin.server.deleteRole(role);
    }
  });
});
