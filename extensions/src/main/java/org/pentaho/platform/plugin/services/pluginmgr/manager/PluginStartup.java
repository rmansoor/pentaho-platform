/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package org.pentaho.platform.plugin.services.pluginmgr.manager;

import org.pentaho.helix.plugins.stage.Action;
import org.pentaho.helix.plugins.stage.Applier;
import org.pentaho.helix.plugins.stage.Layout;
import org.pentaho.helix.plugins.stage.PluginLock;
import org.pentaho.helix.plugins.stage.StateFile;
import org.pentaho.helix.plugins.PackageRefusedException;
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

/**
 * The Plugin Manager's start-up step (CWBA-558): applies the changes staged in {@code system/.plugin-manager/pending/}
 * before any plugin loads, with helix-plugin-core's {@link Applier} (journal, lock, crash recovery), and, once the
 * plugins have loaded, checks that each plugin it put in place did load. It never stops the start: a change that can't
 * be applied is kept in {@code failed/} and recorded, and the server starts with the rest.
 */
public final class PluginStartup {

  private static final Logger log = LoggerFactory.getLogger( PluginStartup.class );

  /** Who a roll back the manager stages by itself is recorded as. */
  public static final String AUTO_ROLLBACK_USER = "plugin-manager (auto-rollback)";
  /** Who start-up changes are recorded as in the audit log (the change itself names who staged it). */
  private static final String START_UP = "plugin-manager (start-up)";

  private static volatile List<Applier.Result> appliedThisStart = List.of();

  private PluginStartup() {
  }

  /**
   * Runs once per start of the web application, before Spring and the plugins: the server parts in system/, then the
   * pdi parts in the server's Kettle plugins folder (CWBA-589), before Kettle scans it.
   */
  public static List<Applier.Result> apply( Path system, Clock clock ) {
    appliedThisStart = List.of();
    // plugins.yaml first (CWBA-566), so what it stages applies in this start; it never throws
    WantedStartup.stage( system, clock, System.getenv() );
    List<Applier.Result> server = apply( PluginParts.server( system ), clock );
    // only server parts register with the platform, so only they are checked after the plugins load
    appliedThisStart = List.copyOf( server );
    List<Applier.Result> all = new ArrayList<>( server );
    all.addAll( apply( PluginParts.pdi( system ), clock ) );
    return List.copyOf( all );
  }

  private static List<Applier.Result> apply( Layout layout, Clock clock ) {
    String where = layout.kind() == Layout.Kind.SERVER ? "" : " in the server's Kettle plugins";
    if ( !Files.isDirectory( layout.root() ) ) {
      // the Plugin Manager was never used on this server: nothing is read or written
      return List.of();
    }
    try {
      Applier applier = new Applier( layout, clock );
      if ( !applier.hasWork() ) {
        return List.of();
      }
      java.util.Set<String> withData = layout.kind() == Layout.Kind.SERVER ? removalsWithData( layout ) : java.util.Set.of();
      List<Applier.Result> results = applier.applyAll();
      for ( Applier.Result r : results ) {
        if ( r.outcome() == Applier.Outcome.APPLIED ) {
          PluginAudit.line( "apply-" + r.action().json(), r.id(), r.version(), START_UP, "applied at start-up" + where );
          if ( r.action() == Action.REMOVE && withData.contains( r.id() ) ) {
            forgetPermissions( layout, r.id() );
          }
        } else {
          PluginAudit.line( "apply-failed", r.id(), r.version(), START_UP, r.message() );
          // so the Plugins page can say so (CWBA-839): the plugin is otherwise just not there
          FailedChanges.record( layout, r.id(), r.version(), r.action() == null ? null : r.action().json(), r.message(),
            clock );
          log.error( "Plugin Manager: {} {} {}{} could not be applied, the server starts without it: {}",
            r.action() == null ? "change" : r.action().json(), r.id(), r.version(), where, r.message() );
        }
      }
      return results;
    } catch ( PluginLock.Busy e ) {
      log.error( "Plugin Manager: another process holds {}, so staged plugin changes wait for the next start",
        layout.root().resolve( "lock" ) );
    } catch ( IOException | RuntimeException e ) {
      log.error( "Plugin Manager: staged plugin changes{} could not be applied; the server starts without them", where,
        e );
    }
    return List.of();
  }

  /** The plugins staged for removal with their data (CWBA-1114), read before the apply deletes their change. */
  static java.util.Set<String> removalsWithData( Layout layout ) {
    java.util.Set<String> out = new java.util.HashSet<>();
    if ( !Files.isDirectory( layout.pending() ) ) {
      return out;
    }
    try ( java.util.stream.Stream<Path> files = Files.list( layout.pending() ) ) {
      for ( Path f : (Iterable<Path>) files::iterator ) {
        String name = f.getFileName().toString();
        if ( !name.endsWith( ".json" ) || name.startsWith( "." ) ) {
          continue;
        }
        try {
          com.fasterxml.jackson.databind.JsonNode a = new com.fasterxml.jackson.databind.ObjectMapper().readTree( f.toFile() );
          if ( "remove".equals( a.path( "action" ).asText() ) && a.path( "removeData" ).asBoolean( false ) ) {
            out.add( name.substring( 0, name.length() - ".json".length() ) );
          }
        } catch ( IOException e ) {
          log.warn( "Plugin Manager: the staged change {} can't be read: {}", f, e.getMessage() );
        }
      }
    } catch ( IOException e ) {
      log.warn( "Plugin Manager: {} can't be listed: {}", layout.pending(), e.getMessage() );
    }
    return out;
  }

  /** Marks the permissions of a plugin removed with its data, for the seeder to take out of every role. */
  private static void forgetPermissions( Layout layout, String id ) {
    try {
      int n = new com.crosswalkdata.platform.pluginmgr.permissions.PermissionRecord( layout.root() )
        .markForget( id );
      if ( n > 0 ) {
        PluginAudit.line( "permissions-forget", id, null, START_UP, n + " permission(s) to be taken out of every role" );
      }
    } catch ( IOException e ) {
      log.error( "Plugin Manager: the permissions of {}, removed with its data, can't be marked to be forgotten; their "
        + "role assignments stay", id, e );
    }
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
      PluginAudit.line( "health-failed", r.id(), r.version(), START_UP, "did not load after " + r.action().json() );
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
      if ( r.action() == Action.UPGRADE
        && PluginManagerConfig.load( new PluginManagerFolders( system ) ).autoRollback() ) {
        try {
          // both parts go back together (CWBA-589)
          PluginParts.stageRollback( system, r.id(), AUTO_ROLLBACK_USER, clock );
          PluginAudit.line( "stage-rollback", r.id(), r.version(), AUTO_ROLLBACK_USER, "the upgrade did not load" );
          log.error( "Plugin Manager: {} goes back to its previous version at the next start (auto-rollback=true)",
            r.id() );
        } catch ( IOException | PackageRefusedException e ) {
          log.error( "Plugin Manager: {} could not be rolled back by itself: {}", r.id(), e.getMessage() );
        }
      }
    }
    appliedThisStart = List.of();
    return failed;
  }
}
