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

import org.pentaho.helix.plugins.PackageRefusedException;
import org.pentaho.helix.plugins.Refusal;
import org.pentaho.helix.plugins.manifest.Manifest;
import org.pentaho.helix.plugins.stage.Layout;
import org.pentaho.helix.plugins.stage.Stager;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * The two places a plugin package goes on a Helix server (CWBA-589): its server/ part into {@code system/<id>/}, its
 * pdi/ part into the server's Kettle plugins folder, {@code system/kettle/plugins/<folder>/}, so a pipeline has the
 * same steps on the server as on the workers. Each place has its own {@code .plugin-manager} folder (helix-plugin-core
 * {@link Layout}); the one in the Kettle folder holds a {@code .kettle-ignore} file, so Kettle's plugin scan skips the
 * staged and previous copies. Remove, roll back and cancel act on every part a plugin has.
 */
public final class PluginParts {

  private PluginParts() {
  }

  /** {@code system/kettle/plugins}: where the server's Kettle looks for plugins. */
  public static Path kettlePlugins( Path system ) {
    return system.resolve( "kettle" ).resolve( "plugins" );
  }

  public static Layout server( Path system ) {
    return Layout.server( system );
  }

  public static Layout pdi( Path system ) {
    return Layout.pdi( kettlePlugins( system ) );
  }

  /** The server layout first, then the Kettle one. */
  public static List<Layout> layouts( Path system ) {
    return List.of( server( system ), pdi( system ) );
  }

  /** True when the plugin's pdi/ part is in the server's Kettle plugins folder (the manager installed it). */
  public static boolean pdiInstalled( Path system, String id ) {
    Layout pdi = pdi( system );
    return new Stager( pdi, Clock.systemUTC() ).installed( id )
      .map( m -> Files.exists( pdi.live( pdi.folderName( m ) ) ) ).orElse( false );
  }

  /** True when a change for the plugin waits for the next start, in either place. */
  public static boolean waiting( Path system, String id ) {
    return layouts( system ).stream().anyMatch( l -> Files.exists( l.action( id ) ) || Files.exists( l.pending( id ) ) );
  }

  /** True when a previous version of the plugin is kept, in either place. */
  public static boolean hasPrevious( Path system, String id ) {
    return layouts( system ).stream().anyMatch( l -> Files.exists( l.previous( id ) ) );
  }

  /** The version of the kept previous copy, from its manifest: the server part's, else the Kettle part's (CWBA-841). */
  public static Optional<String> previousVersion( Path system, String id ) {
    for ( Layout l : layouts( system ) ) {
      Path m = l.previousManifest( id );
      if ( Files.isRegularFile( m ) ) {
        try {
          com.fasterxml.jackson.databind.JsonNode v =
            new com.fasterxml.jackson.databind.ObjectMapper().readTree( m.toFile() ).path( "version" );
          if ( v.isTextual() ) {
            return Optional.of( v.asText() );
          }
        } catch ( java.io.IOException e ) {
          // an unreadable kept manifest: say nothing about its version
        }
      }
    }
    return Optional.empty();
  }

  /** The manifest of the installed version: the server part's, else the Kettle part's. */
  public static Optional<Manifest> installed( Path system, String id ) {
    for ( Layout l : layouts( system ) ) {
      Optional<Manifest> m = new Stager( l, Clock.systemUTC() ).installed( id );
      if ( m.isPresent() ) {
        return m;
      }
    }
    return Optional.empty();
  }

  /** Every plugin the manager installed, once each: the server part's manifest, else the Kettle part's. */
  public static List<Manifest> installed( Path system, Clock clock ) throws IOException {
    Map<String, Manifest> out = new LinkedHashMap<>();
    for ( Layout l : layouts( system ) ) {
      for ( Manifest m : new Stager( l, clock ).installed() ) {
        out.putIfAbsent( m.id(), m );
      }
    }
    return List.copyOf( out.values() );
  }

  /** The changes waiting for the next start, once per plugin: the server part's, else the Kettle part's. */
  public static List<Stager.Change> pending( Path system, Clock clock ) throws IOException {
    Map<String, Stager.Change> out = new LinkedHashMap<>();
    for ( Layout l : layouts( system ) ) {
      for ( Stager.Change c : new Stager( l, clock ).pending() ) {
        out.putIfAbsent( c.id(), c );
      }
    }
    return List.copyOf( out.values() );
  }

  /**
   * Stages taking the plugin out of every place it is in. Refused, with nothing staged, when it is in neither or when
   * one part can't be taken out.
   */
  public static Stager.Staged stageRemove( Path system, String id, boolean removeData, String user, Clock clock )
    throws PackageRefusedException, IOException {
    List<Layout> where = new ArrayList<>();
    if ( Files.exists( system.resolve( id ) ) ) {
      where.add( server( system ) );
    }
    if ( pdiInstalled( system, id ) ) {
      where.add( pdi( system ) );
    }
    if ( where.isEmpty() ) {
      throw new PackageRefusedException( Refusal.Reason.MISSING_PLUGIN, id + " is not installed" );
    }
    return each( where, id, user, clock, s -> s.stageRemove( id, removeData, user ) );
  }

  /** Stages putting back the kept previous version of every part that has one. */
  public static Stager.Staged stageRollback( Path system, String id, String user, Clock clock )
    throws PackageRefusedException, IOException {
    List<Layout> where = layouts( system ).stream().filter( l -> Files.exists( l.previous( id ) ) ).toList();
    if ( where.isEmpty() ) {
      throw new PackageRefusedException( Refusal.Reason.MISSING_PLUGIN,
        id + " has no kept previous version to go back to" );
    }
    return each( where, id, user, clock, s -> s.stageRollback( id, user ) );
  }

  /** Cancels the waiting change in every place. False when none waited. */
  public static boolean cancel( Path system, String id, String user, Clock clock ) throws IOException {
    boolean any = false;
    for ( Layout l : layouts( system ) ) {
      any |= new Stager( l, clock ).cancel( id, user );
    }
    return any;
  }

  /**
   * Undoes what was staged in the places before, so a refusal in one place leaves nothing staged anywhere.
   *
   * @param staged the places a change was staged in
   */
  static void undo( List<Layout> staged, String id, String user, Clock clock ) {
    for ( Layout l : staged ) {
      try {
        new Stager( l, clock ).cancel( id, user );
      } catch ( IOException e ) {
        org.slf4j.LoggerFactory.getLogger( PluginParts.class ).error(
          "Plugin Manager: the change staged for {} in {} could not be taken back; cancel it", id, l.base(), e );
      }
    }
  }

  @FunctionalInterface
  interface Step {
    Stager.Staged run( Stager s ) throws PackageRefusedException, IOException;
  }

  /** Runs the step in each place in turn; if one refuses, the places before are undone. Returns the first result. */
  private static Stager.Staged each( List<Layout> where, String id, String user, Clock clock, Step step )
    throws PackageRefusedException, IOException {
    List<Layout> done = new ArrayList<>();
    Stager.Staged first = null;
    try {
      for ( Layout l : where ) {
        Stager.Staged s = step.run( new Stager( l, clock ) );
        done.add( l );
        first = first == null ? s : first;
      }
    } catch ( PackageRefusedException | IOException | RuntimeException e ) {
      undo( done, id, user, clock );
      throw e;
    }
    return first;
  }
}
