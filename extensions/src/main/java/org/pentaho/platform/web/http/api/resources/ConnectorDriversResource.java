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

package org.pentaho.platform.web.http.api.resources;

import static jakarta.ws.rs.core.MediaType.APPLICATION_JSON;
import static jakarta.ws.rs.core.MediaType.APPLICATION_OCTET_STREAM;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.DELETE;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.PUT;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.Response;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Predicate;
import java.util.function.Supplier;
import org.codehaus.enunciate.Facet;
import org.pentaho.helix.plugins.connector.ConnectorDescriptor;
import org.pentaho.helix.plugins.connector.runtime.ConnectorRegistry;
import org.pentaho.helix.plugins.connector.runtime.CustomerDrivers;
import org.pentaho.platform.api.engine.IAuthorizationPolicy;
import org.pentaho.platform.api.engine.IPentahoSession;
import org.pentaho.platform.engine.core.system.PentahoSessionHolder;
import org.pentaho.platform.engine.core.system.PentahoSystem;
import org.pentaho.platform.plugin.services.connectors.Connectors;
import org.pentaho.platform.security.policy.rolebased.actions.ManagePluginsAction;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Customer-supplied connector drivers (CWBA-623), for administrators who may manage plugins. Lists the connectors
 * whose driver the customer supplies, with what is in their {@code system/connector-drivers/<id>/} folder and why a
 * file is not used; takes an uploaded driver jar only when the connector accepts that build (checked by
 * helix-plugin-core's {@link CustomerDrivers} before the file is kept); removes a file the connector doesn't use.
 * The server never downloads a driver itself. A new driver is used from the next start: connectors load at start-up.
 */
@Path( "/connectors/v1/drivers" )
public class ConnectorDriversResource {

  private static final Logger audit = LoggerFactory.getLogger( "org.pentaho.helix.audit.connectors" );
  private static final ObjectMapper JSON = new ObjectMapper();

  private final Supplier<Optional<ConnectorRegistry>> registry;
  private final Supplier<Optional<java.nio.file.Path>> driversRoot;
  private final Predicate<String> allowed;

  public ConnectorDriversResource() {
    this( Connectors::registry, Connectors::drivers, ConnectorDriversResource::policyAllows );
  }

  ConnectorDriversResource( Supplier<Optional<ConnectorRegistry>> registry,
                            Supplier<Optional<java.nio.file.Path>> driversRoot, Predicate<String> allowed ) {
    this.registry = registry;
    this.driversRoot = driversRoot;
    this.allowed = allowed;
  }

  /** A connector whose driver the customer supplies: loaded (its driver was accepted at start) or waiting. */
  private record Customer( ConnectorDescriptor descriptor, String pluginId, boolean loaded ) { }

  /**
   * {@code {"connectors": [...]}}: each connector whose driver the customer supplies, with the files it expects, the
   * builds it accepts, the vendor's page, what its folder holds now and whether a restart would load it.
   */
  @GET
  @Produces( APPLICATION_JSON )
  @Facet( name = "Unsupported" )
  public Response list() throws IOException {
    if ( !allowed.test( ManagePluginsAction.NAME ) ) {
      return Response.status( Response.Status.FORBIDDEN ).build();
    }
    List<Map<String, Object>> out = new ArrayList<>();
    Optional<java.nio.file.Path> root = driversRoot.get();
    for ( Customer c : customers() ) {
      ConnectorDescriptor.Driver d = c.descriptor().driver();
      CustomerDrivers.Found found = CustomerDrivers.find( c.descriptor(), root.orElse( null ) );
      Map<String, Object> m = new LinkedHashMap<>();
      m.put( "id", c.descriptor().id() );
      m.put( "name", c.descriptor().name() );
      m.put( "plugin", c.pluginId() );
      m.put( "status", c.loaded() ? "loaded" : "waiting" );
      m.put( "files", d.files() );
      m.put( "acceptedVersions", d.acceptedVersions() == null ? null : d.acceptedVersions().toString() );
      m.put( "acceptedChecksums", d.acceptedSha256().size() );
      m.put( "downloadUrl", d.downloadUrl() != null && d.downloadUrl().startsWith( "https://" ) ? d.downloadUrl() : null );
      List<Map<String, Object>> files = new ArrayList<>();
      for ( CustomerDrivers.Accepted a : found.accepted() ) {
        Map<String, Object> f = new LinkedHashMap<>();
        f.put( "file", a.fileName() );
        f.put( "accepted", true );
        f.put( "version", a.version() );
        f.put( "sha256", a.sha256() );
        files.add( f );
      }
      for ( CustomerDrivers.Refused r : found.refused() ) {
        Map<String, Object> f = new LinkedHashMap<>();
        f.put( "file", r.fileName() );
        f.put( "accepted", false );
        f.put( "reason", r.reason() );
        files.add( f );
      }
      m.put( "found", files );
      m.put( "missing", found.missing() );
      // connectors load at start-up: a waiting connector whose driver is now complete loads at the next start
      m.put( "restartToLoad", !c.loaded() && found.ready() );
      out.add( m );
    }
    return Response.ok( JSON.writeValueAsString( Map.of( "connectors", out ) ), APPLICATION_JSON ).build();
  }

  /**
   * Uploads {@code file} for connector {@code id}. 200 with the accepted build; 422 with the reason when the connector
   * doesn't accept it (nothing is kept); 409 when a file of that name is already there (remove it first: a running
   * connector may be using it).
   */
  @PUT
  @Path( "/{id}/{file}" )
  @Consumes( APPLICATION_OCTET_STREAM )
  @Produces( APPLICATION_JSON )
  @Facet( name = "Unsupported" )
  public Response upload( @PathParam( "id" ) String id, @PathParam( "file" ) String file, InputStream body )
    throws IOException {
    if ( !allowed.test( ManagePluginsAction.NAME ) ) {
      return Response.status( Response.Status.FORBIDDEN ).build();
    }
    Optional<Customer> c = customer( id );
    Optional<java.nio.file.Path> root = driversRoot.get();
    if ( c.isEmpty() || root.isEmpty() ) {
      return Response.status( Response.Status.NOT_FOUND ).build();
    }
    ConnectorDescriptor.Driver driver = c.get().descriptor().driver();
    if ( !CustomerDrivers.expected( driver, file ) ) {
      return refused( file, "the connector expects " + String.join( " or ", driver.files() ) );
    }
    java.nio.file.Path folder = CustomerDrivers.folder( root.get(), id );
    java.nio.file.Path target = folder.resolve( file );
    if ( Files.exists( target, LinkOption.NOFOLLOW_LINKS ) ) {
      return Response.status( Response.Status.CONFLICT ).entity( json( Map.of( "file", file, "reason",
        "a file of that name is already there; remove it first" ) ) ).type( APPLICATION_JSON ).build();
    }
    Files.createDirectories( folder );
    // the upload goes to a hidden temporary file (never matched as *.jar) and becomes the driver only once accepted
    java.nio.file.Path temp = Files.createTempFile( folder, ".upload-", ".part" );
    try {
      if ( !copy( body, temp ) ) {
        return refused( file, "larger than " + ( CustomerDrivers.MAX_BYTES / ( 1024 * 1024 ) ) + " MB" );
      }
      CustomerDrivers.Verdict v = CustomerDrivers.check( driver, file, temp );
      if ( v instanceof CustomerDrivers.Refused r ) {
        audit.info( "connector driver refused: connector={} file={} by={}", id, file, user() );
        return refused( file, r.reason() );
      }
      CustomerDrivers.Accepted a = (CustomerDrivers.Accepted) v;
      Files.move( temp, target, StandardCopyOption.ATOMIC_MOVE );
      audit.info( "connector driver added: connector={} file={} sha256={} by={}", id, file, a.sha256(), user() );
      Map<String, Object> m = new LinkedHashMap<>();
      m.put( "file", file );
      m.put( "accepted", true );
      m.put( "version", a.version() );
      m.put( "sha256", a.sha256() );
      m.put( "restartToLoad", true );
      return Response.ok( json( m ), APPLICATION_JSON ).build();
    } finally {
      Files.deleteIfExists( temp );
    }
  }

  /** Removes {@code file}; refused (409) while the connector is loaded, since its driver may be in use. */
  @DELETE
  @Path( "/{id}/{file}" )
  @Produces( APPLICATION_JSON )
  @Facet( name = "Unsupported" )
  public Response remove( @PathParam( "id" ) String id, @PathParam( "file" ) String file ) throws IOException {
    if ( !allowed.test( ManagePluginsAction.NAME ) ) {
      return Response.status( Response.Status.FORBIDDEN ).build();
    }
    Optional<Customer> c = customer( id );
    Optional<java.nio.file.Path> root = driversRoot.get();
    if ( c.isEmpty() || root.isEmpty() || file == null || !file.endsWith( ".jar" ) || file.contains( "/" )
      || file.contains( "\\" ) || file.startsWith( "." ) ) {
      return Response.status( Response.Status.NOT_FOUND ).build();
    }
    if ( c.get().loaded() ) {
      return Response.status( Response.Status.CONFLICT ).entity( json( Map.of( "file", file, "reason",
        "the connector is loaded and may be using it; remove the connector or restart without it first" ) ) )
        .type( APPLICATION_JSON ).build();
    }
    java.nio.file.Path folder = CustomerDrivers.folder( root.get(), id );
    java.nio.file.Path target = folder.resolve( file ).normalize();
    if ( !folder.equals( target.getParent() ) || !Files.deleteIfExists( target ) ) {
      return Response.status( Response.Status.NOT_FOUND ).build();
    }
    audit.info( "connector driver removed: connector={} file={} by={}", id, file, user() );
    return Response.noContent().build();
  }

  private List<Customer> customers() {
    List<Customer> out = new ArrayList<>();
    registry.get().ifPresent( r -> {
      for ( ConnectorRegistry.Connector c : r.connectors() ) {
        if ( c.descriptor().driver().source() == ConnectorDescriptor.Driver.Source.CUSTOMER ) {
          out.add( new Customer( c.descriptor(), c.pluginId(), true ) );
        }
      }
      for ( ConnectorRegistry.Waiting w : r.waiting() ) {
        out.add( new Customer( w.descriptor(), w.pluginId(), false ) );
      }
    } );
    out.sort( java.util.Comparator.comparing( c -> c.descriptor().name() ) );
    return out;
  }

  private Optional<Customer> customer( String id ) {
    return customers().stream().filter( c -> c.descriptor().id().equals( id ) ).findFirst();
  }

  /** Copies at most MAX_BYTES; false when the body is larger. */
  private static boolean copy( InputStream in, java.nio.file.Path to ) throws IOException {
    long total = 0;
    byte[] buf = new byte[ 64 * 1024 ];
    try ( OutputStream out = Files.newOutputStream( to ) ) {
      for ( int n; in != null && ( n = in.read( buf ) ) > 0; ) {
        total += n;
        if ( total > CustomerDrivers.MAX_BYTES ) {
          return false;
        }
        out.write( buf, 0, n );
      }
    }
    return true;
  }

  private static Response refused( String file, String reason ) throws JsonProcessingException {
    Map<String, Object> m = new LinkedHashMap<>();
    m.put( "file", file );
    m.put( "accepted", false );
    m.put( "reason", reason );
    return Response.status( 422 ).entity( json( m ) ).type( APPLICATION_JSON ).build();
  }

  private static String json( Object o ) throws JsonProcessingException {
    return JSON.writeValueAsString( o );
  }

  private static String user() {
    IPentahoSession s = PentahoSessionHolder.getSession();
    return s == null ? "?" : s.getName();
  }

  @SuppressWarnings( "removal" )
  private static boolean policyAllows( String action ) {
    IAuthorizationPolicy policy = PentahoSystem.get( IAuthorizationPolicy.class );
    return policy != null && policy.isAllowed( action );
  }
}
