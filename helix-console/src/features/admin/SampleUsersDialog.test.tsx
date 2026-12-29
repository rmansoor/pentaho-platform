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
import type { SamplePackage } from '../../api/sample-packages';

const GOOD = 'violet-lantern-47';

/** As packages.properties has them (CWBA-1123): every package lists the generic users; Meridian adds its data roles. */
const generic = (business: string, id: string): SamplePackage => ({
  id,
  version: '1.0.0',
  business,
  sampleUsers: [
    { name: 'power', roles: ['Power User'] },
    { name: 'analyst', roles: ['Business Analyst'] },
    { name: 'author', roles: ['Report Author'] },
    { name: 'viewer', roles: [] },
  ],
});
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
const SAAS = generic('Flowboard SaaS', 'samples-flowboard-saas');
const RETAIL = generic('Retail', 'samples-retail');
/** The roles Meridian's package makes at the start (the server's importer, not the dialog). */
const MERIDIAN_ROLES = ['Regional Manager West', 'Regional Manager Midwest', 'Finance', 'Board', 'Regional Analyst'];

/** A server with those samples packages installed, and the roles their importer made. */
async function adminWith(samplePackages: SamplePackage[], packageRoles: string[] = MERIDIAN_ROLES) {
  const admin = createFixtureAdminSource({ samplePackages });
  for (const r of packageRoles) await admin.createRole(r);
  return admin;
}

async function maintenance(admin: ReturnType<typeof createFixtureAdminSource>) {
  await renderApp('/admin', createFixtureRepoSource(), createFixtureSchedulerSource(), createFixtureDataSourceSource(), admin);
  await screen.findByRole('list', { name: 'Users' });
  const user = userEvent.setup();
  await user.click(await adminPageLink('Maintenance'));
  return user;
}

async function open(admin: ReturnType<typeof createFixtureAdminSource>) {
  const user = await maintenance(admin);
  await user.click(await screen.findByRole('button', { name: 'Sample users…' }));
  return screen.getByRole('dialog', { name: 'Sample users' });
}

async function createAll(dialog: HTMLElement, count: number) {
  const user = userEvent.setup();
  await user.type(within(dialog).getByLabelText('Password for all'), GOOD);
  await user.type(within(dialog).getByLabelText('Confirm password'), GOOD);
  await user.click(within(dialog).getByRole('button', { name: `Create ${count} users` }));
  await screen.findByText(`Created ${count} sample users`);
}

