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

package org.pentaho.platform.plugin.services.connectors;

import java.nio.file.Path;
import java.util.Optional;
import org.pentaho.helix.plugins.connector.runtime.ConnectorRegistry;
import org.pentaho.helix.plugins.connector.runtime.CustomerDrivers;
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
  private static volatile Path drivers;

  private Connectors() {
  }

  /** Loads the connectors of {@code system}; a connector that can't be used is logged and left out. */
  public static synchronized ConnectorRegistry start( Path system ) {
    stop();
    drivers = system.resolve( CustomerDrivers.FOLDER );
    ConnectorRegistry r;
    try {
      r = ConnectorRegistry.load( system, ConnectorRegistry.Options.defaults() );
    } catch ( java.io.IOException | RuntimeException e ) {
      log.error( "Connectors: the installed connectors could not be read; none is available", e );
      return null;
    }
    r.problems().forEach( p -> log.warn( "Connectors: {} is not available: {}", p.connectorId(), p.message() ) );
    r.connectors().forEach( c -> log.info( "Connectors: {} ({}) from plugin {}", c.id(), c.descriptor().name(),
      c.pluginId() ) );
    registry = r;
    ConnectorDialectProvider.forget();
    return r;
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

  /** Unloads every connector (the server stops). */
  public static synchronized void stop() {
    ConnectorRegistry r = registry;
    registry = null;
    ConnectorDialectProvider.forget();
    if ( r != null ) {
      r.close();
    }
  }
}
