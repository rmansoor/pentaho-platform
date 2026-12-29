/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { describe, expect, it } from 'vitest';
import { consoleExtensions, entryState, extensionsOf, pluginUserLinks, userLinksOf } from './plugin-extensions';
import {
  createFixturePluginMenuSource,
  DATA_SERVICES_EXTENSION_OVERLAY,
  EXTENSION_OVERLAYS,
  MODELS_EXTENSION_OVERLAY,
  SAMPLE_OVERLAYS,
  SSO_EXTENSION_OVERLAY,
} from './mock/plugin-menu-fixture';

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

describe('account-menu links (CWDI-515)', () => {
  const bundles = { 'content/helix-data-services/resources/messages.properties': 'console.connect=Connect with SQL tools\n',
    'content/helix-data-services/resources/messages_de.properties': 'console.connect=Mit SQL-Werkzeugen verbinden\n' };
  const source = (overlays = [...SAMPLE_OVERLAYS, ...EXTENSION_OVERLAYS, DATA_SERVICES_EXTENSION_OVERLAY]) =>
    createFixturePluginMenuSource(overlays, bundles);
  const allowed = (ok: boolean) => {
    const asked: string[] = [];
    const probe = async (url: string) => {
      asked.push(url);
      return ok;
    };
    return { asked, probe };
  };

  it('shows the connect page to a user the plugin allows, label from its bundle', async () => {
    const p = allowed(true);
    expect(await pluginUserLinks(source(), 'en', p.probe)).toEqual([
      { plugin: 'helix-data-services', label: 'Connect with SQL tools', url: '/pentaho/plugin/helix-data-services/api/v1/connect' },
    ]);
    expect(p.asked).toEqual(['/pentaho/plugin/helix-data-services/api/v1/connection']);
    expect((await pluginUserLinks(source(), 'de', p.probe))[0]!.label).toBe('Mit SQL-Werkzeugen verbinden');
  });

  it('hides it from a user the plugin refuses (no Query data services permission)', async () => {
    expect(await pluginUserLinks(source(), 'en', allowed(false).probe)).toEqual([]);
  });

  it('shows nothing, and asks nothing, without the plugin', async () => {
    const p = allowed(true);
    expect(await pluginUserLinks(source([...SAMPLE_OVERLAYS, ...EXTENSION_OVERLAYS]), 'en', p.probe)).toEqual([]);
    expect(p.asked).toEqual([]);
  });

  it('leaves out links off the server, without an access check, or in other overlays', () => {
    const link = (id: string, attrs: string) => userLinksOf(overlay(id, `<user-link ${attrs}/>`));
    expect(link('helix.console.p', 'label="L" url="plugin/p/page" access="plugin/p/access"')).toEqual([
      { plugin: 'p', label: 'L', url: '/pentaho/plugin/p/page', access: '/pentaho/plugin/p/access' },
    ]);
    expect(link('helix.console.p', 'label="L" url="https://evil.example/" access="plugin/p/access"')).toEqual([]);
    expect(link('helix.console.p', 'label="L" url="plugin/p/page" access="//evil.example/a"')).toEqual([]);
    expect(link('helix.console.p', 'label="L" url="plugin/p/page"')).toEqual([]);
    expect(link('helix.console.p', 'url="plugin/p/page" access="plugin/p/access"')).toEqual([]);
    expect(link('startup.p', 'label="L" url="plugin/p/page" access="plugin/p/access"')).toEqual([]);
  });
});
