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

import org.pentaho.helix.plugins.stage.Layout;
import org.pentaho.helix.plugins.stage.StateFile;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Turning a plugin off and on again (CWBA-560). A turned-off plugin keeps its files; the file {@link #MARKER} in its
 * folder makes the plugin scan skip it from the next start. Only the marker changes, so turning it on again is exact.
 * Plugins turned off or on since this start are remembered here, so the list can say a restart is needed.
 */
public final class PluginToggles {

  /** In system/&lt;id&gt;/: the plugin is turned off. */
  public static final String MARKER = ".helix-disabled";

  private static final Set<String> CHANGED_SINCE_START = ConcurrentHashMap.newKeySet();

  private PluginToggles() {
  }

  /** @return false when it was already in that state */
  public static boolean set( Path system, String id, boolean enabled, String user, Clock clock ) throws IOException {
    Path dir = system.resolve( id );
    if ( !Files.isRegularFile( dir.resolve( "plugin.xml" ) ) ) {
      throw new java.nio.file.NoSuchFileException( id + " is not installed" );
    }
    Path marker = dir.resolve( MARKER );
    boolean changed;
    if ( enabled ) {
      changed = Files.deleteIfExists( marker );
    } else {
      changed = !Files.exists( marker );
      if ( changed ) {
        Files.writeString( marker, "Turned off by " + user + " with the Plugin Manager; the plugin scan skips this folder.\n" );
      }
    }
    if ( changed ) {
      // a second toggle before the restart puts things back as they were
      if ( !CHANGED_SINCE_START.add( id ) ) {
        CHANGED_SINCE_START.remove( id );
      }
      Map<String, String> event = new LinkedHashMap<>();
      event.put( "at", Instant.now( clock ).toString() );
      event.put( "by", user );
      event.put( "action", enabled ? "enable" : "disable" );
      event.put( "id", id );
      Files.createDirectories( system.resolve( Layout.ROOT ) );
      new StateFile( Layout.server( system ).state() ).append( event );
    }
    return changed;
  }

  public static boolean changedSinceStart( String id ) {
    return CHANGED_SINCE_START.contains( id );
  }

  /** The plugins turned off or on since this start, sorted. */
  public static List<String> changedSinceStart() {
    return CHANGED_SINCE_START.stream().sorted().toList();
  }

  public static boolean anyChangedSinceStart() {
    return !CHANGED_SINCE_START.isEmpty();
  }

  /** For tests: a new start. */
  static void reset() {
    CHANGED_SINCE_START.clear();
  }
}
