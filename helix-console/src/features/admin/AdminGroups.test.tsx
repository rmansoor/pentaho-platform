/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { beforeAll, describe, expect, it } from 'vitest';
import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { adminPageLink, renderApp } from '../../test/render-app';
import { createFixtureRepoSource } from '../../api/mock/repo-fixture';
import { createFixtureSchedulerSource } from '../../api/mock/scheduler-fixture';
import { createFixtureDataSourceSource } from '../../api/mock/datasource-fixture';
import { createFixtureAdminSource, SAMPLE_SSO_SETTINGS } from '../../api/mock/admin-fixture';
import { createFixtureDatasetSource } from '../../api/mock/dataset-fixture';
import { createFixturePluginMenuSource, TRAY_ADMIN_OVERLAY } from '../../api/mock/plugin-menu-fixture';
import { adminPages, findSettings, pageOf } from './admin-pages';
import { loadTexts } from '../../i18n';

/* CWBA-786: Administration as grouped pages, with Find a setting. */

const open = (path = '/admin', admin = createFixtureAdminSource()) =>
  renderApp(path, createFixtureRepoSource(), createFixtureSchedulerSource({ jobs: [] }), createFixtureDataSourceSource(), admin);

const BASE = { panels: [], sso: false, drivers: false, usersEditable: true };

describe('admin pages', () => {
  beforeAll(() => loadTexts('admin', 'datasets'));

  it('opens the page holding an old tab’s content, so saved links keep working', () => {
    expect(pageOf(undefined)).toBe('users');
    expect(pageOf('settings')).toBe('connections');
    for (const id of ['users', 'roles', 'permissions', 'pdi', 'plugins', 'mail', 'sso']) expect(pageOf(id)).toBe(id);
    expect(pageOf('plugin:helix-tray')).toBe('plugin:helix-tray');
    expect(pageOf('maintenance')).toBe('maintenance');
    expect(pageOf('nonsense')).toBe('users');
  });

  it('lists only the pages there are: SSO with its plugin, drivers with the store, a panel in its group', () => {
    const ids = (c = BASE) => adminPages(c).map((p) => p.id);
    expect(ids()).not.toContain('sso');
    expect(ids()).not.toContain('drivers');
    const all = adminPages({
      ...BASE,
      sso: true,
      drivers: true,
      panels: [
        { id: 'helix-tray', label: 'Tray', url: '/pentaho/content/helix-tray/x.html' },
        { id: 'audit', label: 'Audit', url: '/pentaho/content/audit/x.html' },
      ],
    });
    expect(all.find((p) => p.id === 'plugin:helix-tray')?.group).toBe('data');
    expect(all.find((p) => p.id === 'plugin:audit')?.group).toBe('plugins');
    expect(all.find((p) => p.id === 'sso')?.group).toBe('people');
  });

  it('finds pages and cards by name, but nothing on a page the caller does not have', () => {
    const pages = adminPages(BASE);
    expect(findSettings(pages, 'clean').map((m) => m.card)).toEqual(['Automatic clean-up']);
    expect(findSettings(pages, 'vfs')[0]).toMatchObject({ page: { id: 'connections' }, card: 'VFS connections' });
    expect(findSettings(pages, 'identity')).toEqual([]);
    expect(findSettings(adminPages({ ...BASE, sso: true }), 'identity')[0]).toMatchObject({ page: { id: 'sso' }, card: 'Identity providers' });
    // CWBA-1123: Sample users… only with a local user store and a samples package installed
    expect(findSettings(pages, 'sample')).toEqual([]);
    expect(findSettings(adminPages({ ...BASE, sampleUsers: true }), 'sample').map((m) => m.card)).toEqual(['Sample users']);
    expect(findSettings(adminPages({ ...BASE, usersEditable: false, sampleUsers: true }), 'sample')).toEqual([]);
    expect(findSettings(pages, '   ')).toEqual([]);
  });
});

