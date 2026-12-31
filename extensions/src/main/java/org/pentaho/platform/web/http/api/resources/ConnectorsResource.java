/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package org.pentaho.platform.web.http.api.resources;

import static jakarta.ws.rs.core.MediaType.APPLICATION_JSON;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.CacheControl;
import jakarta.ws.rs.core.Response;
import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.function.Predicate;
import org.codehaus.enunciate.Facet;
import org.pentaho.helix.plugins.connector.ConnectorDescriptor;
import org.pentaho.helix.plugins.connector.ServerChoices;
import org.pentaho.helix.plugins.connector.runtime.ConnectorRegistry;
import org.pentaho.platform.api.engine.IAuthorizationPolicy;
import org.pentaho.platform.engine.core.system.PentahoSystem;
import org.pentaho.platform.plugin.services.connectors.ConnectorDialect;
import org.pentaho.platform.plugin.services.connectors.ConnectionUpgrade;
import org.pentaho.platform.plugin.services.connectors.ConnectionsUpgradeSystemListener;
import org.pentaho.platform.plugin.services.connectors.Connectors;
import org.pentaho.platform.security.policy.rolebased.actions.RepositoryCreateAction;

/**
 * The connectors this server has loaded (CWBA-622), for the console's connection form: each one's name, category,
 * connection type, settings, sign-in methods and capabilities, straight from its descriptor, so the form needs no code
 * per connector. Descriptors hold no secret values (a secret setting has no default). For those who may manage data
 * sources: Manage Data Sources and Create Content.
 */
@Path( "/connectors/v1" )
public class ConnectorsResource {

  static final String MANAGE_DATA_SOURCES = "org.pentaho.platform.dataaccess.datasource.security.manage";
  /** An icon is a picture: no scripts, no outside requests, even if opened on its own. */
  static final String ICON_POLICY = "default-src 'none'; style-src 'unsafe-inline'; sandbox";
  private static final long ICON_BYTES = 256 * 1024;
  private static final ObjectMapper JSON = new ObjectMapper();

  private final java.util.function.Supplier<Optional<ConnectorRegistry>> registry;
  private final Predicate<String> allowed;

  public ConnectorsResource() {
    this( Connectors::registry, ConnectorsResource::policyAllows );
  }

  ConnectorsResource( java.util.function.Supplier<Optional<ConnectorRegistry>> registry, Predicate<String> allowed ) {
    this.registry = registry;
    this.allowed = allowed;
  }

  /** {@code {"connectors": [...]}} by category and name; empty when no connector is installed. */
  @GET
  @Path( "/installed" )
  @Produces( APPLICATION_JSON )
  @Facet( name = "Unsupported" )
  public Response installed() throws JsonProcessingException {
    if ( !mayManage() ) {
      return Response.status( Response.Status.FORBIDDEN ).build();
    }
    List<Map<String, Object>> list = new ArrayList<>();
    registry.get().ifPresent( r -> r.connectors().stream()
      .sorted( Comparator.comparing( ( ConnectorRegistry.Connector c ) -> c.descriptor().category().ordinal() )
        .thenComparing( c -> c.descriptor().name().toLowerCase( Locale.ROOT ) ) )
      .forEach( c -> list.add( describe( c ) ) ) );
    // CWBA-772: connection types that wait for a driver the customer installs, so the form can say "Driver needed"
    List<Map<String, Object>> needed = new ArrayList<>();
    registry.get().ifPresent( r -> r.waiting().stream()
      .sorted( Comparator.comparing( ( ConnectorRegistry.Waiting w ) -> w.descriptor().name().toLowerCase( Locale.ROOT ) ) )
      .forEach( w -> needed.add( driverNeeded( w.descriptor() ) ) ) );
    Map<String, Object> out = new LinkedHashMap<>();
    out.put( "connectors", list );
    out.put( "driverNeeded", needed );
    return Response.ok( JSON.writeValueAsString( out ), APPLICATION_JSON ).build();
  }

