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

import java.nio.file.Path;

/**
 * Where the Plugin Manager keeps its files, all under {@code pentaho-solutions/system/.plugin-manager/} (CWBA-550):
 * inside system/, so moving a plugin in or out is a rename on one file system. The folder has no plugin.xml, so the
 * plugin scan never takes it for a plugin.
 */
public final class PluginManagerFolders {

  public static final String ROOT = ".plugin-manager";

  private final Path system;

  public PluginManagerFolders( Path systemFolder ) {
    this.system = systemFolder;
  }

  public Path system() {
    return system;
  }

  public Path root() {
    return system.resolve( ROOT );
  }

  /** Verified packages waiting for the next start: pending/&lt;id&gt;/. */
  public Path pending() {
    return root().resolve( "pending" );
  }

  /** The kept previous version of each plugin: previous/&lt;id&gt;/. */
  public Path previous() {
    return root().resolve( "previous" );
  }

  /** The manifest of each plugin the manager installed: installed/&lt;id&gt;/helix-plugin.json. */
  public Path manifest( String id ) {
    return root().resolve( "installed" ).resolve( id ).resolve( "helix-plugin.json" );
  }

  /** What was installed, from where, by whom, with which checksum: state.json. */
  public Path state() {
    return root().resolve( "state.json" );
  }

  /** What the server provides (CWBA-554). */
  public Path provides() {
    return root().resolve( "provides.json" );
  }
}
