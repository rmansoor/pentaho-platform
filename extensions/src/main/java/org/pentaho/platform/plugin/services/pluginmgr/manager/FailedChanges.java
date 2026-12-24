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

import com.fasterxml.jackson.databind.JsonNode;
import org.pentaho.helix.plugins.stage.Layout;
import org.pentaho.helix.plugins.stage.StateFile;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Staged changes that could not be applied at a start (CWBA-839). The apply is undone and the server starts without
 * the change; this keeps the administrator told until they dismiss it or the plugin is applied later.
 *
 * <p>Kept as history events in each layout's state.json: {@code apply-failed} when it happens, {@code failed-dismissed}
 * when the administrator has seen it. A later successful {@code apply-*} of the same plugin ends it too.
 */
public final class FailedChanges {

  private static final Logger log = LoggerFactory.getLogger( FailedChanges.class );

  static final String FAILED = "apply-failed";
  static final String DISMISSED = "failed-dismissed";

  /** One change that failed: plugin, version, what it was (install, upgrade, …), why, when, and which part. */
  public record Failed( String id, String version, String action, String message, String at, String part ) {
  }

  private FailedChanges() {
  }

  /** Records a change that could not be applied in this layout. Never throws: start-up goes on regardless. */
  static void record( Layout layout, String id, String version, String action, String message, Clock clock ) {
    Map<String, String> event = new LinkedHashMap<>();
    event.put( "at", Instant.now( clock ).toString() );
    event.put( "action", FAILED );
    event.put( "id", id );
    event.put( "version", version );
    event.put( "change", action );
    event.put( "message", message );
    try {
      new StateFile( layout.state() ).append( event );
    } catch ( IOException | RuntimeException e ) {
      log.warn( "Plugin Manager: the failed {} of {} could not be recorded: {}", action, id, e.getMessage() );
    }
  }

  /** The failed changes the administrator hasn't dismissed and that no later apply replaced, newest first. */
  public static List<Failed> list( Path system ) {
    List<Failed> out = new ArrayList<>();
    for ( Layout layout : PluginParts.layouts( system ) ) {
      out.addAll( open( layout ).values() );
    }
    out.sort( Comparator.comparing( Failed::at, Comparator.nullsLast( Comparator.naturalOrder() ) ).reversed() );
    return out;
  }

  /** Marks the failed change of a plugin as seen. False when none is open. */
  public static boolean dismiss( Path system, String id, String user, Clock clock ) throws IOException {
    boolean any = false;
    for ( Layout layout : PluginParts.layouts( system ) ) {
      if ( open( layout ).containsKey( id ) ) {
        Map<String, String> event = new LinkedHashMap<>();
        event.put( "at", Instant.now( clock ).toString() );
        event.put( "action", DISMISSED );
        event.put( "id", id );
        event.put( "by", user );
        new StateFile( layout.state() ).append( event );
        any = true;
      }
    }
    return any;
  }

  private static Map<String, Failed> open( Layout layout ) {
    Map<String, Failed> open = new LinkedHashMap<>();
    if ( !Files.isRegularFile( layout.state() ) ) {
      return open;
    }
    JsonNode history;
    try {
      history = new StateFile( layout.state() ).read().path( "history" );
    } catch ( IOException | RuntimeException e ) {
      log.warn( "Plugin Manager: {} can't be read: {}", layout.state(), e.getMessage() );
      return open;
    }
    String part = layout.kind() == Layout.Kind.SERVER ? "server" : "pdi";
    for ( JsonNode e : history ) {
      String id = e.path( "id" ).asText( null );
      String action = e.path( "action" ).asText( "" );
      if ( id == null ) {
        continue;
      }
      if ( FAILED.equals( action ) ) {
        open.put( id, new Failed( id, text( e, "version" ), text( e, "change" ), text( e, "message" ), text( e, "at" ),
          part ) );
      } else if ( DISMISSED.equals( action ) || action.startsWith( "apply-" ) ) {
        open.remove( id );
      }
    }
    return open;
  }

  private static String text( JsonNode e, String field ) {
    return e.path( field ).isTextual() ? e.path( field ).asText() : null;
  }
}
