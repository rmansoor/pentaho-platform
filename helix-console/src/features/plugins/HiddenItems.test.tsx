/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { afterEach, describe, expect, it } from 'vitest';
import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { renderApp, adminPageLink } from '../../test/render-app';
import { createFixtureRepoSource } from '../../api/mock/repo-fixture';
import { createFixtureSchedulerSource } from '../../api/mock/scheduler-fixture';
import { createFixtureDataSourceSource } from '../../api/mock/datasource-fixture';
import { createFixtureAdminSource } from '../../api/mock/admin-fixture';
import { createFixtureDatasetSource } from '../../api/mock/dataset-fixture';
import { createFixturePluginMenuSource, TRAY_ADMIN_OVERLAY } from '../../api/mock/plugin-menu-fixture';
import { NOTHING_HIDDEN, type Hidden } from '../../api/hidden';
import { resetPluginState } from '../../compat/plugin-state';

/** CWBA-1131: what the server says a user may not see, as the bootstrap carries it. */
const TRAY_HIDDEN: Hidden = {
  ...NOTHING_HIDDEN,
  menus: [{ id: 'admin.perspective.overlay.helix-tray', reason: 'permission', plugin: 'helix-tray', permission: 'tray.admin', label: 'Administer Tray' }],
  adminTabs: [{ id: 'tray', reason: 'permission', plugin: 'helix-tray', permission: 'tray.admin', label: 'Administer Tray' }],
};
const REPORTS_HIDDEN: Hidden = {
  ...NOTHING_HIDDEN,
  contentTypes: { prpt: { view: true, run: false, edit: false, reason: 'permission', plugin: 'reporting', label: 'Run reports' } },
};

const admin = (hidden?: Hidden) =>
  renderApp(
    '/admin',
    createFixtureRepoSource(hidden ? { about: { hidden } } : {}),
    createFixtureSchedulerSource(),
    createFixtureDataSourceSource(),
    createFixtureAdminSource(),
    createFixtureDatasetSource(),
    createFixturePluginMenuSource([TRAY_ADMIN_OVERLAY]),
  );
const adminPages = () =>
  within(screen.getByRole('navigation', { name: 'Administration pages' }))
    .getAllByRole('button')
    .map((b) => b.textContent);

afterEach(() => resetPluginState());

describe('the items a plugin guards (CWBA-1131)', () => {
  it("leaves out a plugin's Administration panel when its menu is hidden", async () => {
    await admin(TRAY_HIDDEN);
    await adminPageLink('Users');
    // the panel list loads after the pages: wait for it the way the shown case does, then check it stays out
    await waitFor(() => expect(adminPages()).toContain('Pipeline runs'));
    expect(adminPages()).not.toContain('Tray');
  });

  it('shows it when nothing is hidden', async () => {
    await admin();
    expect(await adminPageLink('Tray')).toBeInTheDocument();
  });

  it("offers a report's Open but not its Edit, Run or Schedule without the type's permissions", async () => {
    const user = userEvent.setup();
    await renderApp('/files?path=/public/Steel Wheels/Reports', createFixtureRepoSource({ about: { hidden: REPORTS_HIDDEN } }));
    await screen.findByRole('grid', { name: 'Files in Reports' });
    await user.click(await screen.findByRole('button', { name: 'Actions for Inventory List' }));
    const menu = await screen.findByRole('menu');
    await waitFor(() => expect(within(menu).queryByText('Checking your permissions…')).not.toBeInTheDocument());
    const entries = within(menu).getAllByRole('menuitem').map((m) => m.textContent);
    expect(entries).toContain('Open');
    expect(entries).not.toContain('Edit');
    expect(entries).not.toContain('Run in background');
    expect(entries).not.toContain('Schedule…');
  });
});
