import { describe, expect, it } from 'vitest';
import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { renderApp } from '../../test/render-app';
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
    await user.click(screen.getByRole('tab', { name: 'Roles' }));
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
    await user.click(screen.getByRole('tab', { name: 'Roles' }));
    await waitFor(() => expect(screen.queryByRole('button', { name: 'New role' })).not.toBeInTheDocument());
    expect(await screen.findByRole('checkbox', { name: 'admin' })).toBeDisabled();
  });
});
