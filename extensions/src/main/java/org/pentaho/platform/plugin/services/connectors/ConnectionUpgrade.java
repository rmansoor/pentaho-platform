/* Copyright (c) 2026 CrossWalk Data. All rights reserved. */

package org.pentaho.platform.plugin.services.connectors;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.regex.Pattern;
import org.pentaho.database.model.IDatabaseConnection;
import org.pentaho.helix.plugins.connector.ConnectorDescriptor;
import org.pentaho.helix.plugins.connector.runtime.ConnectorRegistry;

/**
 * CWBA-999: a connection saved before connectors (a built-in type such as {@code POSTGRESQL}) gets the connector that
 * replaced its driver, on start-up ({@link ConnectionsUpgradeSystemListener}).
 *
 * <ul>
 * <li>Its host, port, database and user stay in their fields, which {@link ConnectorDialect} reads. Its password stays
 * in the password field, typed: the repository then stores it encrypted with the server's key
 * ({@code ConnectorSecrets.beforeSave}), in place of Kettle's {@code Encr} form.</li>
 * <li>Its extra options for its type that are settings of the connector move to those settings. The others stay on the
 * connection, unused, and are reported.</li>
 * <li><b>Security options are never weakened</b> (reviewer, 2026-12-26): TLS, certificates, trust, encryption, sign-in
 * mechanisms, Kerberos and the like. One the connector can't take exactly, under the same name and with a value it
 * allows, leaves the connection as it is, marked "needs an administrator", and so does a password that uses a
 * variable.</li>
 * <li>A connection whose connector isn't installed stays as it is, marked "connector not installed: &lt;id&gt;"; a later
 * start upgrades it once the connector is there. A type no connector replaces is left alone.</li>
 * </ul>
 */
public final class ConnectionUpgrade {

  /** The attribute that tells why a connection wasn't upgraded; removed once it is. */
  public static final String STATUS =
    org.pentaho.platform.engine.services.connection.datasource.dbcp.PooledDatasourceHelper.UPGRADE_STATUS;

  /**
   * The built-in types that a connector replaces (an explicit table: several connectors share a Kettle type, such as
   * POSTGRESQL for postgresql, alloydb and cockroachdb).
   */
  public static final Map<String, String> CONNECTOR_OF_TYPE = Map.ofEntries(
    Map.entry( "POSTGRESQL", "postgresql" ),
    Map.entry( "GREENPLUM", "greenplum" ),
    Map.entry( "REDSHIFT", "redshift" ),
    Map.entry( "MSSQLNATIVE", "sqlserver" ),
    Map.entry( "MSSQL", "sqlserver" ),
    Map.entry( "AZURESQLDB", "azuresql" ),
    Map.entry( "MYSQL", "mysql" ),
    Map.entry( "MARIADB", "mariadb" ),
    Map.entry( "SNOWFLAKEHV", "snowflake" ),
    Map.entry( "GOOGLEBIGQUERY", "bigquery-jdbc" ),
    Map.entry( "DATABRICKS", "databricks" ),
    Map.entry( "SQLITE", "sqlite" ),
    Map.entry( "EXASOL4", "exasol" ),
    Map.entry( "VERTICA", "vertica" ),
    Map.entry( "VERTICA5", "vertica" ) );

  /** The platform's own databases and the sample data: never moved. */
  public static final Set<String> PLATFORM_TYPES = Set.of( "HYPERSONIC", "H2" );

  /** Option names that touch security: they move only exactly, or the connection waits for an administrator. */
  static final Pattern SECURITY = Pattern.compile( "(?i).*(ssl|tls|encrypt|trust|cert|keystore|kerberos|krb|gss|sspi|"
    + "jaas|sasl|auth|integratedsecurity|principal|crypt|verify|secure|hostnameincertificate|realm|spn).*" );

  public enum Kind {
    /** Moved to its connector. */
    UPGRADED,
    /** Its connector isn't installed: left as it is. */
    CONNECTOR_NOT_INSTALLED,
    /** A security option or a password variable the connector can't take exactly: left as it is. */
    NEEDS_ADMINISTRATOR,
    /** No connector replaces its type yet: left as it is. */
    NO_CONNECTOR,
    /** The platform's own (HSQLDB, H2), or already a connector's: nothing to do. */
    UNCHANGED
  }

  /**
   * What happens to one connection. {@code moved}: extra options that become connector settings (name to value);
   * {@code notCarried}: extra options kept on the connection, unused.
   */
  public record Outcome( String connection, String type, Kind kind, String connectorId, String detail,
                         Map<String, String> moved, List<String> notCarried, List<String> securityDefaults ) {

    /** The value of {@link #STATUS} this outcome leaves, or null. */
    public String status() {
      return switch ( kind ) {
        case CONNECTOR_NOT_INSTALLED -> "connector not installed: " + connectorId;
        case NEEDS_ADMINISTRATOR -> "needs an administrator: " + detail;
        default -> null;
      };
    }

    /** One line of the report: no values, only names. */
    public String line() {
      String what = switch ( kind ) {
        case UPGRADED -> "upgraded to connector " + connectorId;
        case CONNECTOR_NOT_INSTALLED -> "not upgraded: install the " + connectorId + " connector";
        case NEEDS_ADMINISTRATOR -> "not upgraded: needs an administrator (" + detail + "), connector " + connectorId;
        case NO_CONNECTOR -> "not upgraded: no connector replaces " + type + " yet";
        case UNCHANGED -> "unchanged";
      };
      return clean( connection ) + " (" + type + "): " + what
        + ( securityDefaults.isEmpty() ? "" : "; the connector's security defaults apply: " + String.join( ", ",
        securityDefaults ) )
        + ( notCarried.isEmpty() ? "" : "; options kept unused: " + String.join( ", ", notCarried ) );
    }
  }

