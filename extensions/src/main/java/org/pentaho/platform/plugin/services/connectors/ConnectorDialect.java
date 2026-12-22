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

import java.sql.Driver;
import java.sql.SQLException;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.pentaho.database.DatabaseDialectException;
import org.pentaho.database.dialect.GenericDatabaseDialect;
import org.pentaho.database.model.DatabaseAccessType;
import org.pentaho.database.model.DatabaseType;
import org.pentaho.database.model.IDatabaseConnection;
import org.pentaho.database.model.IDatabaseType;
import org.pentaho.helix.plugins.connector.ConnectorDescriptor;
import org.apache.commons.text.StringEscapeUtils;
import org.pentaho.helix.plugins.connector.runtime.ConnectorRegistry;
import org.pentaho.platform.engine.services.connection.datasource.dbcp.ConnectorSecrets;
import org.pentaho.platform.engine.services.connection.datasource.dbcp.IConnectorDialect;

/**
 * The connection type of one JDBC connector (CWBA-619). Its type's short name is {@code CONNECTOR_<ID>}; the URL is
 * built from the connector's template only, with each value checked so that a setting can't add URL options; the
 * driver is the connector's own and is never looked up with {@code Class.forName}.
 */
public class ConnectorDialect extends GenericDatabaseDialect implements IConnectorDialect {

  private static final long serialVersionUID = 1L;

  /** Characters a value may have in a JDBC URL: no ; ? & = / # % quotes, spaces or braces that could add options. */
  static final Pattern SAFE_VALUE = Pattern.compile( "^[A-Za-z0-9._~:\\[\\]-]+$" );
  private static final Pattern PLACEHOLDER = Pattern.compile( "\\{([^{}]*)\\}" );
  /** Settings that are fields of every connection, not attributes. */
  private static final Set<String> FIELDS = Set.of( "host", "port", "database", "user", ConnectorSecrets.PASSWORD );

  private final transient ConnectorRegistry.Connector connector;
  private final ConnectorDescriptor descriptor;
  private final DatabaseType type;

  ConnectorDialect( ConnectorRegistry.Connector connector ) {
    this.connector = connector;
    this.descriptor = connector.descriptor();
    Object port = descriptor.property( "port" ).map( ConnectorDescriptor.Property::defaultValue ).orElse( null );
    int defaultPort = port instanceof Number n ? n.intValue() : -1;
    this.type = new DatabaseType( descriptor.name(), shortName( descriptor.id() ), List.of( DatabaseAccessType.NATIVE ),
      defaultPort, null );
  }

  /** The type short name of a connector's connections: {@code CONNECTOR_POSTGRESQL}. */
  public static String shortName( String connectorId ) {
    return "CONNECTOR_" + connectorId.toUpperCase( Locale.ROOT ).replace( '-', '_' );
  }

  @Override
  public String connectorId() {
    return descriptor.id();
  }

  @Override
  public Driver connectorDriver() {
    return connector.driver().orElseThrow( () -> new IllegalStateException( descriptor.id() + " is not JDBC" ) );
  }

  @Override
  public IDatabaseType getDatabaseType() {
    return type;
  }

  @Override
  public int getDefaultDatabasePort() {
    return type.getDefaultDatabasePort();
  }

  @Override
  public String getNativeDriver() {
    return descriptor.jdbc().driverClass();
  }

  @Override
  public String getNativeJdbcPre() {
    return descriptor.jdbc().urlPrefixes().get( 0 );
  }

  @Override
  public String[] getUsedLibraries() {
    return new String[ 0 ];
  }

  @Override
  public boolean supportsOptionsInURL() {
    return false;
  }

