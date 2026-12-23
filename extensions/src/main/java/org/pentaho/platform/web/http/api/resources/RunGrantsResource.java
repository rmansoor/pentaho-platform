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

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.PUT;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.QueryParam;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.CacheControl;
import jakarta.ws.rs.core.Context;
import jakarta.ws.rs.core.Response;
import java.io.InputStream;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import org.codehaus.enunciate.Facet;
import org.pentaho.helix.connector.spi.ConnectorException;
import org.pentaho.helix.grants.GrantScope;
import org.pentaho.helix.grants.GrantSignatures;
import org.pentaho.helix.plugins.connector.ConnectorDescriptor;
import org.pentaho.helix.plugins.connector.runtime.ConnectionResolver;
import org.pentaho.helix.plugins.connector.runtime.ConnectorRegistry;
import org.pentaho.helix.plugins.connector.runtime.CustomerDrivers;
import org.pentaho.helix.plugins.connector.runtime.DriverStore;
import org.pentaho.platform.api.vfs.IVfsConnectionService;
import org.pentaho.platform.api.vfs.VfsAccess;
import org.pentaho.platform.api.vfs.VfsConnectionException;
import org.pentaho.platform.api.vfs.VfsConnectionSummary;
import org.pentaho.platform.api.vfs.VfsEntryInfo;
import org.pentaho.platform.api.vfs.VfsListing;
import org.pentaho.platform.engine.core.system.PentahoSystem;
import org.pentaho.helix.plugins.connector.runtime.NativeConnectionResolver;
import org.pentaho.platform.engine.security.SecurityHelper;
import org.pentaho.platform.plugin.services.connectors.Connectors;
import org.pentaho.platform.plugin.services.connectors.NativeServerConnections;
import org.pentaho.platform.plugin.services.connectors.ServerConnectionResolver;
import org.pentaho.platform.plugin.services.grants.RunGrants;

/**
 * What a Tray or Carte worker calls with its run's grant (CWBA-624d): bind the grant, renew it, and get a connector
 * JDBC connection's details as the run's owner. These addresses are answered without a sign-in (the worker has none);
 * the grant and the run's signature on every call are the proof. Each client address may make at most
 * {@link #PER_MINUTE} calls a minute. Unknown, expired, revoked, used and badly signed grants get the same answer.
 *
 * <p>A connection whose "Usable by workers" switch is off is refused ({@code SERVER_ONLY}); one the run's grant doesn't
 * cover is refused ({@code NOT_COVERED}). Answers are never cached.
 */
@Path( "/grants/v1" )
public class RunGrantsResource {

  static final int PER_MINUTE = 120;
  private static final org.slf4j.Logger AUDIT = org.slf4j.LoggerFactory.getLogger( "org.pentaho.helix.audit.connectors" );
  private static final ObjectMapper JSON = new ObjectMapper();
  private static final int MAX_BODY = 16 * 1024;
  /** Calls per client address in the current minute. */
  static final Map<String, long[]> CALLS = new ConcurrentHashMap<>();

  /** Resolves a connection as the owner: runs the resolver inside the owner's session. */
  interface AsOwner {
    Optional<ConnectionResolver.Resolved> resolve( String owner, String connector, String name ) throws Exception;
  }

  /** Resolves a native connection as the owner (CWBA-624e). */
  interface AsOwnerNative {
    Optional<NativeConnectionResolver.Resolved> resolve( String owner, String name,
                                                         NativeConnectionResolver.Access access ) throws Exception;
  }

  private final RunGrants grants;
  private final AsOwner asOwner;
  private final AsOwnerNative asOwnerNative;
  private final Clock clock;
  private final Supplier<IVfsConnectionService> vfs;
  /** The server's connectors and its customer drivers folder (CWBA-772); tests set their own. */
  Supplier<Optional<ConnectorRegistry>> connectors = Connectors::registry;
  Supplier<Optional<java.nio.file.Path>> driversRoot = Connectors::drivers;
  /** The server's system folder, where its plugins are installed (CWBA-802); tests set their own. */
  Supplier<Optional<java.nio.file.Path>> systemRoot = () -> Connectors.drivers().map( java.nio.file.Path::getParent );

  public RunGrantsResource() {
    this( RunGrants.get(), ( owner, connector, name ) -> SecurityHelper.getInstance().runAsUser( owner,
      () -> new ServerConnectionResolver().outsideServer().resolve( connector, name ) ),
      ( owner, name, access ) -> SecurityHelper.getInstance().runAsUser( owner,
        () -> NativeServerConnections.resolve( name, access ) ), Clock.systemUTC() );
  }

  RunGrantsResource( RunGrants grants, AsOwner asOwner, Clock clock ) {
    this( grants, asOwner, ( owner, name, access ) -> Optional.empty(), clock );
  }

