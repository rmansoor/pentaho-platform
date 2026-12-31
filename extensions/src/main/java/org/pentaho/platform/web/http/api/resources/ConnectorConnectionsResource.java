/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package org.pentaho.platform.web.http.api.resources;

import static jakarta.ws.rs.core.MediaType.APPLICATION_JSON;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.crosswalkdata.platform.connectors.ConnectionFiles;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.DELETE;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.HeaderParam;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.PUT;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.QueryParam;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Context;
import jakarta.ws.rs.core.CacheControl;
import jakarta.ws.rs.core.Response;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.io.InputStream;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.Supplier;
import org.codehaus.enunciate.Facet;
import org.pentaho.helix.connector.spi.ConnectorException;
import org.pentaho.helix.plugins.connector.ConnectorDescriptor;
import org.pentaho.helix.plugins.connector.runtime.ConnectionResolver;
import org.pentaho.helix.plugins.connector.runtime.NativeConnectionResolver;
import org.pentaho.platform.plugin.services.connectors.NativeServerConnections;
import org.pentaho.helix.plugins.connector.runtime.ConnectorRegistry;
import org.pentaho.database.model.IDatabaseConnection;
import org.pentaho.database.service.IDatabaseDialectService;
import org.pentaho.platform.api.data.IConnectorDialect;
import org.pentaho.platform.api.engine.IAuthorizationPolicy;
import org.pentaho.platform.api.repository.datasource.IDatasourceMgmtService;
import org.pentaho.platform.api.engine.IPentahoSession;
import org.pentaho.platform.engine.core.system.PentahoSessionHolder;
import org.pentaho.platform.engine.core.system.PentahoSystem;
import org.pentaho.platform.plugin.services.connectors.Connectors;
import org.pentaho.platform.plugin.services.connectors.ServerConnectionResolver;
import org.pentaho.platform.security.policy.rolebased.actions.AdministerSecurityAction;
import org.pentaho.platform.security.policy.rolebased.actions.RepositoryCreateAction;
import org.pentaho.platform.security.policy.rolebased.actions.UseSharedConnectionsAction;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Gives the PDI designer a saved JDBC connection's details by its name (CWBA-624c). The designer is signed in to this
 * server's repository; its connection list is the repository's, and when a transformation opens a connection of a
 * connector's type, the designer asks here for its URL, user, password and other settings.
 *
 * <p>The connection is read as the signed-in user, exactly as Kettle inside the server reads it
 * ({@link ServerConnectionResolver}). That user must be able to read the connection, must have Create Content, which
 * designing pipelines needs, and must have Use Shared Connections (or Administer Security), the permission without
 * which the repository masks a shared connection's password: without it the answer is the same as for a connection
 * that isn't there, so this endpoint never gives a password the repository would hide. A connection whose "Usable by
 * workers" switch is off stays on the server and is refused ({@code SERVER_ONLY}). The answer is never cached by the
 * client or a proxy. Each answer writes an audit line with the user, the connection and the client, never a value.
 *
 * <p>200 with {@code url} and {@code properties}; 404 when the user has no such connection of that connector (the
 * designer then uses the connection's own settings); 403 when this user may not have it (without Use Shared
 * Connections, with the not-found body); 409 when it can't be opened as saved; 400 for a bad request.
 *
 * <p>CWBA-1370: {@code /{name}/files} lists, uploads to, replaces and deletes the data files in a connection's files
 * folder (a connector with the {@code files} capability, such as DuckDB), for people who may change connections
 * (Manage Data Sources and Create Content). See {@link ConnectionFiles}.
 */
@Path( "/connectors/v1/connections" )
public class ConnectorConnectionsResource {

  static final String AUDIT = "org.pentaho.helix.audit.connectors";
  private static final Logger audit = LoggerFactory.getLogger( AUDIT );
  private static final ObjectMapper JSON = new ObjectMapper();

  private final Supplier<IPentahoSession> session;
  private final Supplier<Optional<ConnectorRegistry>> registry;
  private final Supplier<ConnectionResolver> resolver;
  private final Predicate<String> allowed;
  private final java.util.function.BiFunction<String, NativeConnectionResolver.Access,
    Optional<NativeConnectionResolver.Resolved>> natives;
  private final Function<String, Optional<java.nio.file.Path>> filesFolders;
  private final Supplier<Long> maxUploadBytes;

  /** The setting in pentaho.xml for the largest upload into a connection's files folder, in MB (CWBA-1370). */
  static final String MAX_UPLOAD_SETTING = "connector-files-upload-max-mb";
  static final long DEFAULT_MAX_UPLOAD_MB = 100;

