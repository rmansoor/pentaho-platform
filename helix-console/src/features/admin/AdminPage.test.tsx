/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { describe, expect, it } from 'vitest';
import { act, cleanup, fireEvent, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { renderApp, adminPageLink } from '../../test/render-app';
import { createFixtureRepoSource } from '../../api/mock/repo-fixture';
import { createFixtureSchedulerSource } from '../../api/mock/scheduler-fixture';
import { createFixtureDataSourceSource } from '../../api/mock/datasource-fixture';
import { createFixtureAdminSource, SAMPLE_SSO_USERS } from '../../api/mock/admin-fixture';
import { encodePassword } from '../../api/admin';
import { createFixtureDatasetSource } from '../../api/mock/dataset-fixture';
import { createFixturePluginMenuSource, TRAY_ADMIN_OVERLAY } from '../../api/mock/plugin-menu-fixture';

function open(admin = createFixtureAdminSource()) {
  return renderApp('/admin', createFixtureRepoSource(), createFixtureSchedulerSource(), createFixtureDataSourceSource(), admin);
}

describe('Administration: users', () => {
  it('lists users and shows the selected user’s roles', async () => {
    await open();
    const list = await screen.findByRole('list', { name: 'Users' });
    expect(within(list).getAllByRole('button').map((b) => b.textContent)).toEqual(['admin', 'bob', 'pat', 'suzy', 'tiffany']);
    expect(await screen.findByRole('heading', { level: 2, name: 'admin' })).toBeInTheDocument();
    expect(await screen.findByRole('checkbox', { name: 'Administrator' })).toBeChecked();
    expect(screen.getByRole('checkbox', { name: 'Power User' })).not.toBeChecked();
  });

  it('gives and removes a role', async () => {
    const user = userEvent.setup();
    const admin = createFixtureAdminSource();
    await open(admin);
    await user.click(await screen.findByRole('button', { name: 'suzy' }));
    const reportAuthor = await screen.findByRole('checkbox', { name: 'Report Author' });

    await user.click(reportAuthor);
    expect(await screen.findByText('Gave suzy the Report Author role')).toBeInTheDocument();
    expect(await admin.rolesOf('suzy')).toEqual(['Power User', 'Report Author']);

    await user.click(screen.getByRole('checkbox', { name: 'Power User' }));
    await waitFor(async () => expect(await admin.rolesOf('suzy')).toEqual(['Report Author']));
  });

  it('creates a user, checking the passwords match', async () => {
    const user = userEvent.setup();
    const admin = createFixtureAdminSource();
    await open(admin);
    await user.click(await screen.findByRole('button', { name: 'New user' }));
    const dialog = screen.getByRole('dialog', { name: 'New user' });

    await user.type(within(dialog).getByLabelText('User name'), 'carol');
    await user.type(within(dialog).getByLabelText('Password'), 's3cret!');
    await user.type(within(dialog).getByLabelText('Confirm password'), 'other');
    expect(within(dialog).getByText("The passwords don't match")).toBeInTheDocument();
    expect(within(dialog).getByRole('button', { name: 'Create' })).toHaveAttribute('aria-disabled', 'true');

    await user.clear(within(dialog).getByLabelText('Confirm password'));
    await user.type(within(dialog).getByLabelText('Confirm password'), 's3cret!');
    await user.click(within(dialog).getByRole('button', { name: 'Create' }));

    expect(await screen.findByText('Created user carol')).toBeInTheDocument();
    expect(await screen.findByRole('heading', { level: 2, name: 'carol' })).toBeInTheDocument();
    expect(admin.passwords.get('carol')).toBe('s3cret!');
  });

  // CWBA-951
  it('says which characters a new user name may use, and creates nothing until it is fixed', async () => {
    const user = userEvent.setup();
    const admin = createFixtureAdminSource();
    await open(admin);
    await user.click(await screen.findByRole('button', { name: 'New user' }));
    const dialog = screen.getByRole('dialog', { name: 'New user' });
    await user.type(within(dialog).getByLabelText('User name'), "o'brien");
    expect(within(dialog).getByText(/A user name may use only letters, digits and/)).toBeInTheDocument();
    expect(within(dialog).getByText(/apostrophes \(\'\)/)).toBeInTheDocument();
    await user.type(within(dialog).getByLabelText('Password'), 's3cret!');
    await user.type(within(dialog).getByLabelText('Confirm password'), 's3cret!');
    await user.click(within(dialog).getByRole('button', { name: 'Create' }));
    expect(await admin.listUsers()).not.toContain("o'brien");

    await user.clear(within(dialog).getByLabelText('User name'));
    await user.type(within(dialog).getByLabelText('User name'), 'o.brien@corp.com');
    expect(within(dialog).queryByText(/A user name may use only/)).toBeNull();
  });

  it('shows a user or role name with markup as text', async () => {
    const admin = createFixtureAdminSource();
    await admin.createUser('<img src=x onerror=alert(1)>', 'x');
    await admin.createRole('<b>bold</b>');
    await open(admin);
    const container = document.body;
    expect(await screen.findByRole('button', { name: '<img src=x onerror=alert(1)>' })).toBeInTheDocument();
    expect(container.querySelector('img[src="x"]')).toBeNull();
    await userEvent.setup().click(await adminPageLink('Roles'));
    expect(await screen.findByRole('button', { name: /^<b>bold<\/b>/ })).toBeInTheDocument();
    expect(container.querySelector('b')).toBeNull();
  });

  it('changes a password only with the administrator’s own password', async () => {
    const user = userEvent.setup();
    const admin = createFixtureAdminSource();
    await open(admin);
    await user.click(await screen.findByRole('button', { name: 'bob' }));
    await user.click(screen.getByRole('button', { name: 'Change password' }));
    const dialog = screen.getByRole('dialog', { name: 'Change password for bob' });

    await user.type(within(dialog).getByLabelText('New password'), 'newpass');
    await user.type(within(dialog).getByLabelText('Confirm new password'), 'newpass');
    await user.type(within(dialog).getByLabelText('Your password'), 'wrong');
    await user.click(within(dialog).getByRole('button', { name: 'Change password' }));
    expect(await screen.findByText('The administrator password is incorrect.')).toBeInTheDocument();
    expect(screen.getByRole('dialog', { name: 'Change password for bob' })).toBeInTheDocument();

    await user.clear(within(dialog).getByLabelText('Your password'));
    await user.type(within(dialog).getByLabelText('Your password'), 'password');
    await user.click(within(dialog).getByRole('button', { name: 'Change password' }));
    expect(await screen.findByText('Changed the password for bob')).toBeInTheDocument();
    expect(admin.passwords.get('bob')).toBe('newpass');
  });

  it('deletes a user after confirming', async () => {
    const user = userEvent.setup();
    await open();
    await user.click(await screen.findByRole('button', { name: 'tiffany' }));
    await user.click(screen.getByRole('button', { name: 'Delete user' }));
    await user.click(within(screen.getByRole('dialog', { name: 'Delete user tiffany?' })).getByRole('button', { name: 'Delete user' }));

    expect(await screen.findByText('Deleted user tiffany')).toBeInTheDocument();
    await waitFor(() => expect(within(screen.getByRole('list', { name: 'Users' })).queryByRole('button', { name: 'tiffany' })).not.toBeInTheDocument());
  });
});

describe('Administration: roles', () => {
  it('shows members, adds one, and locks Administrator', async () => {
    const user = userEvent.setup();
    const admin = createFixtureAdminSource();
    await open(admin);
    await user.click((await adminPageLink('Roles')));
    await user.click(await screen.findByRole('button', { name: /^Report Author/ }));

    expect(await screen.findByRole('checkbox', { name: 'bob' })).toBeChecked();
    await user.click(screen.getByRole('checkbox', { name: 'suzy' }));
    expect(await screen.findByText('Added suzy to Report Author')).toBeInTheDocument();
    expect(await admin.membersOf('Report Author')).toEqual(['bob', 'suzy', 'tiffany']);

    // Built-in roles are locked (ROL-04).
    await user.click(screen.getByRole('button', { name: /^Administrator/ }));
    expect(await screen.findByText('Built-in role: it can’t be deleted')).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Delete role' })).not.toBeInTheDocument();
    expect(screen.getByRole('checkbox', { name: 'Select Administrator' })).toBeDisabled();
  });

  it('creates a role', async () => {
    const user = userEvent.setup();
    await open();
    await user.click((await adminPageLink('Roles')));
    await user.click(await screen.findByRole('button', { name: 'New role' }));
    const dialog = screen.getByRole('dialog', { name: 'New role' });
    await user.type(within(dialog).getByLabelText('Role name'), 'Auditor');
    await user.click(within(dialog).getByRole('button', { name: 'Create' }));
    expect(await screen.findByText('Created role Auditor')).toBeInTheDocument();
    expect(await screen.findByRole('heading', { level: 2, name: 'Auditor' })).toBeInTheDocument();
  });

  // CWBA-951
  it('says which characters a new role name may use', async () => {
    const user = userEvent.setup();
    await open();
    await user.click((await adminPageLink('Roles')));
    await user.click(await screen.findByRole('button', { name: 'New role' }));
    const dialog = screen.getByRole('dialog', { name: 'New role' });
    await user.type(within(dialog).getByLabelText('Role name'), 'R&D');
    expect(within(dialog).getByText(/A role name may use only letters, digits, spaces/)).toBeInTheDocument();
    await user.clear(within(dialog).getByLabelText('Role name'));
    await user.type(within(dialog).getByLabelText('Role name'), 'Sales (EMEA)');
    expect(within(dialog).queryByText(/A role name may use only/)).toBeNull();
  });
});

describe('encodePassword', () => {
  it('sends passwords as ENC: base64, UTF-8 safe', () => {
    expect(encodePassword('password')).toBe(`ENC:${btoa('password')}`);
    expect(encodePassword('pässwörd')).toBe('ENC:cMOkc3N3w7ZyZA==');
  });
});

describe('Administration: single sign-on users', () => {
  it('shows no SSO list without the SSO plugin', async () => {
    await open();
    await screen.findByRole('list', { name: 'Users' });
    expect(screen.queryByRole('list', { name: 'Single sign-on users' })).not.toBeInTheDocument();
  });

  it('lists SSO users and shows one read-only', async () => {
    const user = userEvent.setup();
    await open(createFixtureAdminSource({ sso: SAMPLE_SSO_USERS }));
    const list = await screen.findByRole('list', { name: 'Single sign-on users' });
    expect(within(list).getAllByRole('button').map((b) => b.textContent)).toEqual(['alice', 'carol']);

    await user.click(within(list).getByRole('button', { name: 'alice' }));
    expect(await screen.findByRole('heading', { level: 2, name: 'alice' })).toBeInTheDocument();
    expect(screen.getByText('Signs in through keycloak')).toBeInTheDocument();
    expect(screen.getByText('alice@example.test')).toBeInTheDocument();
    expect(screen.queryByText('Entra tenant ID')).not.toBeInTheDocument();
    const roles = screen.getByRole('region', { name: 'Roles' });
    expect(within(roles).getAllByRole('listitem').map((li) => li.textContent)).toEqual(['Business Analyst', 'Authenticated']);
    // read-only: no role checkboxes, no password change
    expect(screen.queryByRole('checkbox', { name: 'Power User' })).not.toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Change password' })).not.toBeInTheDocument();

    // back to a local user
    await user.click(within(screen.getByRole('list', { name: 'Users' })).getByRole('button', { name: 'suzy' }));
    expect(await screen.findByRole('heading', { level: 2, name: 'suzy' })).toBeInTheDocument();
    expect(await screen.findByRole('checkbox', { name: 'Power User' })).toBeChecked();
  });

  it('shows the Entra account an SSO user is bound to', async () => {
    const user = userEvent.setup();
    const tenantId = '72f988bf-86f1-41af-91ab-2d7cd011db47';
    const objectId = '11111111-aaaa-4aaa-8aaa-000000000001';
    await open(createFixtureAdminSource({ sso: [{ ...SAMPLE_SSO_USERS[0]!, name: 'eva', idp: 'entra', tenantId, objectId }] }));
    await user.click(within(await screen.findByRole('list', { name: 'Single sign-on users' })).getByRole('button', { name: 'eva' }));
    expect(await screen.findByText('Entra tenant ID')).toBeInTheDocument();
    expect(screen.getByText(tenantId)).toBeInTheDocument();
    expect(screen.getByText(objectId)).toBeInTheDocument();
  });

  it('removes an SSO user after confirming', async () => {
    const user = userEvent.setup();
    const admin = createFixtureAdminSource({ sso: SAMPLE_SSO_USERS });
    await open(admin);
    await user.click(within(await screen.findByRole('list', { name: 'Single sign-on users' })).getByRole('button', { name: 'carol' }));
    await user.click(await screen.findByRole('button', { name: 'Remove' }));
    const dialog = screen.getByRole('dialog', { name: 'Remove carol?' });
    await user.click(within(dialog).getByRole('button', { name: 'Remove' }));

    expect(await screen.findByText('Removed carol')).toBeInTheDocument();
    expect((await admin.listSsoUsers())?.map((u) => u.name)).toEqual(['alice']);
    await waitFor(() =>
      expect(within(screen.getByRole('list', { name: 'Single sign-on users' })).getAllByRole('button').map((b) => b.textContent)).toEqual(['alice']),
    );
    expect(await screen.findByRole('heading', { level: 2, name: 'admin' })).toBeInTheDocument();
  });
});

describe('Administration: panels from plugins', () => {
  it('shows a plugin\'s admin panel as a page, in a frame, with Pipeline runs', async () => {
    const user = userEvent.setup();
    await renderApp(
      '/admin',
      createFixtureRepoSource(),
      createFixtureSchedulerSource(),
      createFixtureDataSourceSource(),
      createFixtureAdminSource(),
      createFixtureDatasetSource(),
      createFixturePluginMenuSource([TRAY_ADMIN_OVERLAY]),
    );
    await adminPageLink('Tray');
    // Tray runs pipelines: it sits with Pipeline runs
    const nav = screen.getByRole('navigation', { name: 'Administration pages' });
    expect(within(nav).getAllByRole('button').map((b) => b.textContent)).toEqual(
      ['Users', 'Roles', 'Permissions', 'Tokens for scripts', 'Audit', 'Pipeline runs', 'Tray', 'Connections', 'Data storage', 'AI providers', 'Mail server', 'License', 'Branding', 'Maintenance', 'Installed plugins', 'Plugins from the portal'],
    );

    await user.click((await adminPageLink('Tray')));
    const frame = await screen.findByTitle('Tray');
    expect(frame.tagName).toBe('IFRAME');
    expect(frame).toHaveAttribute('src', '/pentaho/content/helix-tray/resources/web/index.html');

    await user.click((await adminPageLink('Users')));
    expect(screen.queryByTitle('Tray')).not.toBeInTheDocument();
  });

  describe('in the address (CWDI-246)', () => {
    const openAt = (path: string, overlays = [TRAY_ADMIN_OVERLAY]) =>
      renderApp(
        path,
        createFixtureRepoSource(),
        createFixtureSchedulerSource(),
        createFixtureDataSourceSource(),
        createFixtureAdminSource(),
        createFixtureDatasetSource(),
        createFixturePluginMenuSource(overlays),
      );
    /** Stands in for the plugin's page, which jsdom doesn't load. */
    const pageIn = (frame: HTMLElement, hash: string) => {
      const page = Object.assign(new EventTarget(), { location: { hash } });
      Object.defineProperty(frame, 'contentWindow', { value: page, configurable: true });
      fireEvent.load(frame);
      return (next: string) =>
        act(() => {
          page.location.hash = next;
          page.dispatchEvent(new Event('hashchange'));
        });
    };

    it('opens the tab and the place inside the plugin panel', async () => {
      await openAt('/admin?tab=plugin%3Ahelix-tray&at=%2Fworkers%2Fw1%2Fruns%2Fc1');
      const frame = await screen.findByTitle('Tray');
      expect(frame).toHaveAttribute('src', '/pentaho/content/helix-tray/resources/web/index.html#/workers/w1/runs/c1');
      expect((await adminPageLink('Tray'))).toHaveAttribute('aria-current', 'page');
    });

    it('follows the panel without loading it again, and forgets its place on another tab', async () => {
      const user = userEvent.setup();
      const { router } = await openAt('/admin');
      await user.click(await adminPageLink('Tray'));
      await waitFor(() => expect(router.state.location.search).toEqual({ tab: 'plugin:helix-tray' }));
      const frame = screen.getByTitle('Tray');
      const steps = router.history.length;
      const go = pageIn(frame, '');
      go('#/workers/w1');
      await waitFor(() => expect(router.state.location.search).toEqual({ tab: 'plugin:helix-tray', at: '/workers/w1' }));
      go('#/runs/w1/c1');
      await waitFor(() => expect(router.state.location.search).toEqual({ tab: 'plugin:helix-tray', at: '/runs/w1/c1' }));
      expect(screen.getByTitle('Tray')).toBe(frame);
      expect(frame.getAttribute('src')).not.toContain('#');
      // The page makes the history steps; the console adds none of its own.
      expect(router.history.length).toBe(steps);

      await user.click((await adminPageLink('Users')));
      await waitFor(() => expect(router.state.location.search).toEqual({}));
    });

    it('says so when the panel in the address is not there, and ignores a tab it does not know', async () => {
      await openAt('/admin?tab=plugin%3Agone', []);
      expect(await screen.findByRole('alert')).toBeInTheDocument();
      cleanup();
      const { router } = await openAt('/admin?tab=nonsense');
      expect(await adminPageLink('Users')).toHaveAttribute('aria-current', 'page');
      await waitFor(() => expect(router.state.location.search).toEqual({}));
    });
  });

  it('has no plugin tabs when no plugin declares one', async () => {
    await open();
    await adminPageLink('Users');
    expect(screen.queryByRole('button', { name: 'Tray' })).not.toBeInTheDocument();
  });
});