  RunGrantsResource( RunGrants grants, AsOwner asOwner, Clock clock, Supplier<IVfsConnectionService> vfs ) {
    this( grants, asOwner, ( owner, name, access ) -> Optional.empty(), clock, vfs );
  }

  RunGrantsResource( RunGrants grants, AsOwner asOwner, AsOwnerNative asOwnerNative, Clock clock ) {
    this( grants, asOwner, asOwnerNative, clock, () -> PentahoSystem.get( IVfsConnectionService.class ) );
  }

  RunGrantsResource( RunGrants grants, AsOwner asOwner, AsOwnerNative asOwnerNative, Clock clock,
                     Supplier<IVfsConnectionService> vfs ) {
    this.asOwnerNative = asOwnerNative;
    this.grants = grants;
    this.asOwner = asOwner;
    this.clock = clock;
    this.vfs = vfs;
  }

  /** Body {@code {"publicKey": "<base64url X.509 Ed25519>"}}, header {@code X-Helix-Grant}, signed with that key. */
  @POST
  @Path( "/bind" )
  @Produces( APPLICATION_JSON )
  @Facet( name = "Unsupported" )
  public Response bind( byte[] body, @Context HttpServletRequest request ) {
    String client = ConnectorConnectionsResource.client( request );
    if ( limited( client ) ) {
      return answer( 429, "RATE", "too many calls; try again in a minute" );
    }
    String publicKey = field( body, "publicKey" );
    try {
      String id = grants.bind( request.getHeader( GrantSignatures.GRANT_HEADER ), publicKey, request.getMethod(),
        request.getRequestURI(), request.getQueryString(), request.getHeader( GrantSignatures.SIGNATURE_HEADER ),
        GrantSignatures.bodyHash( body ), client );
      return ok( Map.of( "grantId", id ) );
    } catch ( RunGrants.Refused e ) {
      return refused( e );
    }
  }

  /** Extends the grant by one term, within its lifetime. */
  @POST
  @Path( "/renew" )
  @Produces( APPLICATION_JSON )
  @Facet( name = "Unsupported" )
  public Response renew( byte[] body, @Context HttpServletRequest request ) {
    String client = ConnectorConnectionsResource.client( request );
    if ( limited( client ) ) {
      return answer( 429, "RATE", "too many calls; try again in a minute" );
    }
    String id = request.getHeader( GrantSignatures.GRANT_ID_HEADER );
    try {
      verify( request, body, client, null, null, null );
      grants.renew( id, client );
      return ok( Map.of( "renewed", true ) );
    } catch ( RunGrants.Refused e ) {
      return refused( e );
    }
  }

  /** Body {@code {"connector": "<id>", "name": "<connection>"}}: the connection's URL and properties, as the owner. */
  @POST
  @Path( "/connections/resolve" )
  @Produces( APPLICATION_JSON )
  @Facet( name = "Unsupported" )
  public Response resolve( byte[] body, @Context HttpServletRequest request ) {
    String client = ConnectorConnectionsResource.client( request );
    if ( limited( client ) ) {
      return answer( 429, "RATE", "too many calls; try again in a minute" );
    }
    String connector = field( body, "connector" );
    String name = field( body, "name" );
    RunGrants.Use use;
    try {
      // verify the signature before looking at the request's content
      use = verify( request, body, client, GrantScope.Kind.JDBC, name == null ? "" : name, GrantScope.Access.READ );
    } catch ( RunGrants.Refused e ) {
      return refused( e );
    }
    if ( connector == null || name == null ) {
      return answer( 400, "BAD_REQUEST", "give the connector id and the connection name" );
    }
    try {
      Optional<ConnectionResolver.Resolved> r = asOwner.resolve( use.owner(), connector, name );
      if ( r.isEmpty() ) {
        return answer( 404, "NOT_FOUND", "the run's owner has no connection named " + name + " of that connector" );
      }
      Map<String, Object> out = new LinkedHashMap<>();
      out.put( "url", r.get().url() );
      out.put( "properties", r.get().properties() );
      return ok( out );
    } catch ( ServerConnectionResolver.ServerOnlyException e ) {
      return answer( 403, "SERVER_ONLY", "the connection " + name + " is kept on the server" );
    } catch ( ConnectorException e ) {
      return e.reason() == ConnectorException.Reason.AUTH ? answer( 403, "FORBIDDEN", e.getMessage() )
        : answer( 409, e.reason().name(), e.getMessage() );
    } catch ( Exception e ) {
      return answer( 409, "OTHER", "the connection can't be opened as saved" );
    }
  }