  public ConnectorConnectionsResource() {
    this( PentahoSessionHolder::getSession, Connectors::registry, () -> new ServerConnectionResolver().outsideServer(),
      ConnectorConnectionsResource::policyAllows );
  }

  ConnectorConnectionsResource( Supplier<IPentahoSession> session, Supplier<Optional<ConnectorRegistry>> registry,
                                Supplier<ConnectionResolver> resolver, Predicate<String> allowed ) {
    this( session, registry, resolver, allowed, NativeServerConnections::resolve );
  }

  ConnectorConnectionsResource( Supplier<IPentahoSession> session, Supplier<Optional<ConnectorRegistry>> registry,
                                Supplier<ConnectionResolver> resolver, Predicate<String> allowed,
                                java.util.function.BiFunction<String, NativeConnectionResolver.Access,
                                  Optional<NativeConnectionResolver.Resolved>> natives ) {
    this( session, registry, resolver, allowed, natives, ConnectorConnectionsResource::serverFilesFolder,
      ConnectorConnectionsResource::maxUploadFromSettings );
  }

  ConnectorConnectionsResource( Supplier<IPentahoSession> session, Supplier<Optional<ConnectorRegistry>> registry,
                                Supplier<ConnectionResolver> resolver, Predicate<String> allowed,
                                java.util.function.BiFunction<String, NativeConnectionResolver.Access,
                                  Optional<NativeConnectionResolver.Resolved>> natives,
                                Function<String, Optional<java.nio.file.Path>> filesFolders,
                                Supplier<Long> maxUploadBytes ) {
    this.filesFolders = filesFolders;
    this.maxUploadBytes = maxUploadBytes;
    this.natives = natives;
    this.session = session;
    this.registry = registry;
    this.resolver = resolver;
    this.allowed = allowed;
  }

  /** Body {@code {"connector": "<id>", "name": "<connection name>"}}. */
  @POST
  @Path( "/resolve" )
  @Consumes( APPLICATION_JSON )
  @Produces( APPLICATION_JSON )
  @Facet( name = "Unsupported" )
  public Response resolve( String body, @Context HttpServletRequest request ) {
    String client = client( request );
    IPentahoSession s = session.get();
    if ( s == null || !s.isAuthenticated() ) {
      return Response.status( Response.Status.UNAUTHORIZED ).build();
    }
    String connector;
    String name;
    try {
      JsonNode req = JSON.readTree( body == null ? "" : body );
      connector = text( req, "connector" );
      name = text( req, "name" );
    } catch ( Exception e ) {
      connector = null;
      name = null;
    }
    if ( connector == null || name == null ) {
      return answer( Response.Status.BAD_REQUEST, "BAD_REQUEST", "give the connector id and the connection name" );
    }
    String user = s.getName();
    if ( !allowed.test( RepositoryCreateAction.NAME ) ) {
      audit.info( "connector connection for the designer refused: connector={} connection={} by={} client={} "
        + "reason=create-content", connector, name, user, client );
      return answer( Response.Status.FORBIDDEN, "FORBIDDEN",
        "you need the Create Content permission to use this server's connections in the PDI designer" );
    }
    if ( !allowed.test( UseSharedConnectionsAction.NAME ) && !allowed.test( AdministerSecurityAction.NAME ) ) {
      // the repository masks this user's shared connection passwords: say nothing more than "not found"
      audit.info( "connector connection for the designer refused: connector={} connection={} by={} client={} "
        + "reason=use-shared-connections", connector, name, user, client );
      return notFound( Response.Status.FORBIDDEN );
    }
    final String id = connector;
    boolean jdbc = registry.get().flatMap( r -> r.connector( id ) )
      .map( c -> c.descriptor().kind() == ConnectorDescriptor.Kind.JDBC ).orElse( false );
    if ( !jdbc ) {
      audit.info( "connector connection for the designer not found: connector={} connection={} by={} client={}",
        connector, name, user, client );
      return notFound( Response.Status.NOT_FOUND );
    }
    Optional<ConnectionResolver.Resolved> resolved;
    try {
      resolved = resolver.get().resolve( connector, name );
    } catch ( ServerConnectionResolver.ServerOnlyException e ) {
      audit.info( "connector connection for the designer refused: connector={} connection={} by={} client={} "
        + "reason=server-only", connector, name, user, client );
      return answer( Response.Status.FORBIDDEN, "SERVER_ONLY", e.getMessage() );
    } catch ( ConnectorException e ) {
      audit.info( "connector connection for the designer refused: connector={} connection={} by={} client={} reason={}",
        connector, name, user, client, e.reason() );
      return e.reason() == ConnectorException.Reason.AUTH
        ? answer( Response.Status.FORBIDDEN, "FORBIDDEN", e.getMessage() )
        : answer( Response.Status.CONFLICT, e.reason().name(), e.getMessage() );
    }
    if ( resolved.isEmpty() ) {
      audit.info( "connector connection for the designer not found: connector={} connection={} by={} client={}",
        connector, name, user, client );
      return notFound( Response.Status.NOT_FOUND );
    }
    audit.info( "connector connection given to the designer: connector={} connection={} by={} client={}", connector,
      name, user, client );
    Map<String, Object> out = new LinkedHashMap<>();
    out.put( "url", resolved.get().url() );
    out.put( "properties", resolved.get().properties() );
    try {
      return Response.ok( JSON.writeValueAsString( out ), APPLICATION_JSON ).cacheControl( noStore() )
        .header( "Pragma", "no-cache" ).build();
    } catch ( Exception e ) {
      return Response.serverError().build();
    }
  }

