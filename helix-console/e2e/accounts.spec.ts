/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { expect } from '@playwright/test';
import { account, openAdmin, PASSWORD, sendLogin, signIn, test } from './support';

/*
 * Signing in and out, users, roles, and what a user with fewer rights gets. A refused sign-in always
 * uses a throwaway user: too many of them lock an account, and the other tests need the administrator.
 */

test('A wrong password is refused with a message, and the right one still works', { tag: ['@LOG-03'] }, async ({ newUser, visitor }) => {
  const user = await newUser('wrong-password');
  const page = await visitor();
  await sendLogin(page, user, 'not-the-password');
  await expect(page.getByRole('alert')).toContainText('do not match');
  // CWBA-784: the user name stays, only the password is marked, and the cursor waits in it
  await expect(page.getByLabel('User name')).toHaveValue(user);
  await expect(page.getByLabel('User name')).not.toHaveAttribute('aria-invalid', 'true');
  await expect(page.getByLabel('Password')).toHaveAttribute('aria-invalid', 'true');
  await expect(page.getByLabel('Password')).toBeFocused();
  await page.goto('/pentaho/console/home');
  await expect(page.getByLabel('Password'), 'still signed out').toBeVisible();

  await signIn(page, user);
});

test('A bookmark opened while signed out leads there after the sign-in', { tag: ['@LOG-02'] }, async ({ newUser, visitor }) => {
  const user = await newUser('bookmark');
  const page = await visitor();
  await page.goto(`/pentaho/console/files?path=${encodeURIComponent('/public/Retail')}`);
  await sendLogin(page, user);
  await expect(page).toHaveURL(/\/pentaho\/console\/files\?path=/);
  await expect(page.getByRole('grid', { name: 'Files in Retail' })).toBeVisible();
});

test('Sign out ends the session, and Back shows nothing', { tag: ['@ACC-05'] }, async ({ newUser, visitor }) => {
  const user = await newUser('sign-out');
  const page = await visitor();
  await signIn(page, user);
  await account(page, user).click();
  await page.getByRole('menuitem', { name: 'Sign out' }).click();
  await expect(page.getByLabel('Password')).toBeVisible();
  // says so, once (CWBA-785)
  await expect(page.getByRole('status').filter({ hasText: 'You have signed out.' })).toBeVisible();
  await page.reload();
  await expect(page.getByText('You have signed out.')).toBeHidden();

  await page.goBack();
  await expect(account(page, user)).toHaveCount(0);
  const answer = await page.request.get('/pentaho/api/session/userName');
  expect(await answer.text(), 'the server no longer knows this session').not.toBe(user);
});

test('A user changes their own password; a wrong current one changes nothing', { tag: ['@ACC-01'] }, async ({ newUser, visitor }) => {
  const changed = 'E2e-second-2';
  const user = await newUser('own-password');
  const page = await visitor();
  await signIn(page, user);
  await account(page, user).click();
  await page.getByRole('menuitem', { name: 'Change password' }).click();
  const dialog = page.getByRole('dialog', { name: 'Change your password' });
  await dialog.getByLabel('Current password').fill('not-the-password');
  await dialog.getByLabel('New password', { exact: true }).fill(changed);
  await dialog.getByLabel('Confirm new password').fill(changed);
  await dialog.getByRole('button', { name: 'Change password' }).click();
  await expect(dialog.getByRole('alert')).toContainText('Your current password is not right');
  await dialog.getByLabel('Current password').fill(PASSWORD);
  await dialog.getByRole('button', { name: 'Change password' }).click();
  await expect(page.getByText('Your password has been changed')).toBeVisible();

  const later = await visitor();
  await sendLogin(later, user);
  await expect(later.getByRole('alert'), 'the old password').toContainText('do not match');
  await signIn(later, user, changed);
});

test('A new user can sign in, and can no longer once deleted', { tag: ['@USR-01', '@USR-02', '@USR-05'] }, async ({ page, server, visitor }) => {
  const user = 'e2e-new-user';
  await server.deleteUser(user);
  try {
    await openAdmin(page, 'Users');
    await page.getByRole('button', { name: 'New user' }).click();
    const dialog = page.getByRole('dialog', { name: 'New user' });
    await dialog.getByLabel('User name').fill(user);
    await dialog.getByLabel('Password', { exact: true }).fill(PASSWORD);
    await dialog.getByLabel('Confirm password').fill(PASSWORD);
    await dialog.getByLabel('Business Analyst').check();
    await dialog.getByRole('button', { name: 'Create' }).click();
    await expect(page.getByText(`Created user ${user}`)).toBeVisible();
    await expect(dialog).toBeHidden();

    const users = page.getByRole('list', { name: 'Users' });
    await page.getByRole('searchbox', { name: 'Search users' }).fill('E2E-new');
    await expect(users.getByRole('listitem')).toHaveCount(1);
    await expect(page.getByRole('list', { name: 'Roles this user has' })).toContainText('Business Analyst');
    await signIn(await visitor(), user);

    await page.getByRole('button', { name: 'Delete user' }).click();
    await page.getByRole('dialog', { name: `Delete user ${user}?` }).getByRole('button', { name: 'Delete user' }).click();
    await expect(page.getByText(`Deleted user ${user}`)).toBeVisible();
    const later = await visitor();
    await sendLogin(later, user);
    await expect(later.getByRole('alert')).toContainText('do not match');
  } finally {
    await server.deleteUser(user);
  }
});