  /**
   * Body {@code {"name": "<connection>", "access": "READ" | "WRITE"}}: a native connection for the run's "Connector
   * input" or "Connector output" step (CWBA-624e), as the owner, when the grant covers it for that access.
   */
  @POST
  @Path( "/connections/native" )
  @Produces( APPLICATION_JSON )
  @Facet( name = "Unsupported" )
  public Response resolveNative( byte[] body, @Context HttpServletRequest request ) {
    String client = ConnectorConnectionsResource.client( request );
    if ( limited( client ) ) {
      return answer( 429, "RATE", "too many calls; try again in a minute" );
    }
    String name = field( body, "name" );
    NativeConnectionResolver.Access access = NativeServerConnections.access( field( body, "access" ) );
    RunGrants.Use use;
    try {
      use = verify( request, body, client, GrantScope.Kind.NATIVE, name == null ? "" : name,
        access == NativeConnectionResolver.Access.WRITE ? GrantScope.Access.WRITE : GrantScope.Access.READ );
    } catch ( RunGrants.Refused e ) {
      return refused( e );
    }
    if ( name == null || access == null ) {
      return answer( 400, "BAD_REQUEST", "give the connection name and READ or WRITE" );
    }
    try {
      Optional<NativeConnectionResolver.Resolved> r = asOwnerNative.resolve( use.owner(), name, access );
      if ( r.isEmpty() ) {
        return answer( 404, "NOT_FOUND", "the run's owner has no connector connection named " + name
          + " shared for " + access.name().toLowerCase( java.util.Locale.ROOT ) );
      }
      return ok( NativeServerConnections.body( r.get() ) );
    } catch ( ServerConnectionResolver.ServerOnlyException e ) {
      return answer( 403, "SERVER_ONLY", "the connection " + name + " is kept on the server" );
    } catch ( ConnectorException e ) {
      return e.reason() == ConnectorException.Reason.AUTH ? answer( 403, "FORBIDDEN", e.getMessage() )
        : answer( 409, e.reason().name(), e.getMessage() );
    } catch ( Exception e ) {
      return answer( 409, "OTHER", "the connection can't be opened as saved" );
    }
  }

  // ---- Customer-installed drivers (CWBA-772): a worker gets the driver of a connection the run's grant covers ----

  /** One driver file of a connector, as the server has it. */
  private record DriverFile( String file, java.nio.file.Path path, String sha256, String version ) { }

  /**
   * Body {@code {"connector": "<id>", "name": "<connection>"}}: the driver files of the connector, when it is one whose
   * driver the customer installs, it is loaded here, and the run's owner has that connection and may use it on workers.
   */
  @POST
  @Path( "/drivers" )
  @Produces( APPLICATION_JSON )
  @Facet( name = "Unsupported" )
  @SuppressWarnings( "unchecked" )
  public Response drivers( byte[] body, @Context HttpServletRequest request ) {
    String client = ConnectorConnectionsResource.client( request );
    if ( limited( client ) ) {
      return answer( 429, "RATE", "too many calls; try again in a minute" );
    }
    String connector = field( body, "connector" );
    String name = field( body, "name" );
    RunGrants.Use use;
    try {
      use = verify( request, body, client, GrantScope.Kind.JDBC, name == null ? "" : name, GrantScope.Access.READ );
    } catch ( RunGrants.Refused e ) {
      return refused( e );
    }
    if ( connector == null || name == null ) {
      return answer( 400, "BAD_REQUEST", "give the connector id and the connection name" );
    }
    Object found = driverFiles( use, connector, name );
    if ( found instanceof Response r ) {
      return r;
    }
    List<Map<String, Object>> files = new ArrayList<>();
    for ( DriverFile f : (List<DriverFile>) found ) {
      Map<String, Object> m = new LinkedHashMap<>();
      m.put( "file", f.file() );
      m.put( "sha256", f.sha256() );
      if ( f.version() != null ) {
        m.put( "version", f.version() );
      }
      files.add( m );
    }
    Map<String, Object> out = new LinkedHashMap<>();
    out.put( "connector", connector );
    out.put( "files", files );
    return ok( out );
  }