  /**
   * A native connection for the designer's "Connector input" and "Connector output" steps (CWBA-624e). Body
   * {@code {"name": "<connection name>", "access": "READ" | "WRITE"}}. The user needs Create Content, and the
   * connection must be shared with them for that access; 200 with {@code connector}, {@code settings} and
   * {@code secrets}, 404 when there is none they may use, 403 {@code SERVER_ONLY} when it is kept on the server.
   */
  @POST
  @Path( "/native" )
  @Consumes( APPLICATION_JSON )
  @Produces( APPLICATION_JSON )
  @Facet( name = "Unsupported" )
  public Response resolveNative( String body, @Context HttpServletRequest request ) {
    String client = client( request );
    IPentahoSession s = session.get();
    if ( s == null || !s.isAuthenticated() ) {
      return Response.status( Response.Status.UNAUTHORIZED ).build();
    }
    String name;
    NativeConnectionResolver.Access access;
    try {
      JsonNode req = JSON.readTree( body == null ? "" : body );
      name = text( req, "name" );
      access = NativeServerConnections.access( text( req, "access" ) );
    } catch ( Exception e ) {
      name = null;
      access = null;
    }
    if ( name == null || access == null ) {
      return answer( Response.Status.BAD_REQUEST, "BAD_REQUEST", "give the connection name and READ or WRITE" );
    }
    String user = s.getName();
    if ( !allowed.test( RepositoryCreateAction.NAME ) ) {
      audit.info( "native connection for the designer refused: connection={} access={} by={} client={} "
        + "reason=create-content", name, access, user, client );
      return answer( Response.Status.FORBIDDEN, "FORBIDDEN",
        "you need the Create Content permission to use this server's connections in the PDI designer" );
    }
    Optional<NativeConnectionResolver.Resolved> resolved;
    try {
      resolved = natives.apply( name, access );
    } catch ( ServerConnectionResolver.ServerOnlyException e ) {
      audit.info( "native connection for the designer refused: connection={} access={} by={} client={} "
        + "reason=server-only", name, access, user, client );
      return answer( Response.Status.FORBIDDEN, "SERVER_ONLY", e.getMessage() );
    } catch ( ConnectorException e ) {
      audit.info( "native connection for the designer refused: connection={} access={} by={} client={} reason={}",
        name, access, user, client, e.reason() );
      return e.reason() == ConnectorException.Reason.AUTH
        ? answer( Response.Status.FORBIDDEN, "FORBIDDEN", e.getMessage() )
        : answer( Response.Status.CONFLICT, e.reason().name(), e.getMessage() );
    }
    if ( resolved.isEmpty() ) {
      audit.info( "native connection for the designer not found: connection={} access={} by={} client={}", name,
        access, user, client );
      return notFound( Response.Status.NOT_FOUND );
    }
    audit.info( "native connection given to the designer: connection={} access={} by={} client={}", name, access,
      user, client );
    try {
      return Response.ok( JSON.writeValueAsString( NativeServerConnections.body( resolved.get() ) ), APPLICATION_JSON )
        .cacheControl( noStore() ).header( "Pragma", "no-cache" ).build();
    } catch ( Exception e ) {
      return Response.serverError().build();
    }
  }

