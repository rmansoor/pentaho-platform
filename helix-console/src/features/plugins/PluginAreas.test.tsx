/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { afterEach, describe, expect, it, vi } from 'vitest';
import { act, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { renderApp, adminPageLink } from '../../test/render-app';
import { createFixtureRepoSource } from '../../api/mock/repo-fixture';
import { createFixtureSchedulerSource } from '../../api/mock/scheduler-fixture';
import { createFixtureDataSourceSource } from '../../api/mock/datasource-fixture';
import { createFixtureAdminSource } from '../../api/mock/admin-fixture';
import { createFixturePluginMenuSource, SAMPLE_BUNDLES, SAMPLE_OVERLAYS, TRAY_ADMIN_OVERLAY } from '../../api/mock/plugin-menu-fixture';
import { commandsOf, pluginAreas, pluginCommands, type Overlay } from '../../api/plugin-menu';
import { sessionFromBootstrap } from '../../api/bootstrap';
import { resetPluginState } from '../../compat/plugin-state';

const PERSPECTIVE = {
  id: 'test.perspective.test',
  title: '${testPerspective}',
  contentUrl: 'content/test-plugin-perspective/resources/html/index.html',
  resourceBundleUri: 'content/test-plugin-perspective/resources/messages/messages',
  priority: 100,
};
const BUNDLES = { ...SAMPLE_BUNDLES, 'content/test-plugin-perspective/resources/messages/messages.properties': 'testPerspective=Test Perspective\n' };

type Win = Record<string, (...args: unknown[]) => unknown>;
const win = () => window as unknown as Win;
const rail = () => screen.getAllByRole('navigation', { name: 'Areas' })[0]!;

function render(path: string, overlays: Overlay[] = SAMPLE_OVERLAYS) {
  return renderApp(
    path,
    createFixtureRepoSource({ about: { perspectives: [PERSPECTIVE] } }),
    createFixtureSchedulerSource({ jobs: [] }),
    createFixtureDataSourceSource(),
    createFixtureAdminSource(),
    undefined,
    createFixturePluginMenuSource(overlays, BUNDLES),
  );
}

afterEach(() => resetPluginState());

describe('Plugin perspectives as areas (PLG-01)', () => {
  it('puts each perspective with a page in the menu and opens it in a frame', async () => {
    const user = userEvent.setup();
    const { router } = await render('/home');
    const link = await within(rail()).findByRole('link', { name: 'Test Perspective' });
    await user.click(link);
    await waitFor(() => expect(router.state.location.pathname).toMatch(/\/p\/test\.perspective\.test$/));
    expect(await screen.findByTitle('Test Perspective')).toHaveAttribute('src', '/pentaho/content/test-plugin-perspective/resources/html/index.html');
    expect(screen.getByRole('heading', { level: 1, name: 'Test Perspective' })).toBeInTheDocument();
  });

  it('opens the area when a plugin page asks for its perspective', async () => {
    const { router } = await render('/home');
    await within(rail()).findByRole('link', { name: 'Test Perspective' });
    expect(win().mantle_getPerspectives!()).toContain('test.perspective.test');
    act(() => void win().mantle_setPerspective!('test.perspective.test'));
    await waitFor(() => expect(router.state.location.pathname).toMatch(/\/p\/test\.perspective\.test$/));
  });

  it('says so for an area that is not there', async () => {
    await render('/p/gone.perspective');
    expect(await screen.findByRole('alert')).toHaveTextContent('No plugin area "gone.perspective"');
  });

  it("keeps only perspectives with a page, by layout priority", () => {
    const session = sessionFromBootstrap({
      contract: 1,
      user: { name: 'admin', home: '/home/admin', roles: [] },
      permissions: { canRead: true, canCreate: true, canEdit: true, canPublish: true, canAdminister: true, canSchedule: true, canExecuteSchedules: true, hasDataAccess: true },
      authentication: { provider: 'jackrabbit', canChangePassword: true },
      locale: 'en',
      productVersion: '1',
      executableTypes: [],
      perspectives: [
        { id: 'admin.perspective', title: '${admin}', contentUrl: null, layoutPriority: 20 },
        { id: 'b', title: 'B', contentUrl: 'content/b/index.html', layoutPriority: 200 },
        { id: 'a', title: 'A', contentUrl: 'content/a/index.html', layoutPriority: 100 },
      ],
      userSettings: {},
    });
    expect(session.perspectives.map((p) => p.id)).toEqual(['a', 'b']);
  });

  it('drops a perspective whose page is on another site', async () => {
    const areas = await pluginAreas(createFixturePluginMenuSource([]), [{ id: 'x', title: 'X', contentUrl: 'https://evil.example/x' }, { id: 'y', title: 'Y', contentUrl: 'content/y.html' }], 'en');
    expect(areas).toEqual([{ id: 'y', label: 'Y', url: '/pentaho/content/y.html' }]);
  });
});

describe('Plugin admin panels that register (PLG-02)', () => {
  it('tells a registered panel it is shown, and asks it before leaving', async () => {
    const user = userEvent.setup();
    await render('/admin', [...SAMPLE_OVERLAYS, TRAY_ADMIN_OVERLAY]);
    await user.click(await adminPageLink('Tray'));
    let answer: ((ok: boolean) => void) | null = null;
    const panel = { id: 'helix-tray', activate: vi.fn(), passivate: vi.fn((done: (ok: boolean) => void) => (answer = done)) };
    act(() => void win().mantle_registerSysAdminPanel!(panel));
    expect(panel.activate).toHaveBeenCalledTimes(1);

    // Unsaved changes: the panel says no, and Administration stays on it.
    await user.click(await adminPageLink('Users'));
    expect(panel.passivate).toHaveBeenCalledTimes(1);
    act(() => answer!(false));
    expect(await adminPageLink('Tray')).toHaveAttribute('aria-current', 'page');

    // The classic way to answer: mantle_activateWaitingSecurityPanel(true).
    await user.click(await adminPageLink('Users'));
    act(() => void win().mantle_activateWaitingSecurityPanel!(true));
    await waitFor(async () => expect(await adminPageLink('Users')).toHaveAttribute('aria-current', 'page'));
  });
});

describe('Plugin menu items (PLG-03)', () => {
  it('reads menu items and toolbar buttons that open a page, nothing else', () => {
    const cda = SAMPLE_OVERLAYS.find((o) => o.id === 'startup.cda')!;
    expect(commandsOf(cda)).toEqual([{ label: 'CDA Cache Manager', url: '/pentaho/plugin/cda/api/manageCache' }]);
    expect(
      commandsOf({
        id: 'x',
        source: `<overlay><toolbar id="mainToolbar"><toolbarbutton tooltiptext="Open X" command="mantleXulHandler.openUrl('a','b','content/x/index.html')"/></toolbar>
          <menubar id="toolsmenu"><menuitem label="Script" js-command="alert(1)"/><menuitem label="Wizard" command="pho.openDatasourceEditor(cb)"/></menubar></overlay>`,
      }),
    ).toEqual([{ label: 'Open X', url: '/pentaho/content/x/index.html' }]);
  });

  it('includes overlays a page loaded, and only those besides the startup ones', async () => {
    const extra: Overlay = { id: 'my.overlay', source: `<overlay><menubar id="toolsmenu"><menuitem label="My page" command="mantleXulHandler.openUrl('a','b','content/my/page.html')"/></menubar></overlay>` };
    const source = createFixturePluginMenuSource([...SAMPLE_OVERLAYS, extra]);
    expect((await pluginCommands(source, 'en', [])).map((c) => c.label)).toEqual(['CDA Cache Manager']);
    expect((await pluginCommands(source, 'en', ['my.overlay'])).map((c) => c.label)).toEqual(['CDA Cache Manager', 'My page']);
  });

  it('offers them in the command palette', async () => {
    const user = userEvent.setup();
    const { router } = await render('/home');
    await user.keyboard('{Control>}k{/Control}');
    const palette = await screen.findByRole('dialog', { name: 'Command palette' });
    await user.type(within(palette).getByRole('combobox'), 'cda cache manager');
    await user.click(await within(palette).findByRole('option', { name: 'CDA Cache Manager' }));
    await waitFor(() => expect(router.state.location.search).toMatchObject({ url: '/pentaho/plugin/cda/api/manageCache' }));
  });
});