  /** One of the files {@link #drivers} names; the query is signed. */
  @GET
  @Path( "/drivers/content" )
  @Facet( name = "Unsupported" )
  @SuppressWarnings( "unchecked" )
  public Response driverContent( @QueryParam( "connector" ) String connector, @QueryParam( "name" ) String name,
                                 @QueryParam( "file" ) String file, @Context HttpServletRequest request ) {
    String client = ConnectorConnectionsResource.client( request );
    if ( limited( client ) ) {
      return answer( 429, "RATE", "too many calls; try again in a minute" );
    }
    RunGrants.Use use;
    try {
      use = verify( request, new byte[ 0 ], client, GrantScope.Kind.JDBC, name == null ? "" : name,
        GrantScope.Access.READ );
    } catch ( RunGrants.Refused e ) {
      return refused( e );
    }
    if ( connector == null || name == null || file == null ) {
      return answer( 400, "BAD_REQUEST", "give the connector id, the connection name and the file" );
    }
    Object found = driverFiles( use, connector, name );
    if ( found instanceof Response r ) {
      return r;
    }
    for ( DriverFile f : (List<DriverFile>) found ) {
      if ( f.file().equals( file ) ) {
        AUDIT.info( "connector driver sent to a worker: connector={} file={} sha256={} run-owner={} client={}",
          connector, f.file(), f.sha256(), use.owner(), client );
        java.nio.file.Path path = f.path();
        return Response.ok( (jakarta.ws.rs.core.StreamingOutput) out -> java.nio.file.Files.copy( path, out ),
          "application/java-archive" ).cacheControl( noStore() ).build();
      }
    }
    return answer( 404, "NOT_FOUND", "the connector " + connector + " uses no driver file named " + file );
  }

  /** The driver files of a customer connector for a run's connection, or the answer that refuses it. */
  private Object driverFiles( RunGrants.Use use, String connector, String name ) {
    Optional<ConnectorRegistry.Connector> c = connectors.get().flatMap( r -> r.connector( connector ) );
    Optional<java.nio.file.Path> root = driversRoot.get();
    if ( c.isEmpty() || root.isEmpty()
      || c.get().descriptor().driver().source() != ConnectorDescriptor.Driver.Source.CUSTOMER ) {
      return answer( 404, "NOT_FOUND", "this server has no driver of the connector " + connector + " to give" );
    }
    try {
      if ( asOwner.resolve( use.owner(), connector, name ).isEmpty() ) {
        return answer( 404, "NOT_FOUND", "the run's owner has no connection named " + name + " of that connector" );
      }
    } catch ( ServerConnectionResolver.ServerOnlyException e ) {
      return answer( 403, "SERVER_ONLY", "the connection " + name + " is kept on the server" );
    } catch ( ConnectorException e ) {
      if ( e.reason() == ConnectorException.Reason.AUTH ) {
        return answer( 403, "FORBIDDEN", e.getMessage() );
      }
      // a connection that can't open as saved still names its connector: the driver is what the worker lacks
    } catch ( Exception e ) {
      return answer( 409, "OTHER", "the connection can't be read as saved" );
    }
    try {
      ConnectorDescriptor d = c.get().descriptor();
      CustomerDrivers.Found f = CustomerDrivers.find( d, root.get() );
      if ( !f.ready() ) {
        return answer( 404, "NOT_FOUND", "this server has no driver of the connector " + connector + " to give" );
      }
      DriverStore.Record record = new DriverStore( root.get(), clock ).record( connector );
      List<DriverFile> out = new ArrayList<>();
      for ( java.nio.file.Path p : f.jars() ) {
        String file = p.getFileName().toString();
        out.add( new DriverFile( file, p, CustomerDrivers.sha256( p ),
          record.entry( file ).map( DriverStore.Entry::version ).orElse( null ) ) );
      }
      return out;
    } catch ( java.io.IOException e ) {
      return answer( 409, "OTHER", "the driver files can't be read" );
    }
  }

  // ---- Connectors (CWBA-802): a worker on another machine fetches a connector type it lacks for a run ----

  /** The markers that keep an installed plugin from being used: turned off, or removed at the next start. */
  static final List<String> NOT_IN_USE = List.of( ".helix-disabled", ".plugin-manager-delete", ".kettle-ignore" );

  /** The Kettle database type of connector {@code id}, as helix-connectors-kettle names it. */
  static String typeId( String connectorId ) {
    return "CONNECTOR_" + connectorId.toUpperCase( java.util.Locale.ROOT ).replace( '-', '_' );
  }

  /** A connector to give: its plugin's folder, the connector's folder name in it, its version and files. */
  private record Served( java.nio.file.Path plugin, String folder, String version, Map<String, String> files ) { }

  /**
   * Body {@code {"type": "CONNECTOR_X"}}: the plugin, version and files (its {@code connector.json} and the jars its
   * package bundles, with SHA-256) that give the connector type, when its plugin is installed with checksums and in use
   * here, and the run's grant covers a connection of its owner that uses it. Tray is never asked for these.
   */
  @POST
  @Path( "/connectors" )
  @Produces( APPLICATION_JSON )
  @Facet( name = "Unsupported" )
  public Response connectorFiles( byte[] body, @Context HttpServletRequest request ) {
    String client = ConnectorConnectionsResource.client( request );
    if ( limited( client ) ) {
      return answer( 429, "RATE", "too many calls; try again in a minute" );
    }
    RunGrants.Use use;
    try {
      use = verify( request, body, client, null, null, null );
    } catch ( RunGrants.Refused e ) {
      return refused( e );
    }
    String type = field( body, "type" );
    if ( type == null || !type.matches( CONNECTOR_TYPE ) ) {
      return answer( 400, "BAD_REQUEST", "give the connector type" );
    }
    Object found = served( use, type, client );
    if ( found instanceof Response r ) {
      return r;
    }
    Served s = (Served) found;
    return ok( org.pentaho.helix.plugins.connector.runtime.ConnectorSync.answer( s.plugin().getFileName().toString(),
      s.version(), s.folder(), s.files() ) );
  }