  private ConnectionUpgrade() {
  }

  /** What {@link #apply} would do with {@code c}; changes nothing. {@code connectors} finds a loaded connector by id. */
  public static Outcome plan( IDatabaseConnection c,
                              Function<String, Optional<ConnectorRegistry.Connector>> connectors ) {
    String name = c.getName();
    String type = c.getDatabaseType() == null ? null : c.getDatabaseType().getShortName();
    if ( type == null || type.startsWith( "CONNECTOR_" ) || PLATFORM_TYPES.contains( type ) ) {
      return new Outcome( name, String.valueOf( type ), Kind.UNCHANGED, null, null, Map.of(), List.of(), List.of() );
    }
    String id = CONNECTOR_OF_TYPE.get( type );
    if ( id == null ) {
      return new Outcome( name, type, Kind.NO_CONNECTOR, null, null, Map.of(), List.of(), List.of() );
    }
    Optional<ConnectorRegistry.Connector> connector = connectors.apply( id );
    if ( connector.isEmpty() ) {
      return new Outcome( name, type, Kind.CONNECTOR_NOT_INSTALLED, id, null, Map.of(), List.of(), List.of() );
    }
    ConnectorDescriptor d = connector.get().descriptor();
    Map<String, ConnectorDescriptor.Property> byName = new HashMap<>();
    for ( ConnectorDescriptor.Property p : d.properties() ) {
      byName.put( p.name().toLowerCase( Locale.ROOT ), p );
    }
    Map<String, String> moved = new LinkedHashMap<>();
    List<String> notCarried = new ArrayList<>();
    List<String> security = new ArrayList<>();
    for ( Map.Entry<String, String> o : options( c, type ).entrySet() ) {
      ConnectorDescriptor.Property p = byName.get( o.getKey().toLowerCase( Locale.ROOT ) );
      boolean exact = p != null && !p.secret() && fits( p, o.getValue() );
      if ( exact ) {
        moved.put( p.name(), o.getValue() );
      } else if ( SECURITY.matcher( o.getKey() ).matches() ) {
        security.add( clean( o.getKey() ) );
      } else {
        notCarried.add( clean( o.getKey() ) );
      }
    }
    String password = c.getPassword();
    if ( password != null && password.contains( "${" ) ) {
      security.add( "a password that uses a variable" );
    }
    if ( !security.isEmpty() ) {
      return new Outcome( name, type, Kind.NEEDS_ADMINISTRATOR, id, String.join( ", ", security ), Map.of(),
        List.copyOf( notCarried ), List.of() );
    }
    // the connector's own TLS and sign-in defaults (stricter than the old drivers': sslmode=require, encrypt=true, ...)
    List<String> defaults = new ArrayList<>();
    for ( ConnectorDescriptor.Property p : d.properties() ) {
      if ( !p.secret() && p.defaultValue() != null && SECURITY.matcher( p.name() ).matches()
        && !moved.containsKey( p.name() ) ) {
        defaults.add( p.name() + "=" + p.defaultValue() );
      }
    }
    return new Outcome( name, type, Kind.UPGRADED, id, null, Map.copyOf( moved ), List.copyOf( notCarried ),
      List.copyOf( defaults ) );
  }

  /**
   * Changes {@code c} as {@code o} says: for {@link Kind#UPGRADED}, the connector's type and settings, and no status;
   * otherwise only the status. Returns whether anything changed. The caller saves it.
   */
  public static boolean apply( IDatabaseConnection c, Outcome o,
                               Function<String, Optional<ConnectorRegistry.Connector>> connectors ) {
    Map<String, String> attributes = c.getAttributes() == null ? new HashMap<>() : new HashMap<>( c.getAttributes() );
    if ( o.kind() == Kind.UPGRADED ) {
      ConnectorRegistry.Connector k = connectors.apply( o.connectorId() ).orElseThrow();
      attributes.putAll( o.moved() );
      attributes.remove( STATUS );
      c.setAttributes( attributes );
      c.setDatabaseType( new ConnectorDialect( k ).getDatabaseType() );
      return true;
    }
    String status = o.status();
    String was = attributes.get( STATUS );
    if ( java.util.Objects.equals( status, was ) ) {
      return false;
    }
    if ( status == null ) {
      attributes.remove( STATUS );
    } else {
      attributes.put( STATUS, status );
    }
    c.setAttributes( attributes );
    return true;
  }

  /** The connection's extra options for its own type ({@code TYPE.option}), by option name, in name order. */
  static Map<String, String> options( IDatabaseConnection c, String type ) {
    Map<String, String> out = new java.util.TreeMap<>();
    Map<String, String> extra = c.getExtraOptions();
    if ( extra == null ) {
      return out;
    }
    String prefix = type + ".";
    for ( Map.Entry<String, String> e : extra.entrySet() ) {
      if ( e.getKey() != null && e.getKey().startsWith( prefix ) && e.getKey().length() > prefix.length() ) {
        out.put( e.getKey().substring( prefix.length() ), e.getValue() == null ? "" : e.getValue() );
      }
    }
    return out;
  }

  /** Whether {@code value} is one {@code p} takes as it is. */
  static boolean fits( ConnectorDescriptor.Property p, String value ) {
    return switch ( p.type() ) {
      case ENUM -> p.values().contains( value );
      case BOOL -> "true".equalsIgnoreCase( value ) || "false".equalsIgnoreCase( value );
      case INT -> value.matches( "-?\\d{1,18}" );
      case STRING, TEXT -> true;
      default -> false; // files, VFS connections and server choices are picked in the form
    };
  }

  private static String clean( String s ) {
    return s == null ? "-" : s.replaceAll( "\\p{Cntrl}", " " );
  }
}
