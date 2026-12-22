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

import org.pentaho.helix.plugins.stage.Action;
import org.pentaho.helix.plugins.stage.Applier;
import org.pentaho.helix.plugins.stage.Layout;
import org.pentaho.helix.plugins.stage.PluginLock;
import org.pentaho.helix.plugins.stage.StateFile;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * The Plugin Manager's start-up step (CWBA-558): applies the changes staged in {@code system/.plugin-manager/pending/}
 * before any plugin loads, with helix-plugin-core's {@link Applier} (journal, lock, crash recovery), and, once the
 * plugins have loaded, checks that each plugin it put in place did load. It never stops the start: a change that can't
 * be applied is kept in {@code failed/} and recorded, and the server starts with the rest.
 */
public final class PluginStartup {

  private static final Logger log = LoggerFactory.getLogger( PluginStartup.class );
  /** Folders the old Marketplace named while installing, such as cda-2019-05-12; left alone, now only reported. */
  private static final Pattern OLD_DATE_STAMP = Pattern.compile( "[\\w\\-]+-2\\d{3}-[\\d\\-]+" );
  private static final String OLD_DELETE_MARKER = ".plugin-manager-delete";

  private static volatile List<Applier.Result> appliedThisStart = List.of();

  private PluginStartup() {
  }

  /** Runs once per start of the web application, before Spring and the plugins. */
  public static List<Applier.Result> apply( Path system, Clock clock ) {
    oldMarketplaceLeftovers( system, clock );
    Layout layout = Layout.server( system );
    try {
      Applier applier = new Applier( layout, clock );
      if ( !applier.hasWork() ) {
        return List.of();
      }
      List<Applier.Result> results = applier.applyAll();
      for ( Applier.Result r : results ) {
        if ( r.outcome() == Applier.Outcome.APPLIED ) {
          PluginAudit.line( "apply-" + r.action().json(), r.id(), r.version(), "applied at start-up" );
        } else {
          PluginAudit.line( "apply-failed", r.id(), r.version(), r.message() );
          log.error( "Plugin Manager: {} {} {} could not be applied, the server starts without it: {}",
            r.action().json(), r.id(), r.version(), r.message() );
        }
      }
      appliedThisStart = List.copyOf( results );
      return results;
    } catch ( PluginLock.Busy e ) {
      log.error( "Plugin Manager: another process holds {}, so staged plugin changes wait for the next start",
        layout.root().resolve( "lock" ) );
    } catch ( IOException | RuntimeException e ) {
      log.error( "Plugin Manager: staged plugin changes could not be applied; the server starts without them", e );
    }
    return List.of();
  }

  /**
   * After the plugins loaded: a plugin installed, upgraded or rolled back at this start that is not among the loaded
   * plugins is recorded as failed (history event {@code health-failed}) and logged. The administrator can roll it
   * back (CWBA-559).
   */
  public static List<String> checkHealth( Path system, Collection<String> registered, Clock clock ) {
    List<String> failed = new ArrayList<>();
    for ( Applier.Result r : appliedThisStart ) {
      if ( r.outcome() != Applier.Outcome.APPLIED || r.action() == Action.REMOVE || registered.contains( r.id() ) ) {
        continue;
      }
      failed.add( r.id() );
      log.error( "Plugin Manager: {} {} was put in place at this start but did not load; see the plugin messages above."
        + " Roll it back to its previous version if it has one.", r.id(), r.version() );
      PluginAudit.line( "health-failed", r.id(), r.version(), "did not load after " + r.action().json() );
      Map<String, String> event = new LinkedHashMap<>();
      event.put( "at", Instant.now( clock ).toString() );
      event.put( "action", "health-failed" );
      event.put( "id", r.id() );
      event.put( "version", r.version() );
      event.put( "after", r.action().json() );
      try {
        new StateFile( Layout.server( system ).state() ).append( event );
      } catch ( IOException e ) {
        log.warn( "Plugin Manager: the failed start of {} could not be recorded: {}", r.id(), e.getMessage() );
      }
    }
    appliedThisStart = List.of();
    return failed;
  }

  /**
   * The old Marketplace marked folders for deletion and named new ones with a date. The plugin scan no longer acts on
   * either (it deleted and renamed folders, hand-made backups included). A marked folder is moved, never deleted, to
   * .plugin-manager/removed/; a date-named one is left where it is. Both are logged.
   */
  static void oldMarketplaceLeftovers( Path system, Clock clock ) {
    if ( !Files.isDirectory( system ) ) {
      return;
    }
    try ( Stream<Path> kids = Files.list( system ) ) {
      for ( Path dir : (Iterable<Path>) kids.sorted()::iterator ) {
        String name = dir.getFileName().toString();
        if ( name.startsWith( "." ) || !Files.isDirectory( dir ) ) {
          continue;
        }
        if ( Files.exists( dir.resolve( OLD_DELETE_MARKER ) ) ) {
          Path to = system.resolve( Layout.ROOT ).resolve( "removed" )
            .resolve( name + "-" + Instant.now( clock ).toString().replace( ':', '-' ) );
          try {
            Files.createDirectories( to.getParent() );
            Files.move( dir, to );
            log.warn( "Plugin Manager: {} was marked for deletion by the old Marketplace; it was moved to {}, not deleted",
              dir, to );
          } catch ( IOException e ) {
            log.warn( "Plugin Manager: {} is marked for deletion by the old Marketplace and could not be moved: {}",
              dir, e.getMessage() );
          }
        } else if ( OLD_DATE_STAMP.matcher( name ).matches() ) {
          log.warn( "Plugin Manager: {} is named like an old Marketplace install; it is no longer renamed and loads under"
            + " that name", dir );
        }
      }
    } catch ( IOException e ) {
      log.warn( "Plugin Manager: {} could not be listed: {}", system, e.getMessage() );
    }
  }
}