describe('Sample users dialog (CWBA-525, CWBA-1123)', () => {
  it('is not offered when no samples package is installed', async () => {
    await maintenance(createFixtureAdminSource());
    expect(await screen.findByRole('heading', { name: 'Automatic clean-up' })).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Sample users…' })).not.toBeInTheDocument();
  });

  it('with one package, offers its four users and gives them its roles only', async () => {
    const admin = createFixtureAdminSource({ samplePackages: [RETAIL] });
    const rolesBefore = await admin.listRoles();
    const dialog = await open(admin);
    expect(within(dialog).getAllByText('New')).toHaveLength(4);
    expect(within(dialog).queryByText('regional')).not.toBeInTheDocument();
    expect(dialog).toHaveTextContent('from the installed samples packages (Retail)');
    await createAll(dialog, 4);
    expect(await admin.rolesOf('power')).toEqual(['Power User']);
    expect(await admin.rolesOf('viewer')).toEqual([]);
    expect(await admin.listRoles()).toEqual(rolesBefore);           // the dialog makes no role
  });

  it('with three packages, offers each user once with the roles of all of them', async () => {
    const admin = await adminWith([SAAS, MERIDIAN, RETAIL]);
    const rolesBefore = await admin.listRoles();
    const dialog = await open(admin);
    expect(within(dialog).getAllByText('New')).toHaveLength(5);
    expect(dialog).toHaveTextContent('(Flowboard SaaS, Meridian Health, Retail)');
    expect(within(dialog).getByText(/Power User, Regional Manager West/)).toBeInTheDocument();
    await createAll(dialog, 5);
    expect(await admin.rolesOf('power')).toEqual(['Power User', 'Regional Manager West']);
    expect(await admin.rolesOf('analyst')).toEqual(['Business Analyst', 'Regional Manager Midwest']);
    expect(await admin.rolesOf('author')).toEqual(['Report Author', 'Finance']);
    expect(await admin.rolesOf('regional')).toEqual(['Regional Analyst']);
    expect(admin.passwords.get('regional')).toBe(GOOD);
    expect(await admin.listRoles()).toEqual(rolesBefore);
  });

  it('refuses a weak password and makes nothing behind the administrator’s back', async () => {
    const user = userEvent.setup();
    const admin = await adminWith([MERIDIAN]);
    const dialog = await open(admin);
    await user.type(within(dialog).getByLabelText('Password for all'), 'password');
    await user.type(within(dialog).getByLabelText('Confirm password'), 'password');
    expect(within(dialog).getByRole('alert')).toHaveTextContent('Use at least 10 characters');
    expect(within(dialog).getByRole('button', { name: 'Create 5 users' })).toHaveAttribute('aria-disabled', 'true');
    await user.click(within(dialog).getByRole('button', { name: 'Create 5 users' }));
    expect(await admin.listUsers()).not.toContain('power');
    await user.clear(within(dialog).getByLabelText('Password for all'));
    await user.type(within(dialog).getByLabelText('Password for all'), 'Password1234!');
    expect(within(dialog).getAllByRole('alert')[0]).toHaveTextContent('That password is too well known');
  });

  it('can give each user a password of their own', async () => {
    const user = userEvent.setup();
    const admin = await adminWith([MERIDIAN]);
    const dialog = await open(admin);
    await user.click(within(dialog).getByRole('checkbox', { name: 'Use a different password for each user' }));
    const own = (i: number) => `quartz-${i}-lantern-81`;
    for (const [i, u] of MERIDIAN.sampleUsers.entries()) await user.type(within(dialog).getByLabelText(`Password for ${u.name}`), own(i));
    await user.click(within(dialog).getByRole('button', { name: 'Create 5 users' }));
    expect(await screen.findByText('Created 5 sample users')).toBeInTheDocument();
    for (const [i, u] of MERIDIAN.sampleUsers.entries()) expect(admin.passwords.get(u.name)).toBe(own(i));
  });

  it('with some users there already, makes only the others and leaves the existing ones as they are', async () => {
    const admin = await adminWith([MERIDIAN]);
    await admin.createUser('power', 'their-own-secret-1');
    const dialog = await open(admin);
    expect(within(dialog).getAllByText('New')).toHaveLength(4);
    expect(within(dialog).getByText('Already exists')).toBeInTheDocument();
    await createAll(dialog, 4);
    expect(admin.passwords.get('power')).toBe('their-own-secret-1');
    expect(admin.passwords.get('viewer')).toBe(GOOD);
  });

  it('says so when a package’s role is missing (a read-only user store) and makes nothing', async () => {
    const user = userEvent.setup();
    const admin = await adminWith([MERIDIAN], MERIDIAN_ROLES.filter((r) => r !== 'Finance'));
    const dialog = await open(admin);
    await user.type(within(dialog).getByLabelText('Password for all'), GOOD);
    await user.type(within(dialog).getByLabelText('Confirm password'), GOOD);
    await user.click(within(dialog).getByRole('button', { name: 'Create 5 users' }));
    expect(await within(dialog).findByText(/This server has no Finance role, so the sample users can't be made/)).toBeInTheDocument();
    expect(await admin.listUsers()).not.toContain('power');
    expect(await admin.listRoles()).not.toContain('Finance');
  });

  it('removes the users after a question that names them, and leaves the packages’ roles', async () => {
    const user = userEvent.setup();
    const admin = await adminWith([MERIDIAN]);
    await createAll(await open(admin), 5);
    await user.click(screen.getByRole('button', { name: 'Sample users…' }));
    const dialog = await screen.findByRole('dialog', { name: 'Sample users' });
    expect(within(dialog).getAllByText('Already exists')).toHaveLength(5);
    await user.click(within(dialog).getByRole('button', { name: 'Remove sample users' }));
    const ask = await screen.findByRole('dialog', { name: 'Remove the sample users?' });
    expect(ask).toHaveTextContent('power, analyst, author, viewer, regional');
    expect(ask).toHaveTextContent("a samples package's roles go with the package");
    await user.click(within(ask).getByRole('button', { name: 'Remove sample users' }));
    expect(await screen.findByText('Removed 5 sample users')).toBeInTheDocument();
    expect(await admin.listUsers()).toEqual(expect.not.arrayContaining(MERIDIAN.sampleUsers.map((u) => u.name)));
    for (const r of MERIDIAN_ROLES) expect(await admin.listRoles()).toContain(r);
  });

  it('describes a user it has no text of its own for by its packages', async () => {
    const dialog = await open(createFixtureAdminSource({ samplePackages: [{ ...RETAIL, sampleUsers: [{ name: 'auditor', roles: [] }] }] }));
    expect(within(dialog).getByText('A sample user of Retail')).toBeInTheDocument();
  });
});