  /**
   * CWBA-999: what the last start did with the connections of built-in types (see
   * {@code ConnectionsUpgradeSystemListener}): {@code {"at": ..., "connections": [{"name", "type", "result", "connector",
   * "detail", "notCarried", "securityDefaults"}]}}. Names only, never a value. Empty when there was nothing to do.
   */
  @GET
  @Path( "/upgrade-report" )
  @Produces( APPLICATION_JSON )
  @Facet( name = "Unsupported" )
  public Response upgradeReport() throws JsonProcessingException {
    if ( !mayManage() ) {
      return Response.status( Response.Status.FORBIDDEN ).build();
    }
    ConnectionsUpgradeSystemListener.Report r = ConnectionsUpgradeSystemListener.last();
    List<Map<String, Object>> list = new ArrayList<>();
    for ( ConnectionUpgrade.Outcome o : r.outcomes() ) {
      Map<String, Object> m = new LinkedHashMap<>();
      m.put( "name", o.connection() );
      m.put( "type", o.type() );
      m.put( "result", o.kind().name().toLowerCase( Locale.ROOT ).replace( '_', '-' ) );
      m.put( "connector", o.connectorId() );
      m.put( "detail", o.detail() );
      m.put( "notCarried", o.notCarried() );
      m.put( "securityDefaults", o.securityDefaults() );
      list.add( m );
    }
    Map<String, Object> out = new LinkedHashMap<>();
    out.put( "at", r.at() == null ? null : r.at().toString() );
    out.put( "connections", list );
    return Response.ok( JSON.writeValueAsString( out ), APPLICATION_JSON ).build();
  }

  /** A connector's icon.svg, or 404. */
  @GET
  @Path( "/{id}/icon" )
  @Produces( "image/svg+xml" )
  @Facet( name = "Unsupported" )
  public Response icon( @PathParam( "id" ) String id ) {
    if ( !mayManage() ) {
      return Response.status( Response.Status.FORBIDDEN ).build();
    }
    Optional<java.nio.file.Path> icon = registry.get().flatMap( r -> r.connector( id ) ).map( c -> c.folder().resolve( "icon.svg" ) )
      .filter( Files::isRegularFile );
    if ( icon.isEmpty() ) {
      return Response.status( Response.Status.NOT_FOUND ).build();
    }
    try {
      if ( Files.size( icon.get() ) > ICON_BYTES ) {
        return Response.status( Response.Status.NOT_FOUND ).build();
      }
      CacheControl cache = new CacheControl();
      cache.setMaxAge( 3600 );
      cache.setPrivate( true );
      return Response.ok( Files.readAllBytes( icon.get() ), "image/svg+xml" ).cacheControl( cache )
        .header( "Content-Security-Policy", ICON_POLICY ).header( "X-Content-Type-Options", "nosniff" ).build();
    } catch ( IOException e ) {
      return Response.status( Response.Status.NOT_FOUND ).build();
    }
  }

