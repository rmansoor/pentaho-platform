import { describe, expect, it } from 'vitest';
import { entriesOf, parseProperties, pluginNewItems, resolveLabel, urlFromCommand } from './plugin-menu';
import { createFixturePluginMenuSource, SAMPLE_OVERLAYS } from './mock/plugin-menu-fixture';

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
