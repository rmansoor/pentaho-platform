/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { describe, expect, it } from 'vitest';
import { fireEvent, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { renderApp, adminPageLink } from '../../test/render-app';
import { createFixtureRepoSource } from '../../api/mock/repo-fixture';
import { createFixtureSchedulerSource } from '../../api/mock/scheduler-fixture';
import { createFixtureDataSourceSource } from '../../api/mock/datasource-fixture';
import { createFixtureAdminSource } from '../../api/mock/admin-fixture';
import { parseRolePermissions } from '../../api/admin';
import { groupPermissions } from './PermissionsTab';

describe('Permissions', () => {
  it('shows a roles × permissions matrix, locks immutable roles, and saves one role per change', async () => {
    const user = userEvent.setup();
    const admin = createFixtureAdminSource();
    await renderApp('/admin', createFixtureRepoSource(), createFixtureSchedulerSource(), createFixtureDataSourceSource(), admin);
    await user.click(await adminPageLink('Permissions'));
    const table = await screen.findByRole('table', { name: 'Permissions by role' });

    expect(within(table).getByRole('columnheader', { name: 'Schedule Content' })).toBeInTheDocument();
    expect(within(table).getByRole('checkbox', { name: 'Administer Security for Administrator' })).toBeDisabled();
    // Roles with no assignment yet still appear, with nothing granted.
    expect(within(table).getByRole('checkbox', { name: 'Read Content for Report Author' })).not.toBeChecked();

    await user.click(within(table).getByRole('checkbox', { name: 'Schedule Content for Business Analyst' }));
    expect(await screen.findByText('Saved permissions for Business Analyst')).toBeInTheDocument();
    const perms = await admin.getRolePermissions();
    expect(perms.roles.find((r) => r.name === 'Business Analyst')?.granted).toEqual(['org.pentaho.security.publish', 'org.pentaho.scheduler.manage']);
    await waitFor(() => expect(within(table).getByRole('checkbox', { name: 'Schedule Content for Business Analyst' })).toBeChecked());
  });

  it('groups the columns, explains each one, and explains SysAdmin (CWBA-785 AD2)', async () => {
    const user = userEvent.setup();
    await renderApp('/admin', createFixtureRepoSource(), createFixtureSchedulerSource(), createFixtureDataSourceSource(), createFixtureAdminSource());
    await user.click(await adminPageLink('Permissions'));
    const table = await screen.findByRole('table', { name: 'Permissions by role' });

    const [groupRow, columnRow] = within(table).getAllByRole('row');
    const groups = within(groupRow!).getAllByRole('columnheader').map((h) => [h.textContent, h.getAttribute('colspan')]);
    expect(groups).toEqual([
      ['Role', null],
      ['Content', '5'],
      ['Data', '4'],
      ['Administration', '4'],
    ]);
    expect(within(columnRow!).getAllByRole('columnheader').map((h) => within(h).getByRole('button').textContent)).toEqual([
      'Read Content', 'Create Content', 'Execute', 'Schedule Content', 'Publish Content',
      'Manage Data Sources', 'Certify Datasets', 'Write Report Queries', 'Use Shared Connections',
      'Administer Security', 'Execute Schedules', 'Manage Plugins', 'Manage Branding',
    ]);

    // each column name explains itself on hover and on focus
    const execute = within(table).getByRole('button', { name: 'Execute' });
    expect(execute).toHaveAccessibleDescription('Run pipelines (transformations and jobs), directly or on a schedule.');
    await user.click(execute);
    expect(await screen.findByRole('tooltip')).toHaveTextContent('Run pipelines');

    // the role column stays put while the table scrolls sideways
    expect(within(table).getByRole('rowheader', { name: /Business Analyst/ })).toHaveClass('sticky', 'left-0');

    // SysAdmin isn't a role people get: it says what it is
    expect(within(table).getByRole('rowheader', { name: /SysAdmin/ })).toHaveTextContent("The server's own account");
    expect(screen.getByText(/SysAdmin is the role of the server's own system account/)).toBeInTheDocument();
    expect(within(table).getByRole('checkbox', { name: 'Read Content for SysAdmin' })).toBeDisabled();
  });

  it('shows a shadow while there is more of the table to the right', async () => {
    const user = userEvent.setup();
    await renderApp('/admin');
    await user.click(await adminPageLink('Permissions'));
    await screen.findByRole('table', { name: 'Permissions by role' });
    const scroller = screen.getByTestId('permissions-scroll');
    const size = (scrollWidth: number, clientWidth: number, scrollLeft: number) => {
      Object.defineProperty(scroller, 'scrollWidth', { configurable: true, value: scrollWidth });
      Object.defineProperty(scroller, 'clientWidth', { configurable: true, value: clientWidth });
      scroller.scrollLeft = scrollLeft;
      fireEvent.scroll(scroller);
    };
    expect(screen.queryByTestId('permissions-more')).not.toBeInTheDocument();
    size(1200, 790, 0);
    expect(await screen.findByTestId('permissions-more')).toBeInTheDocument();
    size(1200, 790, 410);
    await waitFor(() => expect(screen.queryByTestId('permissions-more')).not.toBeInTheDocument());
    // scrolled: the role column casts a shadow over the columns passing under it
    expect(screen.getByRole('rowheader', { name: /Business Analyst/ }).className).toMatch(/shadow-/);
  });

  it('lists the pages in their groups (CWBA-786)', async () => {
    await renderApp('/admin');
    const nav = await screen.findByRole('navigation', { name: 'Administration pages' });
    const groups = within(nav).getAllByRole('heading', { level: 2 }).map((h) => [h.textContent, [...h.nextElementSibling!.querySelectorAll('button')].map((b) => b.textContent)]);
    expect(groups).toEqual([
      ['People & access', ['Users', 'Roles', 'Permissions', 'Tokens for scripts', 'Audit']],
      ['Data & pipelines', ['Pipeline runs', 'Connections', 'Data storage', 'AI providers']],
      ['Server', ['Mail server', 'License', 'Branding', 'Maintenance']],
      ['Plugins', ['Installed plugins', 'Plugins from the portal']],
    ]);
  });
});

describe('parseRolePermissions', () => {
  it('reads the live map, single values, and adds roles that have no assignment', () => {
    const parsed = parseRolePermissions(
      {
        assignments: { roleName: 'Authenticated', logicalRoles: 'org.pentaho.repository.read', immutable: false },
        localizedRoleNames: [{ roleName: 'org.pentaho.repository.read', localizedName: 'Read Content' }],
      },
      ['Authenticated', 'Anonymous'],
    );
    expect(parsed.permissions).toEqual([{ id: 'org.pentaho.repository.read', label: 'Read Content' }]);
    expect(parsed.roles).toEqual([
      { name: 'Anonymous', granted: [], immutable: false },
      { name: 'Authenticated', granted: ['org.pentaho.repository.read'], immutable: false },
    ]);
  });

  it('marks a locked role that is not among the roles as the system role', () => {
    const parsed = parseRolePermissions(
      {
        assignments: [
          { roleName: 'Administrator', logicalRoles: [], immutable: true },
          { roleName: 'SysAdmin', logicalRoles: [], immutable: 'true' },
        ],
      },
      ['Administrator', 'Authenticated'],
    );
    expect(parsed.roles.map((r) => [r.name, r.system ?? false])).toEqual([
      ['Administrator', false],
      ['SysAdmin', true],
      ['Authenticated', false],
    ]);
    // without the list of roles nothing is marked
    expect(parseRolePermissions({ assignments: { roleName: 'SysAdmin', immutable: true } }).roles[0]!.system).toBeUndefined();
  });

  // CWBA-852: the server sends each permission's description in the user's language
  it('keeps the description the server sends, and none when it is empty or missing', () => {
    const parsed = parseRolePermissions({
      localizedRoleNames: [
        { roleName: 'com.example.reports.share', localizedName: 'Share Reports', description: ' Share reports with other users. ' },
        { roleName: 'org.example.none', localizedName: 'No text', description: '' },
        { roleName: 'org.pentaho.repository.read', localizedName: 'Read Content' },
      ],
    });
    expect(parsed.permissions).toEqual([
      { id: 'com.example.reports.share', label: 'Share Reports', description: 'Share reports with other users.' },
      { id: 'org.example.none', label: 'No text' },
      { id: 'org.pentaho.repository.read', label: 'Read Content' },
    ]);
  });
});

describe('groupPermissions', () => {
  it("explains a plugin's permission with the server's text, and the platform's own with the console's", () => {
    const groups = groupPermissions([
      { id: 'org.pentaho.repository.execute', label: 'Execute', description: 'Allows execution of transformations.' },
      { id: 'com.example.reports.share', label: 'Share Reports', description: 'Share reports with other users.' },
      { id: 'org.example.none', label: 'No text' },
    ]);
    const help = Object.fromEntries(groups.flatMap((g) => g.permissions.map((p) => [p.id, p.help])));
    expect(help).toEqual({
      'org.pentaho.repository.execute': 'Run pipelines (transformations and jobs), directly or on a schedule.',
      'com.example.reports.share': 'Share reports with other users.',
      'org.example.none': undefined,
    });
    expect(groups.map((g) => g.group)).toEqual(['content', 'other']);
  });

  it("puts a plugin's permissions in a group of their own, named after the plugin, before Other (CWBA-1114)", () => {
    const pipelines = { id: 'studio-pipelines', name: 'Studio Pipelines' };
    const groups = groupPermissions([
      { id: 'org.pentaho.repository.read', label: 'Read Content' },
      { id: 'pipelines.design', label: 'Design pipelines', description: 'Create and change pipelines.', plugin: pipelines },
      { id: 'org.example.none', label: 'No text' },
      { id: 'pipelines.use', label: 'Use pipelines', plugin: pipelines },
      { id: 'analysis.use', label: 'Use analyses', plugin: { id: 'analytics-studio', name: 'Analytics Studio' } },
    ]);
    expect(groups.map((g) => [g.group, g.label, g.permissions.map((p) => p.id)])).toEqual([
      ['content', 'Content', ['org.pentaho.repository.read']],
      ['plugin:analytics-studio', 'Analytics Studio', ['analysis.use']],
      ['plugin:studio-pipelines', 'Studio Pipelines', ['pipelines.design', 'pipelines.use']],
      ['other', 'Other', ['org.example.none']],
    ]);
    expect(groups[2]!.permissions[0]!.help).toBe('Create and change pipelines.');
  });
});

describe('parseRolePermissions', () => {
  it("reads a plugin permission's group, and keeps an id the screen doesn't show in the role's list (CWBA-1114)", () => {
    const parsed = parseRolePermissions({
      assignments: [{ roleName: 'Analyst', logicalRoles: ['org.pentaho.repository.read', 'gone.plugin.use'], immutable: false }],
      localizedRoleNames: [
        { roleName: 'org.pentaho.repository.read', localizedName: 'Read Content' },
        { roleName: 'pipelines.use', localizedName: 'Use pipelines', group: { pluginId: 'studio-pipelines', pluginName: 'Studio Pipelines' } },
        { roleName: 'odd.use', localizedName: 'Odd', group: { pluginId: 'odd' } },
      ],
    });
    expect(parsed.permissions).toEqual([
      { id: 'org.pentaho.repository.read', label: 'Read Content' },
      { id: 'pipelines.use', label: 'Use pipelines', plugin: { id: 'studio-pipelines', name: 'Studio Pipelines' } },
      { id: 'odd.use', label: 'Odd', plugin: { id: 'odd', name: 'odd' } },
    ]);
    // a removed plugin's id stays in the role, so saving the role doesn't drop it
    expect(parsed.roles[0]!.granted).toEqual(['org.pentaho.repository.read', 'gone.plugin.use']);
  });
});