  /** One of the files {@link #connectorFiles} names; the query is signed. */
  @GET
  @Path( "/connectors/content" )
  @Facet( name = "Unsupported" )
  public Response connectorContent( @QueryParam( "type" ) String type, @QueryParam( "file" ) String file,
                                    @Context HttpServletRequest request ) {
    String client = ConnectorConnectionsResource.client( request );
    if ( limited( client ) ) {
      return answer( 429, "RATE", "too many calls; try again in a minute" );
    }
    RunGrants.Use use;
    try {
      use = verify( request, new byte[ 0 ], client, null, null, null );
    } catch ( RunGrants.Refused e ) {
      return refused( e );
    }
    if ( type == null || file == null || !type.matches( CONNECTOR_TYPE ) ) {
      return answer( 400, "BAD_REQUEST", "give the connector type and the file" );
    }
    Object found = served( use, type, client );
    if ( found instanceof Response r ) {
      return r;
    }
    Served s = (Served) found;
    String sha = s.files().get( file );
    java.nio.file.Path path = s.plugin().resolve( file ).normalize();
    if ( sha == null || !path.startsWith( s.plugin() )
      || !java.nio.file.Files.isRegularFile( path, java.nio.file.LinkOption.NOFOLLOW_LINKS ) ) {
      return answer( 404, "NOT_FOUND", "the connector type " + type + " has no such file to give" );
    }
    AUDIT.info( "connector file sent to a worker: type={} plugin={} file={} sha256={} run={} run-owner={} client={}",
      type, s.plugin().getFileName(), file, sha, use.runId(), use.owner(), client );
    return Response.ok( (jakarta.ws.rs.core.StreamingOutput) out -> java.nio.file.Files.copy( path, out ),
      "application/octet-stream" ).cacheControl( noStore() ).build();
  }

  static final String CONNECTOR_TYPE = "CONNECTOR_[A-Z0-9_]{1,64}";

  /** The connector of type {@code type} a run may have, or the answer that refuses it. */
  private Object served( RunGrants.Use use, String type, String client ) {
    Optional<java.nio.file.Path> system = systemRoot.get().map( p -> p.toAbsolutePath().normalize() );
    Optional<ConnectorRegistry.Connector> c = connectors.get().flatMap( r -> r.connectors().stream()
      .filter( x -> typeId( x.id() ).equals( type ) ).findFirst() );
    if ( c.isEmpty() || system.isEmpty() ) {
      return answer( 404, "NOT_FOUND", "this server has no connector of type " + type );
    }
    java.nio.file.Path plugin = system.get().resolve( c.get().pluginId() ).normalize();
    java.nio.file.Path folder = c.get().folder().toAbsolutePath().normalize();
    if ( !plugin.startsWith( system.get() ) || plugin.equals( system.get() ) || !folder.startsWith( plugin ) ) {
      return answer( 404, "NOT_FOUND", "this server has no connector of type " + type + " to give" );
    }
    for ( String marker : NOT_IN_USE ) {
      if ( java.nio.file.Files.exists( plugin.resolve( marker ), java.nio.file.LinkOption.NOFOLLOW_LINKS ) ) {
        AUDIT.info( "connector refused to a worker: type={} plugin={} reason=not in use run={} client={}", type,
          c.get().pluginId(), use.runId(), client );
        return answer( 404, "NOT_IN_USE", "the plugin of connector type " + type
          + " is turned off or removed on this server" );
      }
    }
    if ( !coversAConnectionOf( use, c.get().id() ) ) {
      AUDIT.info( "connector refused to a worker: type={} reason=not covered run={} run-owner={} client={}", type,
        use.runId(), use.owner(), client );
      return answer( 403, "NOT_COVERED", "this run's grant covers no connection of connector type " + type );
    }
    String name = folder.getFileName().toString();
    Map<String, String> files;
    try {
      files = org.pentaho.helix.plugins.pkg.InstalledFiles.connectorFiles( plugin, name );
    } catch ( org.pentaho.helix.plugins.pkg.InstalledFiles.Mismatch e ) {
      return answer( 409, "NOT_CHECKED", "the connector type " + type + " can't be given: " + e.getMessage() );
    } catch ( java.io.IOException e ) {
      return answer( 409, "OTHER", "the connector's files can't be read" );
    }
    return new Served( plugin, name, version( system.get(), c.get().pluginId() ), files );
  }

