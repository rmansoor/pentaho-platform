/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package org.pentaho.platform.plugin.services.connectors;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Function;
import org.pentaho.database.model.IDatabaseConnection;
import org.pentaho.helix.plugins.connector.runtime.ConnectorRegistry;
import org.pentaho.platform.api.engine.IPentahoSession;
import org.pentaho.platform.api.engine.IPentahoSystemListener;
import org.pentaho.platform.api.repository.datasource.IDatasourceMgmtService;
import org.pentaho.platform.engine.core.system.PentahoSystem;
import org.pentaho.platform.engine.security.SecurityHelper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * CWBA-999: at every start, each saved connection of a built-in type gets the connector that replaced its driver, when
 * that connector is installed ({@link ConnectionUpgrade}). A connection already moved is left alone, so a second start
 * changes nothing, and a connector installed later moves its connections at the next start.
 *
 * <p>Each connection changed gets one line on the audit logger {@value #AUDIT}. Every start that finds a connection
 * of a built-in type writes the report {@code system/logs/connections-upgrade.txt}, which the console shows to those who
 * manage data sources ({@link #last()}). Never stops the server.
 */
public class ConnectionsUpgradeSystemListener implements IPentahoSystemListener {

  public static final String AUDIT = "org.pentaho.helix.audit.connectors";
  private static final Logger log = LoggerFactory.getLogger( ConnectionsUpgradeSystemListener.class );
  private static final Logger audit = LoggerFactory.getLogger( AUDIT );

  /** The report of the last start: when, and one outcome per connection of a built-in type. */
  public record Report( Instant at, List<ConnectionUpgrade.Outcome> outcomes ) { }

  private static volatile Report last = new Report( null, List.of() );

  /** The report of this start (empty before it ran, or when no connection has a built-in type). */
  public static Report last() {
    return last;
  }

  @Override
  public boolean startup( IPentahoSession session ) {
    Optional<ConnectorRegistry> registry = Connectors.registry();
    IDatasourceMgmtService service = PentahoSystem.get( IDatasourceMgmtService.class );
    if ( registry.isEmpty() || service == null ) {
      // without the registry every connection would look "not installed": leave them all for the next start
      log.warn( "Connections upgrade: the connectors didn't load; no connection is moved this time" );
      return true;
    }
    try {
      org.pentaho.platform.api.data.IDBDatasourceService datasources =
        PentahoSystem.get( org.pentaho.platform.api.data.IDBDatasourceService.class );
      Report r = SecurityHelper.getInstance().runAsSystem( () -> run( service, registry.get()::connector,
        name -> {
          if ( datasources != null ) {
            datasources.clearDataSource( name );
          }
        } ) );
      last = r;
      write( r );
    } catch ( Exception e ) {
      log.error( "Connections upgrade: the saved connections could not be checked: " + e.getMessage(), e );
    }
    return true;
  }

  /** Moves what can be moved, marks what can't, and says what it did (no cache to clear: tests). */
  static Report run( IDatasourceMgmtService service,
                     Function<String, Optional<ConnectorRegistry.Connector>> connectors ) throws Exception {
    return run( service, connectors, name -> { } );
  }

  /**
   * Moves what can be moved, marks what can't, and says what it did. {@code forget} drops a changed connection's data
   * source from the server's cache: the start-up listeners before this one made one for every connection, with the
   * old type (a PostgreSQL connection through the platform's own driver in tomcat/lib), which would otherwise go on
   * being used.
   */
  static Report run( IDatasourceMgmtService service,
                     Function<String, Optional<ConnectorRegistry.Connector>> connectors,
                     java.util.function.Consumer<String> forget ) throws Exception {
    List<ConnectionUpgrade.Outcome> outcomes = new ArrayList<>();
    for ( IDatabaseConnection c : service.getDatasources() ) {
      ConnectionUpgrade.Outcome o = ConnectionUpgrade.plan( c, connectors );
      if ( o.kind() == ConnectionUpgrade.Kind.UNCHANGED ) {
        continue;
      }
      try {
        if ( ConnectionUpgrade.apply( c, o, connectors ) ) {
          service.updateDatasourceByName( c.getName(), c );
          forget.accept( c.getName() );
          audit.info( "action=connection-upgrade connection={} from={} connector={} result={}", clean( c.getName() ),
            o.type(), o.connectorId() == null ? "-" : o.connectorId(), o.kind().name().toLowerCase( java.util.Locale.ROOT ) );
        }
        outcomes.add( o );
      } catch ( Exception e ) {
        // this connection stays as it was; the others go on
        log.error( "Connections upgrade: connection '" + clean( c.getName() ) + "' could not be moved: " + e.getMessage() );
        outcomes.add( new ConnectionUpgrade.Outcome( o.connection(), o.type(), ConnectionUpgrade.Kind.NEEDS_ADMINISTRATOR,
          o.connectorId(), "it could not be saved: " + e.getClass().getSimpleName(), java.util.Map.of(), o.notCarried(),
          List.of() ) );
      }
    }
    return new Report( Instant.now(), List.copyOf( outcomes ) );
  }

  private static void write( Report r ) {
    if ( r.outcomes().isEmpty() ) {
      return;
    }
    try {
      Path f = Path.of( PentahoSystem.getApplicationContext().getSolutionPath( "system/logs/connections-upgrade.txt" ) );
      Files.createDirectories( f.getParent() );
      StringBuilder b = new StringBuilder( "Connections of built-in types, " + r.at() + " (CWBA-999)\n" );
      r.outcomes().forEach( o -> b.append( o.line() ).append( '\n' ) );
      Files.writeString( f, b, StandardCharsets.UTF_8 );
      log.info( "Connections upgrade: {} connection(s) of built-in types; see {}", r.outcomes().size(), f );
    } catch ( IOException | RuntimeException e ) {
      log.warn( "Connections upgrade: the report could not be written: " + e.getMessage() );
    }
  }

  private static String clean( String s ) {
    return s == null ? "-" : s.replaceAll( "\\p{Cntrl}", " " );
  }

  @Override
  public void shutdown() {
    // nothing to release
  }
}