  static Map<String, Object> describe( ConnectorRegistry.Connector c ) {
    ConnectorDescriptor d = c.descriptor();
    Map<String, Object> m = new LinkedHashMap<>();
    m.put( "id", d.id() );
    m.put( "name", d.name() );
    m.put( "description", d.description() );
    m.put( "category", lower( d.category() ) );
    m.put( "kind", lower( d.kind() ) );
    // the connection type the platform knows it by: what a connection's databaseType.shortName is
    m.put( "type", d.kind() == ConnectorDescriptor.Kind.JDBC ? ConnectorDialect.shortName( d.id() ) : null );
    m.put( "plugin", c.pluginId() );
    m.put( "icon", Files.isRegularFile( c.folder().resolve( "icon.svg" ) ) ? "connectors/v1/" + d.id() + "/icon" : null );
    List<Map<String, Object>> properties = new ArrayList<>();
    for ( ConnectorDescriptor.Property p : d.properties() ) {
      Map<String, Object> pm = new LinkedHashMap<>();
      pm.put( "name", p.name() );
      pm.put( "label", p.label() );
      pm.put( "type", lower( p.type() ) );
      pm.put( "required", p.required() );
      pm.put( "secret", p.secret() );
      pm.put( "default", p.secret() ? null : p.defaultValue() );
      // CWBA-1061: a server-choice's choices are the names in its server setting, never what they stand for
      pm.put( "values", p.type() == ConnectorDescriptor.PropertyType.SERVER_CHOICE
        ? ServerChoices.of( p, ConnectorsResource::connectorSetting ) : p.values() );
      pm.put( "group", p.group() == null ? "basic" : p.group() );
      pm.put( "showWhen", p.showWhen() == null ? null
        : Map.of( "property", p.showWhen().property(), "equals", p.showWhen().equals() ) );
      pm.put( "help", p.help() );
      properties.add( pm );
    }
    m.put( "properties", properties );
    List<Map<String, Object>> auth = new ArrayList<>();
    for ( ConnectorDescriptor.Auth a : d.auth() ) {
      Map<String, Object> am = new LinkedHashMap<>();
      am.put( "id", a.id() );
      am.put( "label", a.label() );
      am.put( "properties", a.properties() );
      auth.add( am );
    }
    m.put( "auth", auth );
    m.put( "capabilities", d.capabilities().stream().map( ConnectorDescriptor.Capability::json ).toList() );
    // CWBA-1369: false when a new connection should start not usable by workers (a database file on this server)
    m.put( "workersDefault", d.workersDefault() );
    return m;
  }

  /** A connection type that waits for its driver: what to get, from where, and under which licence. */
  static Map<String, Object> driverNeeded( ConnectorDescriptor d ) {
    ConnectorDescriptor.Driver dr = d.driver();
    Map<String, Object> m = new LinkedHashMap<>();
    m.put( "id", d.id() );
    m.put( "name", d.name() );
    m.put( "category", lower( d.category() ) );
    m.put( "type", d.kind() == ConnectorDescriptor.Kind.JDBC ? ConnectorDialect.shortName( d.id() ) : null );
    m.put( "status", "driver-needed" );
    m.put( "driver", dr.name() );
    m.put( "className", dr.className() );
    m.put( "files", dr.files() );
    m.put( "acceptedVersions", dr.acceptedVersions() == null ? null : dr.acceptedVersions().toString() );
    m.put( "licence", dr.licence() );
    m.put( "downloadUrl", dr.downloadUrl() != null && dr.downloadUrl().startsWith( "https://" ) ? dr.downloadUrl()
      : null );
    return m;
  }

  /**
   * A connector's own server setting, {@code helix.<connector id>.<name>}; never one of the server's (a reserved id,
   * {@link Connectors#RESERVED_IDS}), which the descriptor reader's {@code helix.<id>.} rule alone doesn't rule out.
   */
  static String connectorSetting( String name ) {
    String[] parts = name.split( "\\.", 3 );
    if ( parts.length != 3 || !parts[ 0 ].equals( "helix" ) || Connectors.RESERVED_IDS.contains( parts[ 1 ].toLowerCase( Locale.ROOT ) ) ) {
      return null;
    }
    return System.getProperty( name );
  }

  private static String lower( Enum<?> e ) {
    return e == null ? null : e.name().toLowerCase( Locale.ROOT ).replace( '_', '-' );
  }

  private boolean mayManage() {
    return allowed.test( MANAGE_DATA_SOURCES ) && allowed.test( RepositoryCreateAction.NAME );
  }

  @SuppressWarnings( "removal" )
  private static boolean policyAllows( String action ) {
    IAuthorizationPolicy policy = PentahoSystem.get( IAuthorizationPolicy.class );
    return policy != null && policy.isAllowed( action );
  }
}