  /** Whether the run's grant covers a connection of its owner that uses connector {@code connectorId}. */
  private boolean coversAConnectionOf( RunGrants.Use use, String connectorId ) {
    for ( GrantScope.Entry e : use.scope().entries() ) {
      if ( e.kind() != GrantScope.Kind.JDBC ) {
        continue;
      }
      try {
        if ( asOwner.resolve( use.owner(), connectorId, e.name() ).isPresent() ) {
          return true;
        }
      } catch ( ServerConnectionResolver.ServerOnlyException x ) {
        // kept on the server: not one a worker may use
      } catch ( ConnectorException x ) {
        if ( x.reason() != ConnectorException.Reason.AUTH ) {
          return true; // a connection that can't open as saved still names its connector
        }
      } catch ( Exception x ) {
        // unreadable: not counted
      }
    }
    return false;
  }

  /** The installed version of a plugin, from its manifest; {@code 0} when it has none. */
  private static String version( java.nio.file.Path system, String pluginId ) {
    java.nio.file.Path m = new org.pentaho.platform.plugin.services.pluginmgr.manager.PluginManagerFolders( system )
      .manifest( pluginId );
    if ( !java.nio.file.Files.isRegularFile( m ) ) {
      return "0";
    }
    try ( InputStream in = java.nio.file.Files.newInputStream( m ) ) {
      return org.pentaho.helix.plugins.manifest.ManifestReader.read( in ).version().toString();
    } catch ( Exception e ) {
      return "0";
    }
  }

  // ---- VFS connections (CWBA-741): a worker run reads and writes the server's vfsc:// connections as its owner ----

  /** The operations under {@code /vfs/}: what each does with the connection. */
  static final Map<String, GrantScope.Access> VFS_OPS = Map.of( "list", GrantScope.Access.READ, "stat",
    GrantScope.Access.READ, "exists", GrantScope.Access.READ, "probe", GrantScope.Access.READ, "mkdir",
    GrantScope.Access.WRITE, "delete", GrantScope.Access.WRITE );

  /**
   * Body {@code {"connection": "<name>", "path": "<path under its root>"}} (and for list {@code glob}, {@code limit},
   * {@code pageToken}); signed with the run's key, as the grant's {@code X-Helix-Grant-Id}.
   */
  @POST
  @Path( "/vfs/{op}" )
  @Produces( APPLICATION_JSON )
  @Facet( name = "Unsupported" )
  public Response vfs( @PathParam( "op" ) String op, byte[] body, @Context HttpServletRequest request ) {
    String client = ConnectorConnectionsResource.client( request );
    if ( limited( client ) ) {
      return answer( 429, "RATE", "too many calls; try again in a minute" );
    }
    GrantScope.Access access = VFS_OPS.get( op );
    JsonNode req = json( body );
    String name = req == null ? null : text( req, "connection" );
    Target t;
    try {
      // verify the signature before looking at the request's content
      t = target( request, GrantSignatures.bodyHash( body == null ? new byte[ 0 ] : body ), client,
        name == null ? "" : name, access == null ? GrantScope.Access.WRITE : access );
    } catch ( RunGrants.Refused e ) {
      return refused( e );
    } catch ( Answer a ) {
      return a.response;
    }
    if ( access == null ) {
      return answer( 404, "NOT_FOUND", "no such operation" );
    }
    String path = path( text( req, "path" ) );
    String owner = t.use.owner();
    String id = t.connection.id();
    try {
      switch ( op ) {
        case "list": {
          VfsListing l = t.service.list( owner, id, path, text( req, "glob" ), req.path( "limit" ).asInt( 1000 ),
            text( req, "pageToken" ) );
          List<Map<String, Object>> entries = new ArrayList<>();
          l.entries().forEach( e -> entries.add( entry( e ) ) );
          Map<String, Object> out = new LinkedHashMap<>();
          out.put( "entries", entries );
          if ( l.nextToken() != null ) {
            out.put( "nextToken", l.nextToken() );
          }
          return ok( out );
        }
        case "stat":
          return ok( entry( t.service.stat( owner, id, path ) ) );
        case "exists":
          return ok( Map.of( "exists", t.service.exists( owner, id, path ) ) );
        case "probe":
          t.service.list( owner, id, "", null, 1, null );
          return ok( Map.of() );
        case "mkdir":
          t.service.mkdir( owner, id, path );
          return ok( Map.of() );
        default:
          t.service.delete( owner, id, path );
          return ok( Map.of() );
      }
    } catch ( VfsConnectionException e ) {
      return vfsRefused( e );
    }
  }

