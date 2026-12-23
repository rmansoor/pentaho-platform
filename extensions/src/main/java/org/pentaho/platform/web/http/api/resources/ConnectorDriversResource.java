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
import jakarta.ws.rs.POST;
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
import org.pentaho.helix.plugins.connector.runtime.DriverStore;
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
  private final java.time.Clock clock;

  public ConnectorDriversResource() {
    this( Connectors::registry, Connectors::drivers, ConnectorDriversResource::policyAllows,
      java.time.Clock.systemUTC() );
  }

  ConnectorDriversResource( Supplier<Optional<ConnectorRegistry>> registry,
                            Supplier<Optional<java.nio.file.Path>> driversRoot, Predicate<String> allowed ) {
    this( registry, driversRoot, allowed, java.time.Clock.systemUTC() );
  }

  ConnectorDriversResource( Supplier<Optional<ConnectorRegistry>> registry,
                            Supplier<Optional<java.nio.file.Path>> driversRoot, Predicate<String> allowed,
                            java.time.Clock clock ) {
    this.registry = registry;
    this.driversRoot = driversRoot;
    this.allowed = allowed;
    this.clock = clock;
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
      m.put( "downloadUrl", https( d.downloadUrl() ) );
      m.put( "driver", d.name() );
      m.put( "className", d.className() );
      m.put( "licence", d.licence() );
      m.put( "licenceUrl", https( d.licenceUrl() ) );
      DriverStore store = new DriverStore( root.orElse( java.nio.file.Path.of( "." ) ), clock );
      DriverStore.Record record = root.isPresent() ? store.record( c.descriptor().id() ) : new DriverStore.Record( null );
      List<Map<String, Object>> files = new ArrayList<>();
      for ( CustomerDrivers.Accepted a : found.accepted() ) {
        Map<String, Object> f = new LinkedHashMap<>();
        f.put( "file", a.fileName() );
        f.put( "accepted", true );
        f.put( "version", a.version() );
        f.put( "sha256", a.sha256() );
        // who installed it, when and how (CWBA-772); none for a file from before the record
        record.entry( a.fileName() ).filter( e -> a.sha256().equals( e.sha256() ) ).ifPresent( e -> {
          f.put( "installedBy", e.installedBy() );
          f.put( "installedAt", e.installedAt() );
          f.put( "source", e.source() );
        } );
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
      m.put( "staged", root.isPresent() ? store.staged( c.descriptor().id() ) : List.of() );
      m.put( "previous", root.isPresent() ? store.previous( c.descriptor().id() ) : List.of() );
      out.add( m );
    }
    return Response.ok( JSON.writeValueAsString( Map.of( "connectors", out ) ), APPLICATION_JSON ).build();
  }

  /**
   * Uploads {@code file} for connector {@code id}. 200 with the accepted build; 422 with the reason when the connector
   * doesn't accept it (nothing is kept); 409 when a file of that name is already there (replace the driver instead: a
   * running connector may be using it). The install record keeps who uploaded it and when (CWBA-772).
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
    return receive( c.get(), root.get(), file, body, false );
  }

  /**
   * Stages {@code file} as the replacement of connector {@code id}'s driver (CWBA-772): it takes the place of the file it
   * matches at the next start, and the old one is kept for one roll back. 200 when staged, 422 with the reason when
   * the connector doesn't accept it.
   */
  @PUT
  @Path( "/{id}/replace/{file}" )
  @Consumes( APPLICATION_OCTET_STREAM )
  @Produces( APPLICATION_JSON )
  @Facet( name = "Unsupported" )
  public Response replace( @PathParam( "id" ) String id, @PathParam( "file" ) String file, InputStream body )
    throws IOException {
    if ( !allowed.test( ManagePluginsAction.NAME ) ) {
      return Response.status( Response.Status.FORBIDDEN ).build();
    }
    Optional<Customer> c = customer( id );
    Optional<java.nio.file.Path> root = driversRoot.get();
    if ( c.isEmpty() || root.isEmpty() ) {
      return Response.status( Response.Status.NOT_FOUND ).build();
    }
    return receive( c.get(), root.get(), file, body, true );
  }

  /** Stages the files the last replacement of connector {@code id}'s driver took out; 409 when there are none. */
  @POST
  @Path( "/{id}/rollback" )
  @Produces( APPLICATION_JSON )
  @Facet( name = "Unsupported" )
  public Response rollback( @PathParam( "id" ) String id ) throws IOException {
    if ( !allowed.test( ManagePluginsAction.NAME ) ) {
      return Response.status( Response.Status.FORBIDDEN ).build();
    }
    Optional<Customer> c = customer( id );
    Optional<java.nio.file.Path> root = driversRoot.get();
    if ( c.isEmpty() || root.isEmpty() ) {
      return Response.status( Response.Status.NOT_FOUND ).build();
    }
    try {
      DriverStore.Change change = new DriverStore( root.get(), clock ).rollback( c.get().descriptor(), user() );
      audit.info( "{} by={}", change.line(), user() );
      return Response.ok( json( Map.of( "staged", change.file(), "restartToLoad", true ) ), APPLICATION_JSON ).build();
    } catch ( DriverStore.RefusedChange e ) {
      return Response.status( Response.Status.CONFLICT ).entity( json( Map.of( "reason", e.getMessage() ) ) )
        .type( APPLICATION_JSON ).build();
    }
  }

  private Response receive( Customer c, java.nio.file.Path root, String file, InputStream body, boolean replace )
    throws IOException {
    String id = c.descriptor().id();
    ConnectorDescriptor.Driver driver = c.descriptor().driver();
    if ( !CustomerDrivers.expected( driver, file ) ) {
      return refused( file, "the connector expects " + String.join( " or ", driver.files() ) );
    }
    java.nio.file.Path folder = CustomerDrivers.folder( root, id );
    if ( !replace && Files.exists( folder.resolve( file ), LinkOption.NOFOLLOW_LINKS ) ) {
      return Response.status( Response.Status.CONFLICT ).entity( json( Map.of( "file", file, "reason",
        "a file of that name is already there; replace the driver instead" ) ) ).type( APPLICATION_JSON ).build();
    }
    Files.createDirectories( folder );
    // the upload goes to a hidden temporary file (never matched as *.jar) and becomes the driver only once accepted
    java.nio.file.Path temp = Files.createTempFile( folder, ".upload-", ".part" );
    try {
      if ( !copy( body, temp ) ) {
        return refused( file, "larger than " + ( CustomerDrivers.MAX_BYTES / ( 1024 * 1024 ) ) + " MB" );
      }
      DriverStore store = new DriverStore( root, clock );
      DriverStore.Change change = replace
        ? store.replace( c.descriptor(), file, temp, user(), DriverStore.Source.UPLOAD )
        : store.add( c.descriptor(), file, temp, user(), DriverStore.Source.UPLOAD );
      audit.info( "{} by={}", change.line(), user() );
      Map<String, Object> m = new LinkedHashMap<>();
      m.put( "file", file );
      m.put( "accepted", true );
      m.put( "version", change.version() );
      m.put( "sha256", change.sha256() );
      m.put( "staged", replace );
      m.put( "restartToLoad", true );
      return Response.ok( json( m ), APPLICATION_JSON ).build();
    } catch ( DriverStore.RefusedChange e ) {
      if ( e.conflict() ) {
        return Response.status( Response.Status.CONFLICT ).entity( json( Map.of( "file", file, "reason",
          e.getMessage() ) ) ).type( APPLICATION_JSON ).build();
      }
      audit.info( "connector driver refused: connector={} file={} reason=\"{}\" source=upload by={}", id, file,
        e.getMessage(), user() );
      return refused( file, e.getMessage() );
    } finally {
      Files.deleteIfExists( temp );
    }
  }

  /**
   * Removes {@code file}. A loaded connector keeps using its driver until the next start; from then on its connections
   * show "Driver needed" and are kept.
   */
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
    try {
      DriverStore.Change change = new DriverStore( root.get(), clock ).remove( c.get().descriptor(), file );
      audit.info( "{} by={}", change.line(), user() );
    } catch ( DriverStore.RefusedChange e ) {
      return Response.status( Response.Status.NOT_FOUND ).build();
    } catch ( IOException e ) {
      // a file the running connector holds open can't be deleted on some systems
      return Response.status( Response.Status.CONFLICT ).entity( json( Map.of( "file", file, "reason",
        "the file is in use; stop the server and remove it with helix-plugins driver remove" ) ) )
        .type( APPLICATION_JSON ).build();
    }
    // a loaded connector keeps its driver until the next start; its connections then show "Driver needed"
    return Response.ok( json( Map.of( "file", file, "restartToUnload", c.get().loaded() ) ), APPLICATION_JSON )
      .build();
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

  private static String https( String url ) {
    return url != null && url.startsWith( "https://" ) ? url : null;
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
