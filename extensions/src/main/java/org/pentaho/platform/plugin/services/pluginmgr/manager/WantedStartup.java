/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package org.pentaho.platform.plugin.services.pluginmgr.manager;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.pentaho.helix.plugins.PackageRefusedException;
import org.pentaho.helix.plugins.manifest.Manifest;
import org.pentaho.helix.plugins.stage.Layout;
import org.pentaho.helix.plugins.stage.Stager;
import org.pentaho.helix.plugins.wanted.WantedPlan;
import org.pentaho.helix.plugins.wanted.WantedSources;
import org.pentaho.helix.plugins.wanted.WantedState;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Clock;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;

/**
 * {@code plugins.yaml} at start-up (CWBA-566): before the staged changes are applied, the server stages what it takes
 * to match the wanted-state file ({@code system/plugins.yaml}, or the file {@link #ENV} names), so they apply in the
 * same start. Each package is checked as for any other install. Nothing here ever stops the server from starting: a
 * bad file or a plugin that can't be matched is logged, recorded in {@code .plugin-manager/wanted.json} for the Plugins
 * page, and tried again at the next start. Rules in helix-plugin-core's docs/wanted-state.md.
 */
public final class WantedStartup {

  public static final String ENV = "HELIX_PLUGINS_FILE";
  public static final String FILE = "plugins.yaml";
  /** The last start's result, for the Plugins page. */
  public static final String REPORT = "wanted.json";
  /** Who wanted-state changes are staged by. */
  public static final String USER = "plugins.yaml";

  private static final Logger log = LoggerFactory.getLogger( WantedStartup.class );
  private static final ObjectMapper JSON = new ObjectMapper();
  /** What the Plugins page says about a deferred removal until the check runs (CWBA-704). */
  static final String DEFERRED_MESSAGE = "has connectors: it is removed at the next start only if no connection uses"
    + " them (checked once the repository is up)";
  /** Removals of connector plugins deferred until the repository is up (CWBA-704). */
  private static final Set<String> deferred = java.util.concurrent.ConcurrentHashMap.newKeySet();

  private WantedStartup() {
  }

  /** The wanted-state file this server reads, whether or not it exists. */
  public static Path file( Path system, Map<String, String> env ) {
    String named = env.get( ENV );
    return named != null && !named.isBlank() ? Path.of( named.trim() ) : system.resolve( FILE );
  }

  /** Stages what the wanted-state file asks for; never throws. */
  public static void stage( Path system, Clock clock, Map<String, String> env ) {
    deferred.clear();
    PluginManagerFolders folders = new PluginManagerFolders( system );
    Path report = folders.root().resolve( REPORT );
    Path file = file( system, env );
    try {
      if ( !Files.isRegularFile( file ) ) {
        if ( env.get( ENV ) != null && !env.get( ENV ).isBlank() ) {
          log.error( "Plugin Manager: {} names {}, which is not a file; no wanted plugins are applied", ENV, file );
          write( report, file, clock, List.of(), ENV + " names " + file + ", which is not a file" );
        } else {
          Files.deleteIfExists( report );
        }
        return;
      }
      WantedState wanted;
      try {
        wanted = WantedState.read( file );
      } catch ( WantedState.Invalid e ) {
        log.error( "Plugin Manager: {}; no wanted plugins are applied at this start", e.getMessage() );
        PluginAudit.line( "wanted-invalid", null, null, USER, e.getMessage() );
        write( report, file, clock, List.of(), e.getMessage() );
        return;
      }
      List<Map<String, Object>> steps = apply( folders, wanted, clock );
      write( report, file, clock, steps, null );
    } catch ( Exception | LinkageError e ) {
      log.error( "Plugin Manager: {} could not be applied; the server starts with the plugins it has", file, e );
      try {
        write( report, file, clock, List.of(), "it could not be applied: " + e );
      } catch ( IOException | RuntimeException ignored ) {
        // the log has it
      }
    }
  }

  private static List<Map<String, Object>> apply( PluginManagerFolders folders, WantedState wanted, Clock clock )
    throws IOException {
    Path system = folders.system();
    // plugins in system/ and plugins with only a pdi/ part in the server's Kettle plugins (CWBA-589)
    List<Manifest> installed = PluginParts.installed( system, clock );
    Set<String> managed = new HashSet<>();
    installed.forEach( m -> managed.add( m.id() ) );
    Set<String> builtIn = new HashSet<>();
    try ( Stream<Path> s = Files.list( system ) ) {
      s.filter( p -> Files.isDirectory( p, LinkOption.NOFOLLOW_LINKS ) ).map( p -> p.getFileName().toString() )
        .filter( n -> !n.startsWith( "." ) && !managed.contains( n ) ).forEach( builtIn::add );
    }
    // what each waiting change does: one that already does what the file wants applies at this start (CWBA-712)
    List<org.pentaho.helix.plugins.stage.Stager.Change> pending = PluginParts.pending( system, clock );
    // packages from the packages folder and, with catalog: <mirror>, from the catalog mirror (CWBA-568)
    try ( WantedSources sources = WantedSources.open( wanted, Layout.server( system ) ) ) {
      sources.warnings().forEach( w -> log.warn( "Plugin Manager: plugins.yaml: {}", w ) );
      WantedPlan plan = sources.fetch( WantedPlan.compute( wanted, installed, builtIn, pending,
        SignInSafety.KNOWN_SIGN_IN_PLUGINS::contains, sources.available() ) );
      return apply( folders, plan, sources, clock );
    }
  }