  /** CWBA-1370: the data files in the connection's files folder, as {@code files} (path, size, modified). */
  @GET
  @Path( "/{name}/files" )
  @Produces( APPLICATION_JSON )
  @Facet( name = "Unsupported" )
  public Response files( @PathParam( "name" ) String name, @Context HttpServletRequest request ) {
    return withFiles( "list", name, null, request, files -> {
      ConnectionFiles.Listing l = files.list();
      List<Map<String, Object>> out = l.files().stream().map( e -> {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put( "path", e.path() );
        m.put( "size", e.size() );
        m.put( "modified", e.modified() == null ? null : e.modified().toString() );
        return m;
      } ).toList();
      Map<String, Object> body = new LinkedHashMap<>();
      body.put( "files", out );
      body.put( "truncated", l.truncated() );
      body.put( "maxUploadBytes", maxUploadBytes.get() );
      body.put( "types", ConnectionFiles.TYPES.stream().sorted().toList() );
      return ok( body );
    } );
  }

  /**
   * CWBA-1370: uploads the request body as {@code path} in the connection's files folder; an existing file is replaced
   * only with {@code replace=true} (409 otherwise). 413 over the limit, 415 for another file type.
   */
  @PUT
  @Path( "/{name}/files/{path: .+}" )
  @Consumes( MediaType.WILDCARD )
  @Produces( APPLICATION_JSON )
  @Facet( name = "Unsupported" )
  public Response upload( @PathParam( "name" ) String name, @PathParam( "path" ) String path,
                          @QueryParam( "replace" ) boolean replace, @HeaderParam( "Content-Length" ) Long length,
                          InputStream body, @Context HttpServletRequest request ) {
    return withFiles( replace ? "replace" : "upload", name, path, request, files -> {
      ConnectionFiles.checkName( path );
      long max = maxUploadBytes.get();
      if ( length != null && length > max ) {
        throw new ConnectionFiles.Refused( 413, "TOO_LARGE", path + " is larger than the most this server accepts" );
      }
      ConnectionFiles.Entry e = files.write( path, body == null ? InputStream.nullInputStream() : body, max, replace );
      audit.info( "connection file {}: connection={} file={} bytes={} by={} client={}", replace ? "replaced"
        : "uploaded", name, e.path(), e.size(), user(), client( request ) );
      Map<String, Object> m = new LinkedHashMap<>();
      m.put( "path", e.path() );
      m.put( "size", e.size() );
      m.put( "modified", e.modified() == null ? null : e.modified().toString() );
      return ok( m );
    } );
  }

  /** CWBA-1370: deletes {@code path} from the connection's files folder. */
  @DELETE
  @Path( "/{name}/files/{path: .+}" )
  @Produces( APPLICATION_JSON )
  @Facet( name = "Unsupported" )
  public Response deleteFile( @PathParam( "name" ) String name, @PathParam( "path" ) String path,
                              @Context HttpServletRequest request ) {
    return withFiles( "delete", name, path, request, files -> {
      long size = files.delete( path );
      audit.info( "connection file deleted: connection={} file={} bytes={} by={} client={}", name, path, size, user(),
        client( request ) );
      return Response.noContent().cacheControl( noStore() ).build();
    } );
  }

  private interface FilesCall {
    Response run( ConnectionFiles files ) throws IOException;
  }

  /** The permission, the connection and its folder, then {@code call}; every refusal writes an audit line. */
  private Response withFiles( String action, String name, String path, HttpServletRequest request, FilesCall call ) {
    String client = client( request );
    String file = path == null ? "-" : safe( path );
    if ( !mayChangeConnections() ) {
      audit.info( "connection files {} refused: connection={} file={} by={} client={} reason=permission", action,
        name, file, user(), client );
      return answer( Response.Status.FORBIDDEN, "FORBIDDEN", "changing connections needs Manage Data Sources and "
        + "Create Content" );
    }
    try {
      Optional<java.nio.file.Path> folder = filesFolders.apply( name );
      if ( folder.isEmpty() ) {
        audit.info( "connection files {} refused: connection={} file={} by={} client={} reason=not-found", action,
          name, file, user(), client );
        return notFound( Response.Status.NOT_FOUND );
      }
      return call.run( new ConnectionFiles( folder.get() ) );
    } catch ( ConnectionFiles.Refused e ) {
      audit.info( "connection files {} refused: connection={} file={} by={} client={} reason={}", action, name, file,
        user(), client, e.code() );
      return answer( Response.Status.fromStatusCode( e.status() ), e.code(), e.getMessage() );
    } catch ( ConnectorException e ) {
      audit.info( "connection files {} refused: connection={} file={} by={} client={} reason={}", action, name, file,
        user(), client, e.reason() );
      return answer( Response.Status.CONFLICT, e.reason().name(), e.getMessage() );
    } catch ( IOException | RuntimeException e ) {
      audit.info( "connection files {} failed: connection={} file={} by={} client={} error={}", action, name, file,
        user(), client, e.getClass().getSimpleName() );
      return answer( Response.Status.INTERNAL_SERVER_ERROR, "FAILED", "the files folder could not be changed" );
    }
  }

