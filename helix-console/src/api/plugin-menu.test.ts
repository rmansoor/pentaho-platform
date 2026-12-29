/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { describe, expect, it } from 'vitest';
import { adminPanelsOf, entriesOf, parseProperties, pluginAdminPanels, pluginNewItems, pluginRefreshItems, refreshEntriesOf, resolveLabel, urlFromCommand } from './plugin-menu';
import { createFixturePluginMenuSource, SAMPLE_OVERLAYS, TRAY_ADMIN_OVERLAY } from './mock/plugin-menu-fixture';

describe('plugin New-menu entries', () => {
  it('takes the URL from openUrl and openFile commands, relative to /pentaho/', () => {
    expect(urlFromCommand("mantleXulHandler.openUrl('${Launcher.CDE}','${Launcher.CDE_TOOLTIP}','api/repos/wcdf/new')")).toBe('/pentaho/api/repos/wcdf/new');
    expect(urlFromCommand("Home.openFile('A', 'B', 'api/repos/x/y.new?type=a');$('#btnCreateNew').popover('hide')")).toBe('/pentaho/api/repos/x/y.new?type=a');
    expect(urlFromCommand('mantleXulHandler.openUrl("A","B","plugin/p/api/new")')).toBe('/pentaho/plugin/p/api/new');
  });

  it('skips commands that open nothing, or somewhere else', () => {
    expect(urlFromCommand('window.parent.pho.openDatasourceEditor(window.parent.datasourceEditorCallback)')).toBeNull();
    expect(urlFromCommand("mantleXulHandler.openUrl('A','B','https://example.com/x')")).toBeNull();
    expect(urlFromCommand("mantleXulHandler.openUrl('A','B','javascript:alert(1)')")).toBeNull();
    expect(urlFromCommand("mantleXulHandler.openUrl('A','B','//example.com/x')")).toBeNull();
    expect(urlFromCommand(null)).toBeNull();
  });

  it('reads File › New items from startup overlays and buttons from launch overlays, nothing else', () => {
    expect(entriesOf(SAMPLE_OVERLAYS.find((o) => o.id === 'startup.analyticsStudio')!).map((e) => e.label)).toEqual(['Studio Analysis', 'Studio Report', 'Studio Dashboard']);
    expect(entriesOf(SAMPLE_OVERLAYS.find((o) => o.id === 'startup.cda')!)).toEqual([]);
    expect(entriesOf({ id: 'startup.broken', source: '<overlay><menubar id="newmenu">' })).toEqual([]);
    expect(entriesOf({ id: 'mantle', source: SAMPLE_OVERLAYS[0]!.source })).toEqual([]);
  });

  it('reads the permissions an item says it needs (CWBA-777)', () => {
    const source =
      '<overlay><menubar id="newmenu">' +
      '<menuitem label="Model" helix-requires="canPublish  canCreate" command="mantleXulHandler.openUrl(\'M\',\'M\',\'api/repos/m/new\')"/>' +
      '<menuitem label="Plain" command="mantleXulHandler.openUrl(\'P\',\'P\',\'api/repos/p/new\')"/>' +
      '</menubar></overlay>';
    expect(entriesOf({ id: 'startup.m', source })).toEqual([
      { label: 'Model', url: '/pentaho/api/repos/m/new', requires: ['canPublish', 'canCreate'] },
      { label: 'Plain', url: '/pentaho/api/repos/p/new' },
    ]);
  });

  it('parses .properties files', () => {
    expect(parseProperties('# comment\n! also\na.b = One\nc:Two\\\n   more\nd=caf\\u00e9\\tx\n\ne\n')).toEqual({ 'a.b': 'One', c: 'Twomore', d: 'café\tx', e: '' });
  });

  it('resolves ${key} labels, and gives up on ones it can\'t', () => {
    expect(resolveLabel('${Launcher.CDE}', { 'Launcher.CDE': 'CDE Dashboard' })).toBe('CDE Dashboard');
    expect(resolveLabel('Plain', {})).toBe('Plain');
    expect(resolveLabel('${missing}', {})).toBeNull();
  });

  it('lists every plugin\'s entries once, by priority then label', async () => {
    const source = createFixturePluginMenuSource(SAMPLE_OVERLAYS);
    expect(await pluginNewItems(source, 'en')).toEqual([
      { label: 'CDE Dashboard', url: '/pentaho/api/repos/wcdf/new', priority: 1 },
      { label: 'Studio Analysis', url: '/pentaho/api/repos/analytics-studio/studio.new?type=analysis', priority: 3 },
      { label: 'Studio Dashboard', url: '/pentaho/api/repos/analytics-studio/studio.new?type=dashboard', priority: 3 },
      { label: 'Studio Report', url: '/pentaho/api/repos/analytics-studio/studio.new?type=report', priority: 3 },
    ]);
    // Each bundle is read once, and only where a label needs it.
    expect(source.bundlesRead.filter((p) => p.startsWith('content/pentaho-cdf-dd/lang/messages.properties'))).toHaveLength(1);
    expect(source.bundlesRead.some((p) => p.includes('data-access'))).toBe(false);
  });

  it('resolves labels in the user\'s language, falling back to the base bundle', async () => {
    const items = await pluginNewItems(createFixturePluginMenuSource(SAMPLE_OVERLAYS), 'de_DE');
    expect(items[0]!.label).toBe('CDE-Dashboard');
    const fr = await pluginNewItems(createFixturePluginMenuSource(SAMPLE_OVERLAYS), 'fr');
    expect(fr[0]!.label).toBe('CDE Dashboard');
  });

  it('asks for an English bundle only where there is no base bundle (CWBA-452)', async () => {
    for (const locale of ['en', 'en_US']) {
      const source = createFixturePluginMenuSource(SAMPLE_OVERLAYS);
      await pluginNewItems(source, locale);
      expect(source.bundlesRead.filter((p) => /_en(_US)?\.properties$/.test(p))).toEqual([]);
    }
    const only = createFixturePluginMenuSource(SAMPLE_OVERLAYS, { 'content/pentaho-cdf-dd/lang/messages_en.properties': 'Launcher.CDE=CDE Dashboard\n' });
    expect((await pluginNewItems(only, 'en')).some((i) => i.label === 'CDE Dashboard')).toBe(true);
  });

  it('tries the regional bundle only when there is no language bundle', async () => {
    const withLanguage = createFixturePluginMenuSource(SAMPLE_OVERLAYS);
    await pluginNewItems(withLanguage, 'de_DE');
    expect(withLanguage.bundlesRead.some((p) => p.endsWith('_de_DE.properties'))).toBe(false);

    const regional = createFixturePluginMenuSource(SAMPLE_OVERLAYS, {
      'content/pentaho-cdf-dd/lang/messages.properties': 'Launcher.CDE=CDE Dashboard\n',
      'content/pentaho-cdf-dd/lang/messages_zh_CN.properties': 'Launcher.CDE=CDE \\u4eea\\u8868\\u677f\n',
    });
    expect((await pluginNewItems(regional, 'zh_CN'))[0]!.label).toBe('CDE 仪表板');
  });
});

