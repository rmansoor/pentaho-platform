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
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.CacheControl;
import jakarta.ws.rs.core.Response;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.function.Predicate;
import java.util.function.Supplier;
import org.codehaus.enunciate.Facet;
import org.pentaho.helix.connector.spi.ConnectorException;
import org.pentaho.helix.plugins.connector.ConnectorDescriptor;
import org.pentaho.helix.plugins.connector.runtime.ConnectionResolver;
import org.pentaho.helix.plugins.connector.runtime.ConnectorRegistry;
import org.pentaho.platform.api.engine.IAuthorizationPolicy;
import org.pentaho.platform.api.engine.IPentahoSession;
import org.pentaho.platform.engine.core.system.PentahoSessionHolder;
import org.pentaho.platform.engine.core.system.PentahoSystem;
import org.pentaho.platform.plugin.services.connectors.Connectors;
import org.pentaho.platform.plugin.services.connectors.ServerConnectionResolver;
import org.pentaho.platform.security.policy.rolebased.actions.RepositoryCreateAction;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Gives the PDI designer a saved JDBC connection's details by its name (CWBA-624c). The designer is signed in to this
 * server's repository; its connection list is the repository's, and when a transformation opens a connection of a
 * connector's type, the designer asks here for its URL, user, password and other settings.
 *
 * <p>The connection is read as the signed-in user, exactly as Kettle inside the server reads it
 * ({@link ServerConnectionResolver}). That user must be able to read the connection and must have Create Content,
 * which designing pipelines needs. The answer is never cached by the client or a proxy. Each answer writes an audit
 * line with the user, connector, connection and result, never a value.
 *
 * <p>200 with {@code url} and {@code properties}; 404 when the user has no such connection of that connector (the
 * designer then uses the connection's own settings); 403 when this user may not have it; 409 when it can't be opened
 * as saved; 400 for a bad request.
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

  public ConnectorConnectionsResource() {
    this( PentahoSessionHolder::getSession, Connectors::registry, ServerConnectionResolver::new,
      ConnectorConnectionsResource::policyAllows );
  }

  ConnectorConnectionsResource( Supplier<IPentahoSession> session, Supplier<Optional<ConnectorRegistry>> registry,
                                Supplier<ConnectionResolver> resolver, Predicate<String> allowed ) {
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
  public Response resolve( String body ) {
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
      audit.info( "connector connection for the designer refused: connector={} connection={} by={} reason=permission",
        connector, name, user );
      return answer( Response.Status.FORBIDDEN, "FORBIDDEN",
        "you need the Create Content permission to use this server's connections in the PDI designer" );
    }
    final String id = connector;
    boolean jdbc = registry.get().flatMap( r -> r.connector( id ) )
      .map( c -> c.descriptor().kind() == ConnectorDescriptor.Kind.JDBC ).orElse( false );
    if ( !jdbc ) {
      return Response.status( Response.Status.NOT_FOUND ).build();
    }
    Optional<ConnectionResolver.Resolved> resolved;
    try {
      resolved = resolver.get().resolve( connector, name );
    } catch ( ConnectorException e ) {
      audit.info( "connector connection for the designer refused: connector={} connection={} by={} reason={}",
        connector, name, user, e.reason() );
      return e.reason() == ConnectorException.Reason.AUTH
        ? answer( Response.Status.FORBIDDEN, "FORBIDDEN", e.getMessage() )
        : answer( Response.Status.CONFLICT, e.reason().name(), e.getMessage() );
    }
    if ( resolved.isEmpty() ) {
      audit.info( "connector connection for the designer not found: connector={} connection={} by={}", connector, name,
        user );
      return Response.status( Response.Status.NOT_FOUND ).build();
    }
    audit.info( "connector connection given to the designer: connector={} connection={} by={}", connector, name, user );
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