describe('Administration side list', () => {
  it('opens Connections for the old Settings address, and Maintenance holds the clean-up and Sample users', async () => {
    const user = userEvent.setup();
    // CWBA-1123: a samples package is installed, so Sample users… is offered
    const samplePackages = [{ id: 'samples-retail', version: '1.0.0', business: 'Retail', sampleUsers: [] }];
    const { router } = await open('/admin?tab=settings', createFixtureAdminSource({ samplePackages }));
    expect(await adminPageLink('Connections')).toHaveAttribute('aria-current', 'page');
    expect(await screen.findByRole('heading', { name: 'VFS connections' })).toBeInTheDocument();
    await waitFor(() => expect(router.state.location.search).toEqual({ tab: 'connections' }));

    await user.click(await adminPageLink('Maintenance'));
    expect(await screen.findByRole('heading', { name: 'Automatic clean-up' })).toBeInTheDocument();
    expect(await screen.findByRole('button', { name: 'Sample users…' })).toBeInTheDocument();
    await user.click(await adminPageLink('Users'));
    expect(screen.queryByRole('button', { name: 'Sample users…' })).not.toBeInTheDocument();
  });

  it('jumps from Find a setting to the page and the card', async () => {
    const user = userEvent.setup();
    await open();
    const nav = await screen.findByRole('navigation', { name: 'Administration pages' });
    const box = within(nav).getByRole('combobox', { name: 'Find a setting' });
    await user.type(box, 'transf');
    const list = within(nav).getByRole('listbox', { name: 'Settings found' });
    expect(within(list).getAllByRole('option').map((o) => o.textContent)).toEqual(['Transformations for datasetsData & pipelines › Data storage']);
    await user.keyboard('{Enter}');
    const heading = await screen.findByRole('heading', { name: 'Transformations for datasets' });
    await waitFor(() => expect(heading).toHaveFocus());
    expect(await adminPageLink('Data storage')).toHaveAttribute('aria-current', 'page');

    await user.type(box, 'zzz');
    expect(within(nav).getByText('No setting matches “zzz”.')).toBeInTheDocument();
  });

  it('has a page picker for narrow windows that opens the same pages', async () => {
    const user = userEvent.setup();
    await open();
    await user.selectOptions(await screen.findByRole('combobox', { name: 'Administration page' }), 'Mail server');
    expect(await adminPageLink('Mail server')).toHaveAttribute('aria-current', 'page');
  });

  it('puts Tray with Pipeline runs', async () => {
    await renderApp('/admin', createFixtureRepoSource(), createFixtureSchedulerSource({ jobs: [] }), createFixtureDataSourceSource(), createFixtureAdminSource(),
      createFixtureDatasetSource(), createFixturePluginMenuSource([TRAY_ADMIN_OVERLAY]));
    const nav = await screen.findByRole('navigation', { name: 'Administration pages' });
    await within(nav).findByRole('button', { name: 'Tray' });
    const data = within(nav).getByRole('heading', { name: 'Data & pipelines' }).nextElementSibling as HTMLElement;
    expect(within(data).getAllByRole('button').map((b) => b.textContent).slice(0, 2)).toEqual(['Pipeline runs', 'Tray']);
  });

  it('points Pipeline runs to the pipeline settings on the Pipelines start page, when Pipelines is installed (CWBA-785, AD6)', async () => {
    const pipelines = {
      id: 'startup.studioPipelines',
      priority: 4,
      source: `<overlay id="startup.studioPipelines" priority="4">
        <menubar id="newmenu">
          <menuitem id="studio-new-pipeline" label="Pipeline" command="mantleXulHandler.openUrl('Pipeline','Pipeline','api/repos/studio-pipelines/pipelines.edit?new=ktr')"/>
        </menubar>
      </overlay>`,
    };
    await renderApp('/admin?tab=pdi', createFixtureRepoSource(), createFixtureSchedulerSource({ jobs: [] }), createFixtureDataSourceSource(), createFixtureAdminSource(),
      createFixtureDatasetSource(), createFixturePluginMenuSource([pipelines]));
    expect(await screen.findByRole('heading', { name: 'Pipeline settings' })).toBeInTheDocument();
    const link = screen.getByRole('link', { name: 'Open Pipelines' });
    const url = new URL(link.getAttribute('href')!, 'http://x').searchParams.get('url');
    expect(url).toMatch(/\/api\/repos\/studio-pipelines\/pipelines\.edit$/);
  });

  it('shows no pipeline settings link without Pipelines', async () => {
    await open('/admin?tab=pdi');
    expect(await adminPageLink('Pipeline runs')).toHaveAttribute('aria-current', 'page');
    expect(screen.queryByRole('heading', { name: 'Pipeline settings' })).not.toBeInTheDocument();
  });

  it('opens one Single sign-on section at a time, with a summary for the closed ones', async () => {
    const user = userEvent.setup();
    await open('/admin?tab=sso', createFixtureAdminSource({ ssoSettings: SAMPLE_SSO_SETTINGS }));
    const providers = await screen.findByRole('button', { name: 'Identity providers' });
    expect(providers).toHaveAttribute('aria-expanded', 'true');
    const roles = screen.getAllByRole('button', { name: 'Roles' }).find((b) => b.hasAttribute('aria-expanded'))!;
    expect(roles).toHaveAttribute('aria-expanded', 'false');
    await user.click(roles);
    expect(roles).toHaveAttribute('aria-expanded', 'true');
    await user.click(providers);
    expect(providers).toHaveAttribute('aria-expanded', 'false');
    expect(screen.getByText(/^\d+ providers?$/)).toBeInTheDocument();
  });
});
