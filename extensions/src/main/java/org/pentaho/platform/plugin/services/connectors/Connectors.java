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
import java.util.TreeSet;
import org.pentaho.helix.plugins.connector.ConnectorDescriptor;
import org.pentaho.helix.plugins.connector.runtime.ConnectorHost;
import org.pentaho.helix.plugins.connector.runtime.ConnectorRegistry;
import org.pentaho.helix.plugins.connector.runtime.CustomerDrivers;
import org.pentaho.helix.plugins.connector.runtime.DriverStore;
import org.pentaho.platform.plugin.services.pluginmgr.manager.PluginInventory;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The server's connectors (CWBA-619): the connector plugins installed in {@code pentaho-solutions/system}, loaded once
 * per start by {@link org.pentaho.platform.web.http.context.ConnectorRegistryListener} right after the Plugin Manager
 * has applied staged changes and before Spring starts, so the connection types they add are known when the repository
 * reads its connections. Each connector's driver lives in its own class loader (helix-plugin-core's
 * {@link ConnectorRegistry}), never in WEB-INF/lib or tomcat/lib. A new connector-only plugin installed while the
 * server runs is added to the same registry ({@link #addLive}, CWBA-633); upgrades and removals wait for a start.
 */
public final class Connectors {

  private static final Logger log = LoggerFactory.getLogger( Connectors.class );

  private static volatile ConnectorRegistry registry;
  private static volatile Path drivers;
  /** The plugins whose connectors were added since the start (CWBA-633), by folder name. */
  private static final Set<String> addedLive = java.util.Collections.synchronizedSet( new TreeSet<>() );

  private Connectors() {
  }

  /**
   * Customer-installed drivers (CWBA-772), before the connectors load: a staged replacement takes effect, and jars put
   * in {@code connector-drivers/<id>/} by hand are checked, then recorded or moved to {@code .refused/}. Each change is
   * an audit line.
   */
  static void applyDriverChanges( Path system, Path drivers ) {
    if ( !java.nio.file.Files.isDirectory( drivers ) ) {
      return;
    }
    org.slf4j.Logger audit = org.slf4j.LoggerFactory.getLogger( "org.pentaho.helix.audit.connectors" );
    DriverStore store = new DriverStore( drivers, java.time.Clock.systemUTC() );
    try {
      for ( ConnectorDescriptor d : DriverStore.customerConnectors( system ) ) {
        try {
          store.startUp( d ).forEach( c -> audit.info( "{} by=start-up", c.line() ) );
        } catch ( java.io.IOException | RuntimeException e ) {
          log.warn( "Connectors: the driver changes of {} could not be applied: {}", d.id(), e.getMessage() );
        }
      }
    } catch ( java.io.IOException e ) {
      log.warn( "Connectors: the customer-installed drivers could not be read: {}", e.getMessage() );
    }
  }

  /** Loads the connectors of {@code system}; a connector that can't be used is logged and left out. */
  public static synchronized ConnectorRegistry start( Path system ) {
    stop();
    addedLive.clear();
    drivers = system.resolve( CustomerDrivers.FOLDER );
    applyDriverChanges( system, drivers );
    ConnectorRegistry r;
    try {
      r = ConnectorRegistry.loadPlugins( plugins( system ), drivers, ConnectorRegistry.Options.defaults() );
    } catch ( java.io.IOException | RuntimeException e ) {
      log.error( "Connectors: the installed connectors could not be read; none is available", e );
      return null;
    }
    r.problems().forEach( p -> log.warn( "Connectors: {} is not available: {}", p.connectorId(), p.message() ) );
    r.connectors().forEach( c -> log.info( "Connectors: {} ({}) from plugin {}", c.id(), c.descriptor().name(),
      c.pluginId() ) );
    registry = r;
    // CWBA-1371: the data folders administrators chose (DuckDB, SQLite), read by the connectors on every connect
    com.crosswalkdata.platform.connectors.DataFolderSettings.start( system );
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
        if ( PluginInventory.SKIP_MARKERS.stream().anyMatch( m -> Files.exists( p.resolve( m ) ) ) ) {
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

  /**
   * Loads the connectors of a plugin installed while the server runs (CWBA-633), into the registry the server started
   * with; nothing already loaded changes. The new connection types are offered at once.
   *
   * @return what was added and what was left out, or empty when the server has not loaded its connectors
   */
  public static synchronized Optional<ConnectorRegistry.Added> addLive( Path plugin ) throws java.io.IOException {
    ConnectorRegistry r = registry;
    if ( r == null ) {
      return Optional.empty();
    }
    String reserved = reservedConnector( plugin );
    if ( reserved != null ) {
      throw new java.io.IOException( "the connector id " + reserved + " is kept for the server's own settings (helix."
        + reserved + ".*)" );
    }
    ConnectorRegistry.Added added = r.add( List.of( plugin ) );
    String name = plugin.getFileName().toString();
    added.problems().forEach( p -> log.warn( "Connectors: {} is not available: {}", p.connectorId(), p.message() ) );
    added.loaded().forEach( c -> log.info( "Connectors: {} ({}) from plugin {}, added while the server runs", c.id(),
      c.descriptor().name(), c.pluginId() ) );
    if ( !added.loaded().isEmpty() || !added.waiting().isEmpty() ) {
      addedLive.add( name );
    }
    ConnectorDialectProvider.forget();
    ConnectorHost.changed();
    return Optional.of( added );
  }

  /** The plugins (folder names) whose connectors were added while the server runs, since it started. */
  public static Set<String> addedLive() {
    synchronized ( addedLive ) {
      return Set.copyOf( addedLive );
    }
  }

  /** The loaded connectors, if the server has loaded them. */
  public static Optional<ConnectorRegistry> registry() {
    return Optional.ofNullable( registry );
  }

  /**
   * The folder of customer-supplied drivers ({@code system/connector-drivers}, CWBA-623), once the server has loaded
   * its connectors.
   */
  public static Optional<Path> drivers() {
    return Optional.ofNullable( drivers );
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