  private boolean mayChangeConnections() {
    return allowed.test( ConnectorsResource.MANAGE_DATA_SOURCES ) && allowed.test( RepositoryCreateAction.NAME );
  }

  private String user() {
    IPentahoSession s = session.get();
    return s == null ? "unknown" : s.getName();
  }

  /** A file name as asked for, for the audit line: control characters out, at most 200 characters. */
  private static String safe( String path ) {
    String p = path.replaceAll( "\\p{Cntrl}", "_" );
    return p.length() > 200 ? p.substring( 0, 200 ) + "..." : p;
  }

  private static Response ok( Object body ) throws IOException {
    return Response.ok( JSON.writeValueAsString( body ), APPLICATION_JSON ).cacheControl( noStore() ).build();
  }

  /**
   * The files folder of the connection named {@code name}, as the signed-in user reads it: empty when the user has no
   * such connection; refused (409) when its connector has no {@code files} capability or its settings name no folder.
   */
  static Optional<java.nio.file.Path> serverFilesFolder( String name ) {
    IPentahoSession s = PentahoSessionHolder.getSession();
    IDatasourceMgmtService service = s == null ? null : PentahoSystem.get( IDatasourceMgmtService.class, s );
    if ( service == null || name == null || name.isBlank() ) {
      return Optional.empty();
    }
    IDatabaseConnection connection;
    try {
      connection = service.getDatasourceByName( name );
    } catch ( Exception e ) {
      return Optional.empty();
    }
    if ( connection == null ) {
      return Optional.empty();
    }
    IDatabaseDialectService dialects = PentahoSystem.get( IDatabaseDialectService.class, s );
    Object dialect = dialects == null ? null : dialects.getDialect( connection );
    Optional<ConnectorRegistry.Connector> connector = dialect instanceof IConnectorDialect d
      ? Connectors.registry().flatMap( r -> r.connector( d.connectorId() ) ) : Optional.empty();
    if ( connector.isEmpty() || !connector.get().descriptor().can( ConnectorDescriptor.Capability.FILES ) ) {
      throw new ConnectionFiles.Refused( 409, "NO_FILES", "this connection's connector doesn't take uploaded files" );
    }
    Optional<java.nio.file.Path> folder;
    try {
      folder = connector.get().filesFolder( ( (IConnectorDialect) dialect ).settings( connection ) );
    } catch ( java.sql.SQLException e ) {
      throw new ConnectionFiles.Refused( 409, "FILES_FOLDER", "the connection's files folder can't be used: "
        + e.getMessage() );
    }
    if ( folder.isEmpty() ) {
      throw new ConnectionFiles.Refused( 409, "NO_FILES_FOLDER", "this connection has no files folder; set one in its "
        + "settings first" );
    }
    return folder;
  }

  private static long maxUploadFromSettings() {
    String v = PentahoSystem.getSystemSetting( MAX_UPLOAD_SETTING, Long.toString( DEFAULT_MAX_UPLOAD_MB ) );
    long mb;
    try {
      mb = Long.parseLong( v.trim() );
    } catch ( RuntimeException e ) {
      mb = DEFAULT_MAX_UPLOAD_MB;
    }
    return Math.max( 1, mb ) * 1024 * 1024;
  }

  /** Not found, and refused for want of Use Shared Connections, look the same apart from the status. */
  private static Response notFound( Response.Status status ) {
    return answer( status, "NOT_FOUND", "there is no such connection that you can use here" );
  }

  /** The client's address, for the audit line. */
  static String client( HttpServletRequest request ) {
    String a = request == null ? null : request.getRemoteAddr();
    return a == null ? "unknown" : a.replaceAll( "[^0-9A-Za-z.:\\-\\[\\]%]", "_" );
  }

  private static String text( JsonNode req, String field ) {
    JsonNode n = req == null ? null : req.get( field );
    return n != null && n.isTextual() && !n.asText().isBlank() ? n.asText() : null;
  }

  private static Response answer( Response.Status status, String code, String message ) {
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

  @SuppressWarnings( "removal" )
  private static boolean policyAllows( String action ) {
    IAuthorizationPolicy policy = PentahoSystem.get( IAuthorizationPolicy.class );
    return policy != null && policy.isAllowed( action );
  }
}
