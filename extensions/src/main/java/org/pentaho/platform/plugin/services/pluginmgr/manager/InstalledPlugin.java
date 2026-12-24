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
 * @param canRollBack a previous version is kept, and it isn't the installed version again
 * @param previousVersion the version Roll back puts back, or null (CWBA-841)
 * @param previousFailed  that version didn't load the last time it was used (CWBA-841)
 * @param reasonCode    for a failed plugin, the kind of reason (FailureReason, CWBA-843); null otherwise
 * @param reasonSubject the missing class or the cause's message, when there is one
 */
public record InstalledPlugin( String id, String name, String version, String vendor, String kind, String license,
                               boolean builtIn, Status status, String reason, String source, String sha256,
                               String installedAt, String installedBy, java.util.List<String> data,
                               boolean signIn, boolean canRollBack, boolean part, String neededBy, String origin,
                               String previousVersion, boolean previousFailed, String reasonCode,
                               String reasonSubject ) {

  /** Where a plugin came from (CWBA-761). */
  public static final String FROM_PACKAGE = "package";
  /** Ships with Helix: a part of the platform, or a plugin in the server's own assembly. */
  public static final String FROM_HELIX = "helix";
  /** Copied into the system folder by hand, not installed with the Plugin Manager. */
  public static final String FROM_ADDED = "added";

  /** Without the CWBA-841 and CWBA-843 fields: nothing said about the kept version, no kind of reason. */
  public InstalledPlugin( String id, String name, String version, String vendor, String kind, String license,
                          boolean builtIn, Status status, String reason, String source, String sha256,
                          String installedAt, String installedBy, java.util.List<String> data,
                          boolean signIn, boolean canRollBack, boolean part, String neededBy, String origin ) {
    this( id, name, version, vendor, kind, license, builtIn, status, reason, source, sha256, installedAt, installedBy,
      data, signIn, canRollBack, part, neededBy, origin, null, false, null, null );
  }

  /** Without the CWBA-843 fields: no kind of reason. */
  public InstalledPlugin( String id, String name, String version, String vendor, String kind, String license,
                          boolean builtIn, Status status, String reason, String source, String sha256,
                          String installedAt, String installedBy, java.util.List<String> data,
                          boolean signIn, boolean canRollBack, boolean part, String neededBy, String origin,
                          String previousVersion, boolean previousFailed ) {
    this( id, name, version, vendor, kind, license, builtIn, status, reason, source, sha256, installedAt, installedBy,
      data, signIn, canRollBack, part, neededBy, origin, previousVersion, previousFailed, null, null );
  }

  /**
   * With the version Roll back would put back (CWBA-841). Roll back isn't offered when that is the installed version
   * again: a plugin removed and installed again keeps the removed copy, which is the same version.
   */
  public InstalledPlugin withPrevious( String previous, boolean failed ) {
    boolean same = previous != null && previous.equals( version );
    return new InstalledPlugin( id, name, version, vendor, kind, license, builtIn, status, reason, source, sha256,
      installedAt, installedBy, data, signIn, canRollBack && !same, part, neededBy, origin,
      canRollBack && !same ? previous : null, canRollBack && !same && failed, reasonCode, reasonSubject );
  }

  /** Without the CWBA-761 fields: not a part; from a package unless built in. */
  public InstalledPlugin( String id, String name, String version, String vendor, String kind, String license,
                          boolean builtIn, Status status, String reason, String source, String sha256,
                          String installedAt, String installedBy, java.util.List<String> data,
                          boolean signIn, boolean canRollBack ) {
    this( id, name, version, vendor, kind, license, builtIn, status, reason, source, sha256, installedAt, installedBy,
      data, signIn, canRollBack, false, null, builtIn ? FROM_ADDED : FROM_PACKAGE );
  }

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