  /** A file's content, as the run's owner. The query names the connection and the path; the call is signed. */
  @GET
  @Path( "/vfs/read" )
  @Facet( name = "Unsupported" )
  public Response vfsRead( @QueryParam( "connection" ) String name, @QueryParam( "path" ) String file,
                           @Context HttpServletRequest request ) {
    String client = ConnectorConnectionsResource.client( request );
    if ( limited( client ) ) {
      return answer( 429, "RATE", "too many calls; try again in a minute" );
    }
    Target t;
    try {
      t = target( request, GrantSignatures.bodyHash( new byte[ 0 ] ), client, name == null ? "" : name,
        GrantScope.Access.READ );
    } catch ( RunGrants.Refused e ) {
      return refused( e );
    } catch ( Answer a ) {
      return a.response;
    }
    try {
      InputStream in = t.service.read( t.use.owner(), t.connection.id(), path( file ) );
      return Response.ok( (jakarta.ws.rs.core.StreamingOutput) out -> {
        try ( in ) {
          in.transferTo( out );
        }
      }, "application/octet-stream" ).cacheControl( noStore() ).build();
    } catch ( VfsConnectionException e ) {
      return vfsRefused( e );
    }
  }

  /**
   * Writes a file as the run's owner. The body is the content, of the length in {@code Content-Length}; the signature
   * covers the query (connection, path, content type, overwrite) and that length, not the bytes.
   */
  @PUT
  @Path( "/vfs/write" )
  @Produces( APPLICATION_JSON )
  @Facet( name = "Unsupported" )
  public Response vfsWrite( @QueryParam( "connection" ) String name, @QueryParam( "path" ) String file,
                            @QueryParam( "contentType" ) String contentType,
                            @QueryParam( "overwrite" ) String overwrite, InputStream body,
                            @Context HttpServletRequest request ) {
    String client = ConnectorConnectionsResource.client( request );
    if ( limited( client ) ) {
      return answer( 429, "RATE", "too many calls; try again in a minute" );
    }
    long length = request.getContentLengthLong();
    Target t;
    try {
      t = target( request, GrantSignatures.unsigned( length ), client, name == null ? "" : name,
        GrantScope.Access.WRITE );
    } catch ( RunGrants.Refused e ) {
      return refused( e );
    } catch ( Answer a ) {
      return a.response;
    }
    try {
      VfsEntryInfo e = t.service.write( t.use.owner(), t.connection.id(), path( file ),
        body == null ? InputStream.nullInputStream() : body, length, contentType, Boolean.parseBoolean( overwrite ) );
      return ok( entry( e ) );
    } catch ( VfsConnectionException e ) {
      return vfsRefused( e );
    }
  }

  /** A verified call's run, its owner's connection, and the service. */
  private static final class Target {
    final RunGrants.Use use;
    final VfsConnectionSummary connection;
    final IVfsConnectionService service;

    Target( RunGrants.Use use, VfsConnectionSummary connection, IVfsConnectionService service ) {
      this.use = use;
      this.connection = connection;
      this.service = service;
    }
  }

  /** A refusal found after the grant was verified. */
  private static final class Answer extends Exception {
    final transient Response response;

    Answer( Response response ) {
      super( null, null, false, false );
      this.response = response;
    }
  }

  /**
   * Verifies the call against the grant (its signature, that it is a VFS grant, and that it covers the connection for
   * this access), then finds the connection as the run's owner and checks it may be used by workers.
   */
  private Target target( HttpServletRequest request, String bodyHash, String client, String name,
                         GrantScope.Access access ) throws RunGrants.Refused, Answer {
    RunGrants.Use use = grants.verify( request.getHeader( GrantSignatures.GRANT_ID_HEADER ), request.getMethod(),
      request.getRequestURI(), request.getQueryString(), request.getHeader( GrantSignatures.SIGNATURE_HEADER ),
      bodyHash, GrantScope.Kind.VFS, name, access, client );
    if ( name.isEmpty() ) {
      throw new Answer( answer( 400, "BAD_REQUEST", "give the connection's name" ) );
    }
    IVfsConnectionService service = vfs.get();
    if ( service == null ) {
      throw new Answer( answer( 503, "UNAVAILABLE", "this server's VFS connections service is not running" ) );
    }
    VfsConnectionSummary c = service.find( use.owner(), name ).orElse( null );
    if ( c == null ) {
      throw new Answer( answer( 404, "NOT_FOUND", "the run's owner has no VFS connection named " + name ) );
    }
    if ( !service.usableByWorkers( use.owner(), c.id() ) ) {
      throw new Answer( answer( 403, "SERVER_ONLY", "the VFS connection " + name + " is kept on the server" ) );
    }
    // the owner's own share decides too: a grant never lets a run do more than its owner may (CWBA-753)
    VfsAccess needs = access == GrantScope.Access.WRITE ? VfsAccess.WRITE : VfsAccess.READ;
    if ( !c.access().contains( needs ) ) {
      throw new Answer( answer( 403, "FORBIDDEN", "the run's owner may not " + ( needs == VfsAccess.WRITE ? "write to"
        : "read from" ) + " the VFS connection " + name ) );
    }
    return new Target( use, c, service );
  }

