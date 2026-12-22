/*! ******************************************************************************
 *
 * Pentaho
 *
 * Copyright (C) 2026 by Pentaho Canada Inc. : http://www.pentaho.com
 *
 * Use of this software is governed by the Business Source License included
 * in the LICENSE.TXT file.
 *
 * Change Date: 2030-06-15
 ******************************************************************************/

package org.pentaho.platform.plugin.services.pluginmgr.manager;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonValue;

/**
 * One plugin as the Plugin Manager API v1 lists it (CWBA-555).
 *
 * @param id           the plugin id, which is also its folder in system/
 * @param name         display name: the manifest's, else plugin.xml's title, else the id
 * @param version      the manifest's version, else the folder's version.xml, else null
 * @param vendor       from the manifest, null for built-in plugins
 * @param kind         from the manifest (server, pdi, both, library), null for built-in plugins
 * @param license      the license id from the manifest, or "none"; null for built-in plugins
 * @param builtIn      true when the plugin has no Plugin Manager manifest: it came with the server or was copied in
 * @param status       running, failed, disabled or restart-needed
 * @param reason       why it failed, from the last plugin load's messages; null otherwise
 * @param source       where the Plugin Manager installed it from, from state.json; null for built-in plugins
 * @param sha256       the installed package's SHA-256, from state.json; null for built-in plugins
 * @param installedAt  when, from state.json
 * @param installedBy  who, from state.json
 */
@JsonInclude( JsonInclude.Include.ALWAYS )
/**
 * @param data        the data folders its manifest names, as root:path (kept on remove unless asked)
 * @param signIn      it takes part in signing in (CWBA-562)
 * @param canRollBack a previous version is kept
 */
public record InstalledPlugin( String id, String name, String version, String vendor, String kind, String license,
                               boolean builtIn, Status status, String reason, String source, String sha256,
                               String installedAt, String installedBy, java.util.List<String> data,
                               boolean signIn, boolean canRollBack ) {

  public enum Status {
    RUNNING( "running" ), FAILED( "failed" ), DISABLED( "disabled" ), RESTART_NEEDED( "restart-needed" );

    private final String json;

    Status( String json ) {
      this.json = json;
    }

    @JsonValue
    public String json() {
      return json;
    }
  }
}