describe('plugin Administration panels', () => {
  it("reads loadAdminContent tree items from admin overlays, nothing else", () => {
    expect(adminPanelsOf(TRAY_ADMIN_OVERLAY)).toEqual([{ id: 'helix-tray', label: '${admin.tray}', url: '/pentaho/content/helix-tray/resources/web/index.html' }]);
    for (const o of SAMPLE_OVERLAYS) expect(adminPanelsOf(o)).toEqual([]);
    // Same XUL under a non-admin overlay id, or in another tree: not a panel.
    expect(adminPanelsOf({ ...TRAY_ADMIN_OVERLAY, id: 'startup.tray' })).toEqual([]);
    expect(adminPanelsOf({ ...TRAY_ADMIN_OVERLAY, source: TRAY_ADMIN_OVERLAY.source.replace('adminCatTreeChildren', 'other') })).toEqual([]);
    expect(adminPanelsOf({ id: 'admin.perspective.overlay.broken', source: '<overlay><treechildren' })).toEqual([]);
  });

  it('skips panels that would load another site, or with no id', () => {
    const panel = (command: string) =>
      adminPanelsOf({
        id: 'admin.perspective.overlay.x',
        source: `<overlay><treechildren id="adminCatTreeChildren"><treeitem command="${command}"><treerow><treecell label="X"/></treerow></treeitem></treechildren></overlay>`,
      });
    expect(panel("mantleXulHandler.loadAdminContent('x', 'https://example.com/a')")).toEqual([]);
    expect(panel("mantleXulHandler.loadAdminContent('x', '//example.com/a')")).toEqual([]);
    expect(panel("mantleXulHandler.loadAdminContent('x', 'javascript:alert(1)')")).toEqual([]);
    expect(panel("mantleXulHandler.loadAdminContent('', 'content/x/a.html')")).toEqual([]);
    expect(panel("mantleXulHandler.loadAdminContent('x')")).toEqual([]);
    expect(panel("mantleXulHandler.loadUserRolesAdminPanel()")).toEqual([]);
    expect(panel("mantleXulHandler.loadAdminContent('x', 'content/x/a.html')")).toEqual([{ id: 'x', label: 'X', url: '/pentaho/content/x/a.html' }]);
  });

  it('resolves labels from the overlay bundle and lists each panel once', async () => {
    const source = createFixturePluginMenuSource([...SAMPLE_OVERLAYS, TRAY_ADMIN_OVERLAY, { ...TRAY_ADMIN_OVERLAY, priority: 30 }]);
    expect(await pluginAdminPanels(source, 'en')).toEqual([
      // CWBA-1131: with the overlay that declares it, which a plugin's "menus" guard names
      { id: 'helix-tray', label: 'Tray', url: '/pentaho/content/helix-tray/resources/web/index.html', priority: 20, overlay: 'admin.perspective.overlay.helix-tray' },
    ]);
  });
});

describe('plugin caches (Tools › Refresh)', () => {
  it("reads a startup overlay's refreshmenu, nothing else", () => {
    const cda = SAMPLE_OVERLAYS.find((o) => o.id === 'startup.cda')!;
    expect(refreshEntriesOf(cda)).toEqual([{ label: 'CDA Cache', url: '/pentaho/plugin/cda/api/clearCache' }]);
    // Not its Tools menu (the cache manager opens a page), and not the New menu.
    expect(entriesOf(cda)).toEqual([]);
    expect(refreshEntriesOf({ ...cda, id: 'launch' })).toEqual([]);
    expect(refreshEntriesOf({ id: 'startup.x', source: `<overlay><menubar id="refreshmenu"><menuitem label="Evil" command="mantleXulHandler.openUrl('a','b','https://evil.example/x')"/></menubar></overlay>` })).toEqual([]);
  });

  it('lists each URL once, with its label resolved', async () => {
    const source = createFixturePluginMenuSource([
      ...SAMPLE_OVERLAYS,
      { id: 'startup.cda2', source: `<overlay><menubar id="refreshmenu"><menuitem label="CDA again" command="mantleXulHandler.openUrl('a','b','plugin/cda/api/clearCache')"/></menubar></overlay>` },
    ]);
    expect(await pluginRefreshItems(source, 'en')).toEqual([{ label: 'CDA Cache', url: '/pentaho/plugin/cda/api/clearCache' }]);
  });
});