  /** A path under the connection's root, without a leading slash. */
  private static String path( String p ) {
    return p == null ? "" : p.startsWith( "/" ) ? p.substring( 1 ) : p;
  }

  private static JsonNode json( byte[] body ) {
    if ( body == null || body.length == 0 || body.length > MAX_BODY ) {
      return null;
    }
    try {
      JsonNode n = JSON.readTree( body );
      return n != null && n.isObject() ? n : null;
    } catch ( Exception e ) {
      return null;
    }
  }

  private static String text( JsonNode n, String field ) {
    JsonNode v = n == null ? null : n.get( field );
    return v != null && v.isTextual() ? v.asText() : null;
  }

  private static Map<String, Object> entry( VfsEntryInfo e ) {
    Map<String, Object> n = new LinkedHashMap<>();
    n.put( "path", e.path() );
    n.put( "folder", e.folder() );
    if ( !e.folder() ) {
      n.put( "size", e.size() );
    }
    if ( e.modified() != null ) {
      n.put( "modified", e.modified().toEpochMilli() );
    }
    return n;
  }

  private static Response vfsRefused( VfsConnectionException e ) {
    int status = switch ( e.getKind() ) {
      case NOT_FOUND -> 404;
      case FORBIDDEN, STORAGE_DENIED -> 403;
      case ALREADY_EXISTS, NOT_EMPTY -> 409;
      case INVALID_PATH -> 400;
      case UNSUPPORTED -> 501;
      default -> 503;
    };
    return answer( status, e.getKind().name(), e.getMessage() == null ? e.getKind().name() : e.getMessage() );
  }

  private RunGrants.Use verify( HttpServletRequest request, byte[] body, String client, GrantScope.Kind kind,
                                String name, GrantScope.Access access ) throws RunGrants.Refused {
    return grants.verify( request.getHeader( GrantSignatures.GRANT_ID_HEADER ), request.getMethod(),
      request.getRequestURI(), request.getQueryString(), request.getHeader( GrantSignatures.SIGNATURE_HEADER ),
      GrantSignatures.bodyHash( body ), kind, name, access, client );
  }

  /** Whether {@code client} made more than {@link #PER_MINUTE} calls this minute. */
  boolean limited( String client ) {
    long minute = clock.millis() / 60_000;
    long[] c = CALLS.compute( client, ( k, v ) -> v == null || v[ 0 ] != minute ? new long[] { minute, 1 }
      : new long[] { minute, v[ 1 ] + 1 } );
    if ( CALLS.size() > 10_000 ) {
      CALLS.values().removeIf( v -> v[ 0 ] != minute );
    }
    return c[ 1 ] > PER_MINUTE;
  }

  private static String field( byte[] body, String name ) {
    if ( body == null || body.length == 0 || body.length > MAX_BODY ) {
      return null;
    }
    try {
      JsonNode n = JSON.readTree( body ).get( name );
      return n != null && n.isTextual() && !n.asText().isBlank() ? n.asText() : null;
    } catch ( Exception e ) {
      return null;
    }
  }

  private static Response refused( RunGrants.Refused e ) {
    return RunGrants.Refused.GRANT.equals( e.code() ) ? answer( 401, e.code(), e.getMessage() )
      : answer( 403, e.code(), e.getMessage() );
  }

  private static Response ok( Map<String, ?> body ) {
    try {
      return Response.ok( JSON.writeValueAsString( body ), APPLICATION_JSON ).cacheControl( noStore() )
        .header( "Pragma", "no-cache" ).build();
    } catch ( Exception e ) {
      return Response.serverError().build();
    }
  }

  private static Response answer( int status, String code, String message ) {
    try {
      return Response.status( status ).type( APPLICATION_JSON ).cacheControl( noStore() )
        .entity( JSON.writeValueAsString( Map.of( "code", code, "message", message ) ) ).build();
    } catch ( Exception e ) {
      return Response.status( status ).build();
    }
  }

  private static CacheControl noStore() {
    CacheControl c = new CacheControl();
    c.setNoStore( true );
    c.setNoCache( true );
    c.setPrivate( true );
    return c;
  }
}
