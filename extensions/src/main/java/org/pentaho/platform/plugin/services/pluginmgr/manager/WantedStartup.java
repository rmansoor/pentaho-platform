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

import com.fasterxml.jackson.databind.ObjectMapper;
import org.pentaho.helix.plugins.PackageRefusedException;
import org.pentaho.helix.plugins.manifest.Manifest;
import org.pentaho.helix.plugins.pkg.Limits;
import org.pentaho.helix.plugins.stage.Layout;
import org.pentaho.helix.plugins.stage.Stager;
import org.pentaho.helix.plugins.wanted.WantedPlan;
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

  private WantedStartup() {
  }

  /** The wanted-state file this server reads, whether or not it exists. */
  public static Path file( Path system, Map<String, String> env ) {
    String named = env.get( ENV );
    return named != null && !named.isBlank() ? Path.of( named.trim() ) : system.resolve( FILE );
  }

  /** Stages what the wanted-state file asks for; never throws. */
  public static void stage( Path system, Clock clock, Map<String, String> env ) {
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
    Stager stager = new Stager( Layout.server( system ), clock );
    List<Manifest> installed = stager.installed();
    Set<String> managed = new HashSet<>();
    installed.forEach( m -> managed.add( m.id() ) );
    Set<String> builtIn = new HashSet<>();
    try ( Stream<Path> s = Files.list( system ) ) {
      s.filter( p -> Files.isDirectory( p, LinkOption.NOFOLLOW_LINKS ) ).map( p -> p.getFileName().toString() )
        .filter( n -> !n.startsWith( "." ) && !managed.contains( n ) ).forEach( builtIn::add );
    }
    Set<String> pending = new HashSet<>();
    stager.pending().forEach( c -> pending.add( c.id() ) );
    List<WantedPlan.Available> available = wanted.packages().isPresent()
      ? WantedPlan.scan( wanted.packages().get() ) : List.of();
    WantedPlan plan = WantedPlan.compute( wanted, installed, builtIn, pending,
      SignInSafety.KNOWN_SIGN_IN_PLUGINS::contains, available );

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
            PluginStager.Staged s = new PluginStager( folders, config.trusted(), config.allowUnsigned(),
              Limits.DEFAULT, clock ).stage( step.pkg(), step.pkg().getFileName().toString(), action, USER,
              "plugins.yaml:" + step.pkg() );
            PluginAudit.line( "wanted-stage-" + action.json(), s.id(), s.version(), USER, "sha256=" + s.sha256()
              + ( s.signedBy() == null ? " unsigned" : " signedBy=" + s.signedBy() ) );
            log.info( "Plugin Manager: plugins.yaml: {} {} {} staged; it applies now", action.json(), s.id(),
              s.version() );
          }
          case REMOVE -> {
            stager.stageRemove( step.id(), false, USER );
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
