/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.platform.tray.launcher;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

/**
 * CWDI-636: the bundled worker keeps the plugins Tray wants in step, like any other worker, in a plugin folder of its
 * own: never the server's {@code system/pipelines/plugins}. The Tray plugin runs the server's Plugin Manager command line
 * ({@code plugin-manager/lib/helix-plugins.jar}, all its dependencies inside, in a process of its own) on that folder,
 * which is one of Kettle's plugin base folders so staged changes apply when the worker starts again (exit code
 * {@link #RESTART}).
 *
 * <p>Packages are checked against the server's own trusted keys: a read-only copy, made again at every start, so the
 * server's list is the one that counts and the worker can't add a key of its own.
 */
final class PluginSync {

  /** The Tray plugin's exit code after it staged plugin changes (PluginSyncAgent.RESTART_EXIT_CODE). */
  static final int RESTART = 75;

  static final String CLASSPATH_ENV = "TRAY_PLUGIN_SYNC_CLASSPATH";
  static final String FOLDER_ENV = "TRAY_PLUGIN_SYNC_FOLDER";

  private PluginSync() {
  }

  /** The worker's settings: the command line's jar and the folder it keeps in step. */
  static void environment( Map<String, String> env, Layout l, Path folder ) {
    env.put( CLASSPATH_ENV, l.pluginManagerJar().toString() );
    env.put( FOLDER_ENV, folder.toAbsolutePath().normalize().toString() );
  }

  /**
   * Makes the worker's plugin folder and puts a read-only copy of {@code trustedKeys} in its {@code .plugin-manager/}.
   * Without the server's file, none: then no key is trusted and every signed package is refused, as on the server.
   */
  static void seed( Path folder, Path trustedKeys ) throws IOException {
    OwnerOnly.folder( folder );
    Path root = folder.resolve( ".plugin-manager" );
    Files.createDirectories( root );
    Path keys = root.resolve( "trusted-keys.json" );
    if ( Files.exists( keys ) ) {
      keys.toFile().setWritable( true, true );
      Files.delete( keys );
    }
    if ( Files.isRegularFile( trustedKeys ) ) {
      Files.copy( trustedKeys, keys );
      if ( !keys.toFile().setWritable( false, false ) ) {
        throw new IOException( keys + " can't be made read-only" );
      }
    }
  }
}