  /** The connector's URL template filled from the connection's settings. */
  @Override
  public String getURL( IDatabaseConnection connection ) throws DatabaseDialectException {
    String template = descriptor.jdbc().urlTemplate();
    Matcher m = PLACEHOLDER.matcher( template );
    StringBuilder url = new StringBuilder();
    while ( m.find() ) {
      String name = m.group( 1 );
      String value = value( connection, name );
      if ( value == null || value.isEmpty() ) {
        String label = descriptor.property( name ).map( ConnectorDescriptor.Property::label ).orElse( name );
        throw new DatabaseDialectException( "The connection needs a value for " + label );
      }
      if ( !SAFE_VALUE.matcher( value ).matches() ) {
        String label = descriptor.property( name ).map( ConnectorDescriptor.Property::label ).orElse( name );
        throw new DatabaseDialectException( label + " may only hold letters, digits and . _ ~ : - [ ]" );
      }
      m.appendReplacement( url, Matcher.quoteReplacement( value ) );
    }
    m.appendTail( url );
    String result = url.toString();
    if ( !descriptor.jdbc().accepts( result ) ) {
      throw new DatabaseDialectException( "The URL does not start with one of the connector's prefixes" );
    }
    return result;
  }

  /** Options are never added to a connector's URL: the template is the whole URL. */
  @Override
  public String getURLWithExtraOptions( IDatabaseConnection connection ) throws DatabaseDialectException {
    return getURL( connection );
  }

  @Override
  public Set<String> secretProperties() {
    return new LinkedHashSet<>( descriptor.secretProperties() );
  }

  @Override
  public Map<String, String> settings( IDatabaseConnection connection ) {
    Map<String, String> settings = new LinkedHashMap<>();
    for ( ConnectorDescriptor.Property p : descriptor.properties() ) {
      if ( !p.secret() ) {
        String v = value( connection, p.name() );
        settings.put( p.name(), v == null ? "" : v.trim() );
      }
    }
    return settings;
  }

  /**
   * The user, the password and every setting the URL template doesn't use, as the connector names them; secrets are
   * decrypted ({@link ConnectorSecrets#reveal}). Secrets never go into the URL, which can end up in a log.
   */
  @Override
  public Properties connectionProperties( IDatabaseConnection connection ) {
    Properties props = new Properties();
    String user = connection.getUsername();
    if ( user != null && !user.isEmpty() ) {
      props.put( "user", StringEscapeUtils.unescapeHtml4( user ) );
    }
    String password = ConnectorSecrets.reveal( connection, ConnectorSecrets.PASSWORD );
    if ( password != null && !password.isEmpty() ) {
      props.put( "password", StringEscapeUtils.unescapeHtml4( password ) );
    }
    Set<String> inUrl = new LinkedHashSet<>();
    Matcher m = PLACEHOLDER.matcher( descriptor.jdbc().urlTemplate() );
    while ( m.find() ) {
      inUrl.add( m.group( 1 ) );
    }
    for ( ConnectorDescriptor.Property p : descriptor.properties() ) {
      if ( FIELDS.contains( p.name() ) || inUrl.contains( p.name() ) ) {
        continue;
      }
      String v = p.secret() ? ConnectorSecrets.reveal( connection, p.name() ) : value( connection, p.name() );
      if ( v != null && !v.isEmpty() ) {
        props.put( p.name(), v );
      }
    }
    return props;
  }

  private String value( IDatabaseConnection c, String name ) {
    String v = switch ( name ) {
      case "host" -> c.getHostname();
      case "port" -> c.getDatabasePort();
      case "database" -> c.getDatabaseName();
      case "user" -> c.getUsername();
      default -> null;
    };
    if ( v == null || v.isEmpty() ) {
      Map<String, String> attributes = c.getAttributes();
      v = attributes == null ? null : attributes.get( name );
    }
    if ( v == null || v.isEmpty() ) {
      Object def = descriptor.property( name ).map( ConnectorDescriptor.Property::defaultValue ).orElse( null );
      v = def == null ? null : String.valueOf( def );
    }
    return v;
  }

  /** Usable while the connector that made it is still the one loaded under its id. */
  @Override
  public boolean isUsable() {
    return Connectors.registry().flatMap( r -> r.connector( descriptor.id() ) ).map( c -> c == connector )
      .orElse( false );
  }

  @Override
  public boolean initialize( String classname ) {
    return isUsable() && descriptor.jdbc().driverClass().equals( classname );
  }

  @Override
  public Driver getDriver( String url ) {
    if ( !isUsable() || !descriptor.jdbc().accepts( url ) ) {
      return null;
    }
    try {
      Driver d = connectorDriver();
      return d.acceptsURL( url ) ? d : null;
    } catch ( SQLException e ) {
      return null;
    }
  }
}
