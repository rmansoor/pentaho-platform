/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { describe, expect, it } from 'vitest';
import { screen, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { renderApp, adminPageLink } from '../../test/render-app';
import { createFixtureRepoSource } from '../../api/mock/repo-fixture';
import { createFixtureSchedulerSource } from '../../api/mock/scheduler-fixture';
import { createFixtureDataSourceSource } from '../../api/mock/datasource-fixture';
import { createFixtureAdminSource } from '../../api/mock/admin-fixture';
import { SAMPLE_ROLE, SAMPLE_USERS } from './sample-users';

const GOOD = 'violet-lantern-47';

async function open(admin = createFixtureAdminSource()) {
  await renderApp('/admin', createFixtureRepoSource(), createFixtureSchedulerSource(), createFixtureDataSourceSource(), admin);
  await screen.findByRole('list', { name: 'Users' });
  const user = userEvent.setup();
  await user.click(await adminPageLink('Maintenance'));
  await user.click(await screen.findByRole('button', { name: 'Sample users…' }));
  return screen.getByRole('dialog', { name: 'Sample users' });
}

describe('Sample users dialog (CWBA-525)', () => {
  it('shows five new users, refuses a weak password, and makes them with the one the administrator chose', async () => {
    const user = userEvent.setup();
    const admin = createFixtureAdminSource();
    const dialog = await open(admin);
    expect(within(dialog).getAllByText('New')).toHaveLength(5);
    for (const u of SAMPLE_USERS) expect(within(dialog).getByText(u.name)).toBeInTheDocument();

    // nothing is made with a weak password, and nothing is made behind the administrator's back
    await user.type(within(dialog).getByLabelText('Password for all'), 'password');
    await user.type(within(dialog).getByLabelText('Confirm password'), 'password');
    expect(within(dialog).getByRole('alert')).toHaveTextContent('Use at least 10 characters');
    expect(within(dialog).getByRole('button', { name: 'Create 5 users' })).toHaveAttribute('aria-disabled', 'true');
    await user.click(within(dialog).getByRole('button', { name: 'Create 5 users' }));
    expect(await admin.listUsers()).not.toContain('power');

    // a long, well-known one is refused too
    await user.clear(within(dialog).getByLabelText('Password for all'));
    await user.type(within(dialog).getByLabelText('Password for all'), 'Password1234!');
    expect(within(dialog).getAllByRole('alert')[0]).toHaveTextContent('That password is too well known');

    await user.clear(within(dialog).getByLabelText('Password for all'));
    await user.type(within(dialog).getByLabelText('Password for all'), GOOD);
    expect(within(dialog).getByRole('alert')).toHaveTextContent("The passwords don't match"); // the confirmation still says the old one
    await user.clear(within(dialog).getByLabelText('Confirm password'));
    await user.type(within(dialog).getByLabelText('Confirm password'), GOOD);
    await user.click(within(dialog).getByRole('button', { name: 'Create 5 users' }));

    expect(await screen.findByText('Created 5 sample users')).toBeInTheDocument();
    const users = await admin.listUsers();
    for (const u of SAMPLE_USERS) {
      expect(users).toContain(u.name);
      expect(admin.passwords.get(u.name)).toBe(GOOD);
      expect(await admin.rolesOf(u.name)).toEqual(u.roles);
    }
    expect(await admin.listRoles()).toContain(SAMPLE_ROLE);
  });

  it('can give each user a password of their own', async () => {
    const user = userEvent.setup();
    const admin = createFixtureAdminSource();
    const dialog = await open(admin);
    await user.click(within(dialog).getByRole('checkbox', { name: 'Use a different password for each user' }));
    expect(within(dialog).queryByLabelText('Password for all')).not.toBeInTheDocument();
    const own = (i: number) => `quartz-${i}-lantern-81`;
    for (const [i, u] of SAMPLE_USERS.entries()) await user.type(within(dialog).getByLabelText(`Password for ${u.name}`), own(i));
    await user.click(within(dialog).getByRole('button', { name: 'Create 5 users' }));
    expect(await screen.findByText('Created 5 sample users')).toBeInTheDocument();
    for (const [i, u] of SAMPLE_USERS.entries()) expect(admin.passwords.get(u.name)).toBe(own(i));
  });

  it('with some users there already, makes only the others and leaves the existing ones as they are', async () => {
    const user = userEvent.setup();
    const admin = createFixtureAdminSource();
    await admin.createUser('power', 'their-own-secret-1');
    const dialog = await open(admin);
    expect(within(dialog).getAllByText('New')).toHaveLength(4);
    expect(within(dialog).getByText('Already exists')).toBeInTheDocument();
    await user.type(within(dialog).getByLabelText('Password for all'), GOOD);
    await user.type(within(dialog).getByLabelText('Confirm password'), GOOD);
    await user.click(within(dialog).getByRole('button', { name: 'Create 4 users' }));
    expect(await screen.findByText('Created 4 sample users')).toBeInTheDocument();
    expect(admin.passwords.get('power')).toBe('their-own-secret-1');
    expect(admin.passwords.get('viewer')).toBe(GOOD);
  });

  it('says so when a role is missing and makes nothing', async () => {
    const user = userEvent.setup();
    const admin = createFixtureAdminSource();
    await admin.deleteRoles(['Report Author']);
    const dialog = await open(admin);
    await user.type(within(dialog).getByLabelText('Password for all'), GOOD);
    await user.type(within(dialog).getByLabelText('Confirm password'), GOOD);
    await user.click(within(dialog).getByRole('button', { name: 'Create 5 users' }));
    expect(await within(dialog).findByText("This server has no Report Author role, so the sample users can't be made.")).toBeInTheDocument();
    expect(await admin.listUsers()).not.toContain('power');
  });

  it('removes them after a question that names them', async () => {
    const user = userEvent.setup();
    const admin = createFixtureAdminSource();
    const first = await open(admin);
    await user.type(within(first).getByLabelText('Password for all'), GOOD);
    await user.type(within(first).getByLabelText('Confirm password'), GOOD);
    await user.click(within(first).getByRole('button', { name: 'Create 5 users' }));
    await screen.findByText('Created 5 sample users');

    await user.click(screen.getByRole('button', { name: 'Sample users…' }));
    const dialog = await screen.findByRole('dialog', { name: 'Sample users' });
    expect(within(dialog).getAllByText('Already exists')).toHaveLength(5);
    expect(within(dialog).getByText(/All the sample users exist already/)).toBeInTheDocument();
    expect(within(dialog).queryByLabelText('Password for all')).not.toBeInTheDocument();
    await user.click(within(dialog).getByRole('button', { name: 'Remove sample users' }));
    const ask = await screen.findByRole('dialog', { name: 'Remove the sample users?' });
    expect(ask).toHaveTextContent('power, analyst, author, viewer, regional');
    await user.click(within(ask).getByRole('button', { name: 'Remove sample users' }));
    expect(await screen.findByText('Removed 5 sample users')).toBeInTheDocument();
    expect(await admin.listUsers()).toEqual(expect.not.arrayContaining(SAMPLE_USERS.map((u) => u.name)));
    expect(await admin.listRoles()).not.toContain(SAMPLE_ROLE);
  });
});
