/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { describe, expect, it } from 'vitest';
import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { renderApp, adminPageLink } from '../../test/render-app';
import { createFixtureRepoSource } from '../../api/mock/repo-fixture';
import { createFixtureSchedulerSource } from '../../api/mock/scheduler-fixture';
import { createFixtureDataSourceSource } from '../../api/mock/datasource-fixture';
import { createFixtureAdminSource } from '../../api/mock/admin-fixture';

function open(admin = createFixtureAdminSource()) {
  return renderApp('/admin', createFixtureRepoSource(), createFixtureSchedulerSource(), createFixtureDataSourceSource(), admin);
}
const names = (list: HTMLElement) => within(list).getAllByRole('button').map((b) => b.querySelector('span')?.textContent);

describe('Users and roles (CWBA-36)', () => {
  it('searches users, creates one with roles, and deletes several but never yourself', async () => {
    const user = userEvent.setup();
    const admin = createFixtureAdminSource();
    await open(admin);
    const list = await screen.findByRole('list', { name: 'Users' });
    await user.type(screen.getByRole('searchbox', { name: 'Search users' }), 'T');
    expect(names(list)).toEqual(['pat', 'tiffany']);
    await user.clear(screen.getByRole('searchbox', { name: 'Search users' }));

    // USR-02: a new user with roles.
    await user.click(screen.getByRole('button', { name: 'New user' }));
    const dialog = screen.getByRole('dialog', { name: 'New user' });
    await user.type(within(dialog).getByLabelText('User name'), 'dana');
    await user.type(within(dialog).getByLabelText('Password'), 'pw1');
    await user.type(within(dialog).getByLabelText('Confirm password'), 'pw1');
    await user.click(within(dialog).getByRole('checkbox', { name: 'Report Author' }));
    await user.click(within(dialog).getByRole('checkbox', { name: 'Power User' }));
    await user.click(within(dialog).getByRole('button', { name: 'Create' }));
    expect(await screen.findByText('Created user dana')).toBeInTheDocument();
    expect((await admin.rolesOf('dana')).sort()).toEqual(['Power User', 'Report Author']);
    const chips = await screen.findByRole('list', { name: 'Roles this user has' });
    expect(within(chips).getAllByRole('listitem').map((li) => li.textContent).sort()).toEqual(['Power User', 'Report Author']);

    // USR-05: bulk delete; yourself can't be ticked.
    expect(screen.getByRole('checkbox', { name: 'Select admin' })).toBeDisabled();
    await user.click(screen.getByRole('checkbox', { name: 'Select bob' }));
    await user.click(screen.getByRole('checkbox', { name: 'Select dana' }));
    await user.click(screen.getByRole('button', { name: 'Delete 2' }));
    const confirm = screen.getByRole('dialog', { name: 'Delete 2 users?' });
    expect(confirm).toHaveTextContent('bob, dana');
    await user.click(within(confirm).getByRole('button', { name: 'Delete 2' }));
    expect(await screen.findByText('Deleted 2 users')).toBeInTheDocument();
    expect(await admin.listUsers()).toEqual(['admin', 'pat', 'suzy', 'tiffany']);
  });

  it('says at the field what a new user still needs (CWBA-785)', async () => {
    const user = userEvent.setup();
    await open();
    await screen.findByRole('list', { name: 'Users' });
    await user.click(screen.getByRole('button', { name: 'New user' }));
    const dialog = screen.getByRole('dialog', { name: 'New user' });

    // Create too early: the name is marked and gets the cursor
    await user.click(within(dialog).getByRole('button', { name: 'Create' }));
    const name = within(dialog).getByLabelText('User name');
    expect(name).toHaveAttribute('aria-invalid', 'true');
    expect(name).toHaveAccessibleDescription('Enter a user name');
    expect(name).toHaveFocus();

    // a mismatch shows under Confirm password as soon as both are typed
    await user.type(name, 'dana');
    await user.type(within(dialog).getByLabelText('Password'), 'pw1');
    const confirm = within(dialog).getByLabelText('Confirm password');
    await user.type(confirm, 'pw2');
    expect(confirm).toHaveAttribute('aria-invalid', 'true');
    expect(confirm).toHaveAccessibleDescription("The passwords don't match");
    expect(name).not.toHaveAttribute('aria-invalid');
  });

  it('shows member counts, creates a role with members, and bulk-deletes roles but not built-in ones', async () => {
    const user = userEvent.setup();
    const admin = createFixtureAdminSource();
    await open(admin);
    await user.click((await adminPageLink('Roles')));
    expect(await screen.findByRole('button', { name: 'Report Author, 2 members' })).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Schedule Power User, No members' })).toBeInTheDocument();

    await user.click(screen.getByRole('button', { name: 'New role' }));
    const dialog = screen.getByRole('dialog', { name: 'New role' });
    await user.type(within(dialog).getByLabelText('Role name'), 'Auditor');
    await user.click(within(dialog).getByRole('checkbox', { name: 'pat' }));
    await user.click(within(dialog).getByRole('button', { name: 'Create' }));
    expect(await screen.findByRole('button', { name: 'Auditor, 1 member' })).toBeInTheDocument();
    expect(await admin.membersOf('Auditor')).toEqual(['pat']);

    expect(screen.getByRole('checkbox', { name: 'Select Administrator' })).toBeDisabled();
    await user.click(screen.getByRole('checkbox', { name: 'Select Auditor' }));
    await user.click(screen.getByRole('checkbox', { name: 'Select Schedule Power User' }));
    await user.click(screen.getByRole('button', { name: 'Delete 2' }));
    await user.click(within(screen.getByRole('dialog', { name: 'Delete 2 roles?' })).getByRole('button', { name: 'Delete 2' }));
    expect(await screen.findByText('Deleted 2 roles')).toBeInTheDocument();
    expect(await admin.listRoles()).toEqual(['Administrator', 'Business Analyst', 'Power User', 'Report Author']);
  });

  it('is read-only with a banner when users come from LDAP', async () => {
    const user = userEvent.setup();
    await open(createFixtureAdminSource({ authenticationType: 'ldap' }));
    expect(await screen.findByText(/come from LDAP on this server, so they are read-only/)).toBeInTheDocument();
    expect(await screen.findByRole('checkbox', { name: 'Administrator' })).toBeDisabled();
    expect(screen.queryByRole('button', { name: 'New user' })).not.toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Delete user' })).not.toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Change password' })).not.toBeInTheDocument();
    expect(screen.queryByRole('checkbox', { name: /^Select / })).not.toBeInTheDocument();
    await user.click((await adminPageLink('Roles')));
    await waitFor(() => expect(screen.queryByRole('button', { name: 'New role' })).not.toBeInTheDocument());
    expect(await screen.findByRole('checkbox', { name: 'admin' })).toBeDisabled();
  });

  it('shows a locked password sign-in and unlocks it, and locked addresses (CWBA-1105)', async () => {
    const user = userEvent.setup();
    const until = '2099-01-01T14:32:00Z';
    const admin = createFixtureAdminSource({
      signInLocks: { accounts: [{ name: 'suzy', until }], addresses: [{ address: '203.0.113.7', until }] },
    });
    await open(admin);
    const list = await screen.findByRole('list', { name: 'Users' });
    // admin, the first user, isn't locked
    expect(screen.queryByText(/Password sign-in is locked/)).not.toBeInTheDocument();

    await user.click(within(list).getByRole('button', { name: /^suzy/ }));
    const status = await screen.findByText(/Password sign-in is locked until .+ after failed attempts\. Single sign-on still works\./);
    await user.click(within(status.closest('[role="status"]') as HTMLElement).getByRole('button', { name: 'Unlock' }));
    expect(await screen.findByText('Unlocked password sign-in for suzy')).toBeInTheDocument();
    await waitFor(() => expect(screen.queryByText(/Password sign-in is locked/)).not.toBeInTheDocument());

    expect(screen.getByRole('heading', { name: 'Addresses locked after failed sign-ins' })).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: 'Unlock 203.0.113.7' }));
    expect(await screen.findByText('Unlocked sign-ins from 203.0.113.7')).toBeInTheDocument();
    await waitFor(() => expect(screen.queryByRole('heading', { name: 'Addresses locked after failed sign-ins' })).not.toBeInTheDocument());
    expect(await admin.listSignInLocks!()).toEqual({ accounts: [], addresses: [] });
  });

  it('shows no locks to a user who may not see them', async () => {
    const user = userEvent.setup();
    await open(createFixtureAdminSource({ signInLocks: null }));
    const list = await screen.findByRole('list', { name: 'Users' });
    await user.click(within(list).getByRole('button', { name: /^suzy/ }));
    await screen.findByRole('heading', { name: 'suzy' });
    expect(screen.queryByText(/Password sign-in is locked/)).not.toBeInTheDocument();
    expect(screen.queryByRole('heading', { name: 'Addresses locked after failed sign-ins' })).not.toBeInTheDocument();
  });
});