  private static List<Map<String, Object>> apply( PluginManagerFolders folders, WantedPlan plan, WantedSources sources,
                                                  Clock clock ) throws IOException {
    Path system = folders.system();
    PluginManagerConfig config = null;
    List<Map<String, Object>> out = new ArrayList<>();
    for ( WantedPlan.Step step : plan.steps() ) {
      Map<String, Object> o = new LinkedHashMap<>();
      o.put( "kind", step.kind().json() );
      o.put( "id", step.id() );
      o.put( "from", step.from() );
      o.put( "to", step.to() );
      o.put( "message", step.message() );
      try {
        switch ( step.kind() ) {
          case INSTALL, UPGRADE -> {
            config = config != null ? config : PluginManagerConfig.load( folders );
            PluginStager.Action action = step.kind() == WantedPlan.Kind.INSTALL ? PluginStager.Action.INSTALL
              : PluginStager.Action.UPGRADE;
            PluginStager.Staged s = new PluginStager( folders, config.trusted(), config.allowUnsigned(), clock ).stage( step.pkg(), step.pkg().getFileName().toString(), action, USER,
              "plugins.yaml:" + sources.source( step.pkg() ) );
            PluginAudit.line( "wanted-stage-" + action.json(), s.id(), s.version(), USER, "sha256=" + s.sha256()
              + ( s.signedBy() == null ? " unsigned" : " signedBy=" + s.signedBy() ) );
            log.info( "Plugin Manager: plugins.yaml: {} {} {} staged; it applies now", action.json(), s.id(),
              s.version() );
          }
          case REMOVE -> {
            if ( org.pentaho.platform.plugin.services.connectors.ConnectorUse.hasConnectors(
              system.resolve( step.id() ) ) ) {
              // CWBA-704: connections may use its connectors; that is known only once the repository is up
              deferred.add( step.id() );
              o.put( "message", DEFERRED_MESSAGE );
              PluginAudit.line( "wanted-remove-deferred", step.id(), step.from(), USER, "has connectors" );
              log.info( "Plugin Manager: plugins.yaml: remove {} (remove-others) waits until the repository is up: "
                + "it has connectors, so it is removed at the next start only if no connection uses them", step.id() );
              break;
            }
            PluginParts.stageRemove( system, step.id(), false, USER, clock );
            PluginAudit.line( "wanted-stage-remove", step.id(), step.from(), USER, "not listed; remove-others" );
            log.info( "Plugin Manager: plugins.yaml: remove {} staged (remove-others); its data is kept; it applies "
              + "now", step.id() );
          }
          case PROBLEM -> {
            PluginAudit.line( "wanted-problem", step.id(), step.to(), USER, step.message() );
            log.warn( "Plugin Manager: plugins.yaml: {}: {}", step.id(), step.message() );
          }
          default -> {
            // in place
          }
        }
      } catch ( PackageRefusedException e ) {
        o.put( "kind", WantedPlan.Kind.PROBLEM.json() );
        o.put( "message", e.getMessage() );
        PluginAudit.line( "wanted-refused", step.id(), step.to(), USER, e.getMessage() );
        log.warn( "Plugin Manager: plugins.yaml: {} {} was refused: {}", step.id(), step.to(), e.getMessage() );
      }
      out.add( o );
    }
    return out;
  }

  /** Connection lists for {@link #checkDeferredRemovals}: all saved connections, read with system rights. */
  @FunctionalInterface
  public interface Connections {
    java.util.Collection<org.pentaho.database.model.IDatabaseConnection> all() throws Exception;
  }

  /** The removals of connector plugins this start deferred until the repository is up. */
  public static List<String> deferredRemovals() {
    return List.copyOf( deferred );
  }

