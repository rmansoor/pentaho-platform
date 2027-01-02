/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package org.pentaho.platform.plugin.services.connectors;

import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.pentaho.helix.plugins.connector.ConnectorDescriptor;
import org.pentaho.helix.plugins.connector.runtime.ConnectorHost;
import org.pentaho.helix.plugins.connector.runtime.ConnectorRegistry;
import org.pentaho.platform.plugin.services.pluginmgr.manager.PluginToggles;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The server's connectors (CWBA-619): the connector plugins installed in {@code pentaho-solutions/system}, loaded once
 * per start by {@link org.pentaho.platform.web.http.context.ConnectorRegistryListener} right after the Plugin Manager
 * has applied staged changes and before Spring starts, so the connection types they add are known when the repository
 * reads its connections. Each connector's driver lives in its own class loader (helix-plugin-core's
 * {@link ConnectorRegistry}), never in WEB-INF/lib or tomcat/lib.
 */
public final class Connectors {

  private static final Logger log = LoggerFactory.getLogger( Connectors.class );

  private static volatile ConnectorRegistry registry;

  /**
   * Markers that make the plugin scan skip a folder (SystemPathXmlPluginProvider); the connectors skip it too
   * (CWBA-632). helix-10.1: PluginInventory.SKIP_MARKERS on helix-rebrand, which helix-10.1 doesn't have yet.
   */
  static final List<String> SKIP_MARKERS = List.of( ".kettle-ignore", ".plugin-manager-delete", PluginToggles.MARKER );

  private Connectors() {
  }

  /** Loads the connectors of {@code system}; a connector that can't be used is logged and left out. */
  public static synchronized ConnectorRegistry start( Path system ) {
    stop();
    ConnectorRegistry r;
    try {
      r = ConnectorRegistry.loadPlugins( plugins( system ), ConnectorRegistry.Options.defaults() );
    } catch ( java.io.IOException | RuntimeException e ) {
      log.error( "Connectors: the installed connectors could not be read; none is available", e );
      return null;
    }
    r.problems().forEach( p -> log.warn( "Connectors: {} is not available: {}", p.connectorId(), p.message() ) );
    r.connectors().forEach( c -> log.info( "Connectors: {} ({}) from plugin {}", c.id(), c.descriptor().name(),
      c.pluginId() ) );
    registry = r;
    ConnectorDialectProvider.forget();
    // CWBA-624b: Kettle in the server (helix-connectors-kettle) uses these connectors, and the server's connections
    // by name, instead of loading its own
    ConnectorHost.setResolver( new ServerConnectionResolver() );
    ConnectorHost.setRegistry( r );
    return r;
  }

  /**
   * The plugin folders whose connectors load: those with a {@code connectors/} folder, except the Plugin Manager's own
   * (a name starting with a dot) and plugins the scan skips, a turned-off plugin included (CWBA-632). Sorted.
   */
  static List<Path> plugins( Path system ) throws java.io.IOException {
    List<Path> out = new ArrayList<>();
    if ( !Files.isDirectory( system ) ) {
      return out;
    }
    try ( DirectoryStream<Path> s = Files.newDirectoryStream( system ) ) {
      for ( Path p : s ) {
        String name = p.getFileName().toString();
        if ( name.startsWith( "." ) || !Files.isDirectory( p.resolve( ConnectorDescriptor.FOLDER ), LinkOption.NOFOLLOW_LINKS ) ) {
          continue;
        }
        if ( SKIP_MARKERS.stream().anyMatch( m -> Files.exists( p.resolve( m ) ) ) ) {
          log.info( "Connectors: the connectors of plugin {} don't load: it is turned off or being removed", name );
          continue;
        }
        String reserved = reservedConnector( p );
        if ( reserved != null ) {
          log.error( "Connectors: the connectors of plugin {} don't load: the connector id {} is kept for the server's own "
            + "settings (helix.{}.*)", name, reserved, reserved );
          continue;
        }
        out.add( p );
      }
    }
    out.sort( null );
    return out;
  }

  /**
   * CWBA-1061: connector ids that are the server's own setting names ({@code helix.<name>.*}). A connector reads its
   * server settings as {@code helix.<connector id>.<name>} (a server-choice), so its id must never be one of these: a
   * plugin with such a connector doesn't load.
   */
  public static final Set<String> RESERVED_IDS = Set.of( "admin", "audit", "auth", "carte", "connector", "connectors",
    "console", "data-access", "dataset", "datasets", "download", "grants", "helix", "import", "kettle", "login", "oauth",
    "pdi", "platform", "plugin", "plugins", "provides", "patched", "prpt", "repository", "samples", "scheduler",
    "scope", "search", "secrets", "security", "server", "session", "sso", "studio", "system", "tray", "vfs", "worker",
    "workers" );

  /** The first connector id of {@code plugin} (its {@code connectors/<id>/} folders) that is reserved, or null. */
  static String reservedConnector( Path plugin ) throws java.io.IOException {
    try ( DirectoryStream<Path> s = Files.newDirectoryStream( plugin.resolve( ConnectorDescriptor.FOLDER ) ) ) {
      for ( Path c : s ) {
        String id = c.getFileName().toString();
        if ( RESERVED_IDS.contains( id.toLowerCase( java.util.Locale.ROOT ) ) ) {
          return id;
        }
      }
    }
    return null;
  }

  /** The loaded connectors, if the server has loaded them. */
  public static Optional<ConnectorRegistry> registry() {
    return Optional.ofNullable( registry );
  }

  /**
   * The URL rules of the loaded JDBC connectors (CWBA-625), for the report engine's JDBC policy, which reads them by
   * name so it needs no platform library: for each, "id", "prefixes" (its URL prefixes) and "driverClass". Only
   * connectors that loaded give rules; one waiting for its driver, or refused, gives none.
   */
  public static List<Map<String, Object>> urlRules() {
    ConnectorRegistry r = registry;
    if ( r == null ) {
      return List.of();
    }
    List<Map<String, Object>> out = new ArrayList<>();
    for ( ConnectorRegistry.Connector c : r.connectors() ) {
      ConnectorDescriptor d = c.descriptor();
      if ( d.kind() == ConnectorDescriptor.Kind.JDBC && d.jdbc() != null && !d.jdbc().urlPrefixes().isEmpty() ) {
        out.add( Map.of( "id", d.id(), "prefixes", List.copyOf( d.jdbc().urlPrefixes() ), "driverClass",
          d.jdbc().driverClass() ) );
      }
    }
    return List.copyOf( out );
  }

  /** Unloads every connector (the server stops). */
  public static synchronized void stop() {
    ConnectorRegistry r = registry;
    registry = null;
    ConnectorDialectProvider.forget();
    if ( r != null ) {
      ConnectorHost.setResolver( null );
      ConnectorHost.setRegistry( null );
      r.close();
    }
  }
}
