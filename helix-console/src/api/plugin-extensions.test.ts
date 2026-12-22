import { describe, expect, it } from 'vitest';
import { consoleExtensions, entryState, extensionsOf } from './plugin-extensions';
import { createFixturePluginMenuSource, EXTENSION_OVERLAYS, MODELS_EXTENSION_OVERLAY, SAMPLE_OVERLAYS, SSO_EXTENSION_OVERLAY } from './mock/plugin-menu-fixture';

const overlay = (id: string, body: string) => ({ id, source: `<overlay id="${id}">${body}</overlay>` });

describe('console extensions (CWBA-590)', () => {
  it('reads the SSO tab and the model editor from the plugins that declare them', async () => {
    const x = await consoleExtensions(createFixturePluginMenuSource([...SAMPLE_OVERLAYS, ...EXTENSION_OVERLAYS]));
    expect(x.adminTabs).toEqual([{ plugin: 'helix-sso', view: 'sso' }]);
    expect(x.modelEditor).toEqual({
      plugin: 'studio-models',
      home: '/pentaho/content/studio-models/resources/web/index.html#/',
      analysis: '/pentaho/content/studio-models/resources/web/index.html#/analysis/{id}',
      metadata: '/pentaho/content/studio-models/resources/web/index.html#/metadata/{id}',
      access: '/pentaho/plugin/studio-models/api/analysis/access',
      analysisModels: '/pentaho/plugin/studio-models/api/analysis/catalogs?access=true',
      metadataModels: '/pentaho/plugin/studio-models/api/metadata/domains?access=true',
    });
  });

  it('has nothing when no plugin declares anything: removing a plugin removes its entries', async () => {
    expect(await consoleExtensions(createFixturePluginMenuSource(SAMPLE_OVERLAYS))).toEqual({ adminTabs: [] });
    expect((await consoleExtensions(createFixturePluginMenuSource([MODELS_EXTENSION_OVERLAY]))).adminTabs).toEqual([]);
    expect((await consoleExtensions(createFixturePluginMenuSource([SSO_EXTENSION_OVERLAY]))).modelEditor).toBeUndefined();
  });

  it('leaves out unknown views, other overlays, broken XML and addresses off the server', () => {
    expect(extensionsOf(overlay('helix.console.x', '<admin-tab view="shell"/>')).adminTabs).toEqual([]);
    expect(extensionsOf(overlay('startup.x', '<admin-tab view="sso"/>')).adminTabs).toEqual([]);
    expect(extensionsOf(overlay('helix.console.', '<admin-tab view="sso"/>')).adminTabs).toEqual([]);
    expect(extensionsOf({ id: 'helix.console.x', source: '<overlay><admin-tab' }).adminTabs).toEqual([]);
    const editor = (attrs: string) => extensionsOf(overlay('helix.console.m', `<model-editor ${attrs}/>`)).modelEditor;
    expect(editor('home="content/m/#/" access="plugin/m/api/access"')).toMatchObject({ plugin: 'm', home: '/pentaho/content/m/#/' });
    expect(editor('home="https://evil.example/" access="plugin/m/api/access"')).toBeUndefined();
    expect(editor('home="content/m/#/" access="//evil.example/a"')).toBeUndefined();
    expect(editor('home="content/m/#/" access="plugin/m/api/access" analysis="javascript:alert(1)"')).toBeUndefined();
    expect(editor('home="content/m/#/"')).toBeUndefined();
  });

  it('takes the first plugin for each entry', async () => {
    const other = overlay('helix.console.other', '<admin-tab view="sso"/><model-editor home="content/o/" access="plugin/o/a"/>');
    const x = await consoleExtensions(createFixturePluginMenuSource([...EXTENSION_OVERLAYS, other]));
    expect(x.adminTabs).toHaveLength(1);
    expect(x.adminTabs[0]!.plugin).toBe('helix-sso');
    expect(x.modelEditor!.plugin).toBe('studio-models');
  });

  it('shows every entry open until the license answer plugs in', () => {
    expect(entryState('helix-sso')).toBe('open');
  });
});