  /**
   * Once the repository is up (CWBA-704): each connector plugin whose removal {@code plugins.yaml} asked for at this
   * start is staged for removal at the next start if no saved connection uses its connectors; otherwise it stays, and
   * the Plugins page says which connections use it. Never throws.
   *
   * @return the plugins that stay because connections use them
   */
  public static List<String> checkDeferredRemovals( Path system, Clock clock, Connections connections ) {
    List<String> ids = deferredRemovals();
    deferred.clear();
    if ( ids.isEmpty() ) {
      return List.of();
    }
    java.util.Collection<org.pentaho.database.model.IDatabaseConnection> all;
    try {
      all = connections.all();
    } catch ( Exception | LinkageError e ) {
      log.error( "Plugin Manager: plugins.yaml: the connections could not be read, so {} {} not removed", ids,
        ids.size() == 1 ? "is" : "are", e );
      ids.forEach( id -> report( system, id, "problem", "isn't removed: the connections that may use its connectors"
        + " could not be read; it is tried again at the next start" ) );
      return List.of();
    }
    List<String> inUse = new ArrayList<>();
    Stager stager = new Stager( Layout.server( system ), clock );
    for ( String id : ids ) {
      try {
        List<String> names = org.pentaho.platform.plugin.services.connectors.ConnectorUse.connectionsUsing(
          org.pentaho.platform.plugin.services.connectors.ConnectorUse.connectorIds( system.resolve( id ) ), all );
        if ( names.isEmpty() ) {
          stager.stageRemove( id, false, USER );
          PluginAudit.line( "wanted-stage-remove", id, null, USER, "not listed; remove-others; no connection uses it" );
          log.info( "Plugin Manager: plugins.yaml: no connection uses the connectors of {}: it is removed at the next"
            + " start; its data is kept", id );
          report( system, id, "remove", "no connection uses its connectors: it is removed at the next start" );
        } else {
          inUse.add( id );
          PluginAudit.line( "wanted-remove-in-use", id, null, USER, names.size() + " connection(s)" );
          log.warn( "Plugin Manager: plugins.yaml: {} isn't removed: its connectors are used by {} connection(s)", id,
            names.size() );
          // the Plugins page is for administrators, who may read the connections: count only, no names
          report( system, id, "problem", "isn't removed: its connectors are used by " + names.size()
            + ( names.size() == 1 ? " connection" : " connections" ) + ". Change or delete those connections, or"
            + " list the plugin in plugins.yaml" );
        }
      } catch ( IOException | PackageRefusedException | RuntimeException e ) {
        log.error( "Plugin Manager: plugins.yaml: the removal of {} could not be staged", id, e );
        report( system, id, "problem", "isn't removed: " + e.getMessage() );
      }
    }
    return inUse;
  }

  /** Changes the report's step for {@code id} (CWBA-704); a report that can't be changed is left as it is. */
  private static void report( Path system, String id, String kind, String message ) {
    Path report = new PluginManagerFolders( system ).root().resolve( REPORT );
    try {
      if ( !Files.isRegularFile( report ) ) {
        return;
      }
      @SuppressWarnings( "unchecked" )
      Map<String, Object> body = JSON.readValue( report.toFile(), Map.class );
      Object steps = body.get( "steps" );
      if ( steps instanceof List<?> list ) {
        for ( Object o : list ) {
          if ( o instanceof Map<?, ?> m && id.equals( m.get( "id" ) ) ) {
            @SuppressWarnings( "unchecked" )
            Map<String, Object> step = (Map<String, Object>) m;
            step.put( "kind", kind );
            step.put( "message", message );
          }
        }
      }
      Path tmp = report.resolveSibling( REPORT + ".tmp" );
      Files.write( tmp, JSON.writerWithDefaultPrettyPrinter().writeValueAsBytes( body ) );
      Files.move( tmp, report, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE );
    } catch ( IOException | RuntimeException e ) {
      log.warn( "Plugin Manager: {} could not be updated: {}", report, e.getMessage() );
    }
  }

  private static void write( Path report, Path file, Clock clock, List<Map<String, Object>> steps, String error )
    throws IOException {
    Map<String, Object> body = new LinkedHashMap<>();
    body.put( "file", file.toAbsolutePath().normalize().toString() );
    body.put( "checkedAt", clock.instant().toString() );
    body.put( "error", error );
    body.put( "steps", steps );
    Files.createDirectories( report.getParent() );
    Path tmp = report.resolveSibling( REPORT + ".tmp" );
    Files.write( tmp, JSON.writerWithDefaultPrettyPrinter().writeValueAsBytes( body ) );
    Files.move( tmp, report, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE );
  }

  /** The last start's result: the file, its error, and the steps that weren't in place; empty when there is none. */
  public static Optional<Map<String, Object>> lastReport( Path system ) {
    Path report = new PluginManagerFolders( system ).root().resolve( REPORT );
    if ( !Files.isRegularFile( report ) ) {
      return Optional.empty();
    }
    try {
      @SuppressWarnings( "unchecked" )
      Map<String, Object> body = JSON.readValue( report.toFile(), Map.class );
      return Optional.of( body );
    } catch ( IOException e ) {
      return Optional.empty();
    }
  }
}