test('A role given to a user works from their next sign-in, and is gone after it is taken away', { tag: ['@USR-03'] }, async ({ page, newUser, visitor }) => {
  const user = await newUser('roles');
  const administration = { name: 'Administration', exact: true };
  await openAdmin(page, 'Users');
  await page.getByRole('searchbox', { name: 'Search users' }).fill(user);
  await page.getByRole('list', { name: 'Users' }).getByRole('button', { name: user }).click();
  const role = page.getByRole('group', { name: 'Roles' }).getByLabel('Administrator', { exact: true });
  await expect(role).not.toBeChecked();

  await role.click();
  await expect(page.getByText(`Gave ${user} the Administrator role`)).toBeVisible();
  const promoted = await visitor();
  await signIn(promoted, user);
  await expect(promoted.getByRole('link', administration)).toBeVisible();

  await role.click();
  await expect(page.getByText(`Removed the Administrator role from ${user}`)).toBeVisible();
  const demoted = await visitor();
  await signIn(demoted, user);
  await expect(demoted.getByRole('link', { name: 'Files', exact: true })).toBeVisible();
  await expect(demoted.getByRole('link', administration)).toHaveCount(0);
});

test('A new role keeps its members and can be deleted; a built-in one cannot', { tag: ['@ROL-02', '@ROL-04'] }, async ({ page, server, newUser }) => {
  const user = await newUser('member');
  const name = 'e2e-role';
  await server.deleteRole(name);
  try {
    await openAdmin(page, 'Roles');
    await page.getByRole('button', { name: 'New role' }).click();
    const dialog = page.getByRole('dialog', { name: 'New role' });
    await dialog.getByLabel('Role name').fill(name);
    await dialog.getByLabel(user).check();
    await dialog.getByRole('button', { name: 'Create' }).click();
    await expect(page.getByText(`Created role ${name}`)).toBeVisible();
    await expect(dialog).toBeHidden();

    // from the server, not from what the page remembers
    await openAdmin(page, 'Roles');
    const roles = page.getByRole('list', { name: 'Roles' });
    await roles.getByRole('button', { name }).click();
    await expect(page.getByRole('group', { name: 'Members' }).getByLabel(user)).toBeChecked();

    await page.getByRole('button', { name: 'Delete role' }).click();
    await page.getByRole('dialog', { name: `Delete role ${name}?` }).getByRole('button', { name: 'Delete role' }).click();
    await expect(page.getByText(`Deleted role ${name}`)).toBeVisible();
    await expect(roles.getByRole('button', { name })).toHaveCount(0);

    await roles.getByRole('button', { name: /^Administrator/ }).click();
    await expect(page.getByRole('heading', { name: 'Administrator' })).toBeVisible();
    await expect(page.getByRole('button', { name: 'Delete role' })).toHaveCount(0);
  } finally {
    await server.deleteRole(name);
  }
});

test('A user without extra roles is offered only what they may do', { tag: ['@SHL-01', '@SHL-03', '@SYS-S3'] }, async ({ page, newUser, visitor }) => {
  // what makes something in the repository; plugins' own items are always listed (CWBA-412)
  const creating = ['New folder', 'Upload files', 'Database connection'];
  const restricted = ['Schedules', 'Datasets', 'Connections and models', 'Administration'];
  const newMenu = async (p: typeof page) => {
    await p.goto(`/pentaho/console/files?path=${encodeURIComponent('/public')}`);
    await expect(p.getByRole('grid', { name: 'Files in Public' })).toBeVisible();
    await p.getByRole('banner').getByRole('button', { name: 'New', exact: true }).click();
    // the report designer's item: "Report" since CWBA-781, "Studio Report" in older plugin builds
    await expect(p.getByRole('menuitem', { name: /^(Studio )?Report$/ })).toBeVisible();
  };
  await newMenu(page);
  for (const name of creating) await expect(page.getByRole('menuitem', { name, exact: true })).toBeVisible();
  for (const name of restricted) await expect(page.getByRole('link', { name, exact: true })).toBeVisible();

  // a new server lets its users read, create and schedule (CWBA-788), but not publish into /public or manage data sources
  const user = await newUser('fewer-rights');
  const limited = await visitor();
  await signIn(limited, user);
  await newMenu(limited);
  await expect(limited.getByRole('menuitem', { name: 'New folder', exact: true })).toBeVisible();
  for (const name of ['Upload files', 'Database connection']) await expect(limited.getByRole('menuitem', { name, exact: true })).toHaveCount(0);
  // they may schedule, so Schedules is there; the rest needs more than a new user has
  await expect(limited.getByRole('link', { name: 'Schedules', exact: true })).toBeVisible();
  for (const name of restricted.filter((r) => r !== 'Schedules')) await expect(limited.getByRole('link', { name, exact: true })).toHaveCount(0);

  // by its address, too
  await limited.goto('/pentaho/console/admin');
  await expect(limited.getByRole('heading', { name: "You don't have access to this area" })).toBeVisible();
});
