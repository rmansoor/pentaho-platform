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
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.CacheControl;
import jakarta.ws.rs.core.Context;
import jakarta.ws.rs.core.Response;
import java.time.Clock;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import org.codehaus.enunciate.Facet;
import org.pentaho.helix.connector.spi.ConnectorException;
import org.pentaho.helix.grants.GrantScope;
import org.pentaho.helix.grants.GrantSignatures;
import org.pentaho.helix.plugins.connector.runtime.ConnectionResolver;
import org.pentaho.helix.plugins.connector.runtime.NativeConnectionResolver;
import org.pentaho.platform.engine.security.SecurityHelper;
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

  public RunGrantsResource() {
    this( RunGrants.get(), ( owner, connector, name ) -> SecurityHelper.getInstance().runAsUser( owner,
      () -> new ServerConnectionResolver().outsideServer().resolve( connector, name ) ),
      ( owner, name, access ) -> SecurityHelper.getInstance().runAsUser( owner,
        () -> NativeServerConnections.resolve( name, access ) ), Clock.systemUTC() );
  }

  RunGrantsResource( RunGrants grants, AsOwner asOwner, Clock clock ) {
    this( grants, asOwner, ( owner, name, access ) -> Optional.empty(), clock );
  }

  RunGrantsResource( RunGrants grants, AsOwner asOwner, AsOwnerNative asOwnerNative, Clock clock ) {
    this.asOwnerNative = asOwnerNative;
    this.grants = grants;
    this.asOwner = asOwner;
    this.clock = clock;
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
