/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import type { Overlay, PluginMenuSource } from '../plugin-menu';

/** What an 11.1 server with CDE and Analytics Studio declares (GET /api/plugin-manager/overlays), trimmed. */
export const SAMPLE_OVERLAYS: Overlay[] = [
  {
    id: 'startup.cde_dashboard',
    resourceBundleUri: 'content/pentaho-cdf-dd/lang/messages',
    priority: 1,
    source: `<overlay id="startup.cde_dashboard" resourcebundle="content/pentaho-cdf-dd/lang/messages" priority="1">
      <menubar id="newmenu">
        <menuitem id="new-cde_dashboard" label="\${Launcher.CDE}" command="mantleXulHandler.openUrl('\${Launcher.CDE}','\${Launcher.CDE_TOOLTIP}','api/repos/wcdf/new')"/>
      </menubar>
    </overlay>`,
  },
  {
    id: 'launch',
    resourceBundleUri: 'content/pentaho-cdf-dd/lang/messages',
    priority: 9999,
    source: `<overlay id="launch" resourcebundle="content/pentaho-cdf-dd/lang/messages">
      <button id="launch_new_cde" label="\${Launcher.CDE}" command="Home.openFile('\${Launcher.CDE}', '\${Launcher.CDE_TOOLTIP}', 'api/repos/wcdf/new');$('#btnCreateNew').popover('hide');"/>
    </overlay>`,
  },
  {
    id: 'launch',
    resourceBundleUri: 'api/repos/data-access/resources/messages/messages',
    priority: 10010,
    source: `<overlay id="launch" priority="10010">
      <button id="datasource" label="\${newDatasourceEllipsis}" command="window.parent.pho.openDatasourceEditor(window.parent.datasourceEditorCallback)"/>
    </overlay>`,
  },
  {
    id: 'startup.cda',
    priority: 9999,
    source: `<overlay id="startup.cda">
      <menubar id="toolsmenu">
        <menuitem id="cdaCacheManager" label="CDA Cache Manager" command="mantleXulHandler.openUrl('CDA Cache Manager','CDA Cache Manager','plugin/cda/api/manageCache')"/>
      </menubar>
      <menubar id="refreshmenu">
        <menuitem id="cdaClearCache" insertafter="purgeReportingDataCacheMenuItem" label="CDA Cache" command="mantleXulHandler.openUrl('CDA Cache','CDA Cache','plugin/cda/api/clearCache')"/>
      </menubar>
    </overlay>`,
  },
  {
    id: 'launch',
    priority: 3,
    source: `<overlay id="launch" priority="3">
      <button id="studioAnalysis" label="Studio Analysis" command="Home.openFile('Studio Analysis','Studio Analysis','api/repos/analytics-studio/studio.new?type=analysis');$('#btnCreateNew').popover('hide')"/>
    </overlay>`,
  },
  {
    id: 'startup.analyticsStudio',
    priority: 3,
    source: `<overlay id="startup.analyticsStudio" priority="3">
      <menubar id="newmenu">
        <menuitem id="studio-new-analysis" label="Studio Analysis" command="mantleXulHandler.openUrl('Studio Analysis','Studio Analysis','api/repos/analytics-studio/studio.new?type=analysis')"/>
        <menuitem id="studio-new-report" label="Studio Report" command="mantleXulHandler.openUrl('Studio Report','Studio Report','api/repos/analytics-studio/studio.new?type=report')"/>
        <menuitem id="studio-new-dashboard" label="Studio Dashboard" command="mantleXulHandler.openUrl('Studio Dashboard','Studio Dashboard','api/repos/analytics-studio/studio.new?type=dashboard')"/>
      </menubar>
    </overlay>`,
  },
];

/** The helix-tray plugin's Administration panel (helix-tray-plugin/src/main/plugin/plugin.xml), as the server lists it. */
export const TRAY_ADMIN_OVERLAY: Overlay = {
  id: 'admin.perspective.overlay.helix-tray',
  resourceBundleUri: 'content/helix-tray/resources/messages',
  priority: 20,
  source: `<overlay id="admin.perspective.overlay.helix-tray" resourcebundle="content/helix-tray/resources/messages" priority="20">
      <treechildren id="adminCatTreeChildren">
        <treeitem id="helix-tray" container="false"
                  command="mantleXulHandler.loadAdminContent('helix-tray', 'content/helix-tray/resources/web/index.html')">
          <treerow>
            <treecell label="\${admin.tray}"/>
          </treerow>
        </treeitem>
      </treechildren>
    </overlay>`,
};

export const SAMPLE_BUNDLES: Record<string, string> = {
  'content/helix-tray/resources/messages.properties': 'admin.tray=Tray\n',
  'content/pentaho-cdf-dd/lang/messages.properties': 'Launcher.CDE=CDE Dashboard\nLauncher.CDE_TOOLTIP=New CDE dashboard\n',
  'content/pentaho-cdf-dd/lang/messages_de.properties': 'Launcher.CDE=CDE-Dashboard\n',
};

export type FixturePluginMenuSource = PluginMenuSource & { bundlesRead: string[] };

/** Plugins' New-menu declarations; none by default, the sample server's with `SAMPLE_OVERLAYS`. */
export function createFixturePluginMenuSource(overlays: Overlay[] = [], bundles: Record<string, string> = SAMPLE_BUNDLES): FixturePluginMenuSource {
  const source: FixturePluginMenuSource = {
    bundlesRead: [],
    async overlays() {
      return structuredClone(overlays);
    },
    async bundle(path) {
      source.bundlesRead.push(path);
      return bundles[path] ?? null;
    },
  };
  return source;
}

/** helix-sso's console declaration (helix-sso-plugin/src/main/plugin/plugin.xml, CWBA-590). */
export const SSO_EXTENSION_OVERLAY: Overlay = {
  id: 'helix.console.helix-sso',
  source: `<overlay id="helix.console.helix-sso">
      <admin-tab view="sso"/>
    </overlay>`,
};

/** studio-models' console declaration (its plugin.xml, CWBA-590). */
export const MODELS_EXTENSION_OVERLAY: Overlay = {
  id: 'helix.console.studio-models',
  source: `<overlay id="helix.console.studio-models">
      <model-editor home="content/studio-models/resources/web/index.html#/"
                    analysis="content/studio-models/resources/web/index.html#/analysis/{id}"
                    metadata="content/studio-models/resources/web/index.html#/metadata/{id}"
                    access="plugin/studio-models/api/analysis/access"
                    analysis-models="plugin/studio-models/api/analysis/catalogs?access=true"
                    metadata-models="plugin/studio-models/api/metadata/domains?access=true"/>
    </overlay>`,
};

/** helix-data-services' console declaration (its plugin.xml, CWDI-515): the connect page in the account menu. */
export const DATA_SERVICES_EXTENSION_OVERLAY: Overlay = {
  id: 'helix.console.helix-data-services',
  resourceBundleUri: 'content/helix-data-services/resources/messages',
  source: `<overlay id="helix.console.helix-data-services">
      <user-link label="\${console.connect}" url="plugin/helix-data-services/api/v1/connect"
                 access="plugin/helix-data-services/api/v1/connection"/>
    </overlay>`,
};

/** The declarations of the plugins a sample server has installed (helix-sso, studio-models). */
export const EXTENSION_OVERLAYS: Overlay[] = [SSO_EXTENSION_OVERLAY, MODELS_EXTENSION_OVERLAY];
