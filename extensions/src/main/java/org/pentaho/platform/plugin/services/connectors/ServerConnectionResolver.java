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

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Properties;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.Supplier;
import org.pentaho.database.DatabaseDialectException;
import org.pentaho.database.IDatabaseDialect;
import org.pentaho.database.model.IDatabaseConnection;
import org.pentaho.database.service.IDatabaseDialectService;
import org.pentaho.helix.connector.spi.ConnectorException;
import org.pentaho.helix.plugins.connector.runtime.ConnectionResolver;
import org.pentaho.platform.api.engine.IPentahoSession;
import org.pentaho.platform.api.repository.datasource.DatasourceMgmtServiceException;
import org.pentaho.platform.api.repository.datasource.IDatasourceMgmtService;
import org.pentaho.platform.engine.core.system.PentahoSessionHolder;
import org.pentaho.platform.engine.core.system.PentahoSystem;
import org.pentaho.platform.engine.core.system.SystemSessions;
import org.pentaho.platform.engine.services.connection.datasource.dbcp.IConnectorDialect;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Gives Kettle in the server a saved connection's details by its name (CWBA-624b), so a transformation that names a
 * connection of a connector's type opens it the way the server's own pools do: the URL with its extra options, the
 * user, the password and the connector's other settings, the secrets decrypted here and only in memory.
 *
 * <p>The connection is read as the user of the current session, who must be able to read it, as when a report uses
 * it. Without a session, or when there is no such connection of that connector, there is nothing to resolve and Kettle
 * uses the transformation's own settings.
 *
 * <p>Runs without a signed-in user resolve as the user they belong to, never as the system: a scheduled run is
 * started by the scheduler inside a session of the schedule's owner ({@code SecurityHelper.runAsUser}), and the run's
 * threads inherit that session. A system session (one the platform marked as its own, {@link SystemSessions}: those of
 * {@code SecurityHelper.runAsSystem}, the start-up identity and the repository's administrator) is refused outright,
 * whatever its name, so a run that lost its owner fails
 * instead of reading connections with the system's rights. Tray and Carte workers never come here: they use run grants
 * minted for the run's owner (CWBA-624d).
 */
public class ServerConnectionResolver implements ConnectionResolver {

  /**
   * The connection attribute behind "Usable by workers" (CWBA-624d): {@code N} keeps the connection on the server, so
   * its details never go to a worker or the PDI designer. Absent or anything else means usable (the default).
   */
  public static final String USABLE_BY_WORKERS = "HELIX_USABLE_BY_WORKERS";

  /** Refused because the connection is kept on the server. */
  public static final class ServerOnlyException extends ConnectorException {
    public ServerOnlyException() {
      super( ConnectorException.Reason.AUTH, "the connection is kept on the server" );
    }
  }

  private static final Logger log = LoggerFactory.getLogger( ServerConnectionResolver.class );

  private final Supplier<IPentahoSession> session;
  /** Whether a session is the platform's own (CWBA-789): the system acts under a real account's name, "admin". */
  private final Predicate<IPentahoSession> system;
  private final Function<IPentahoSession, IDatasourceMgmtService> connections;
  private final Function<IPentahoSession, IDatabaseDialectService> dialects;
  private boolean outsideServer;

  public ServerConnectionResolver() {
    this( PentahoSessionHolder::getSession, SystemSessions::isSystem,
      s -> PentahoSystem.get( IDatasourceMgmtService.class, s ),
      s -> PentahoSystem.get( IDatabaseDialectService.class, s ) );
  }

  ServerConnectionResolver( Supplier<IPentahoSession> session, Predicate<IPentahoSession> system,
                            Function<IPentahoSession, IDatasourceMgmtService> connections,
                            Function<IPentahoSession, IDatabaseDialectService> dialects ) {
    this.session = session;
    this.system = system;
    this.connections = connections;
    this.dialects = dialects;
  }

  /**
   * The same resolver for a client outside the server (the PDI designer): a connection whose "Usable by workers"
   * switch is off is refused with {@link ServerOnlyException}.
   */
  public ServerConnectionResolver outsideServer() {
    this.outsideServer = true;
    return this;
  }

  /** Whether a connection's details may leave the server: on unless its switch says {@code N}. */
  public static boolean usableOutsideServer( IDatabaseConnection connection ) {
    java.util.Map<String, String> a = connection.getAttributes();
    String v = a == null ? null : a.get( USABLE_BY_WORKERS );
    return v == null || !( "N".equalsIgnoreCase( v.trim() ) || "false".equalsIgnoreCase( v.trim() ) );
  }

  @Override
  public Optional<Resolved> resolve( String connectorId, String connectionName ) {
    IPentahoSession s = session.get();
    if ( s == null || connectionName == null || connectionName.isBlank() ) {
      return Optional.empty();
    }
    if ( system.test( s ) ) {
      log.warn( "Connectors: the connection {} was asked for in a system session; it is only resolved for the user a "
        + "run belongs to", connectionName );
      throw new ConnectorException( ConnectorException.Reason.AUTH,
        "connections are only resolved for the user a run belongs to, not for the system" );
    }
    IDatasourceMgmtService service = connections.apply( s );
    if ( service == null ) {
      return Optional.empty();
    }
    IDatabaseConnection connection;
    try {
      connection = service.getDatasourceByName( connectionName );
    } catch ( DatasourceMgmtServiceException | RuntimeException e ) {
      // not readable by this user, or not there: the transformation's own settings apply
      log.debug( "Connectors: the connection {} isn't available to {}", connectionName, s.getName() );
      return Optional.empty();
    }
    if ( connection == null || connection.getDatabaseType() == null
      || !ConnectorDialect.shortName( connectorId ).equals( connection.getDatabaseType().getShortName() ) ) {
      return Optional.empty();
    }
    if ( outsideServer && !usableOutsideServer( connection ) ) {
      throw new ServerOnlyException();
    }
    IDatabaseDialectService dialectService = dialects.apply( s );
    IDatabaseDialect dialect = dialectService == null ? null : dialectService.getDialect( connection );
    if ( !( dialect instanceof IConnectorDialect connector ) || !connector.isUsable() ) {
      throw new ConnectorException( ConnectorException.Reason.CONFIG,
        "its connector " + connectorId + " isn't loaded on the server" );
    }
    String url;
    try {
      url = dialect.getURLWithExtraOptions( connection );
    } catch ( DatabaseDialectException e ) {
      throw new ConnectorException( ConnectorException.Reason.CONFIG, "its URL can't be made: " + e.getMessage() );
    }
    Properties props;
    try {
      props = connector.connectionProperties( connection );
    } catch ( RuntimeException e ) {
      // a secret that can't be decrypted: say so without the value
      throw new ConnectorException( ConnectorException.Reason.CONFIG, "its secret settings can't be read" );
    }
    Map<String, String> out = new HashMap<>();
    props.stringPropertyNames().forEach( k -> out.put( k, props.getProperty( k ) ) );
    log.debug( "Connectors: the connection {} resolved for {} in Kettle", connectionName, s.getName() );
    return Optional.of( new Resolved( url, out ) );
  }
}
