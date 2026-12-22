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
package org.pentaho.platform.security.sso;

import org.pentaho.platform.security.tokens.AccessToken;
import org.pentaho.platform.security.tokens.AccessTokenStore;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.DELETE;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.QueryParam;
import jakarta.ws.rs.core.CacheControl;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.pentaho.platform.api.engine.IAuthorizationPolicy;
import org.pentaho.platform.engine.core.system.PentahoSystem;
import org.pentaho.platform.engine.security.ScopedSignIn;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

/**
 * Personal access tokens: {@code /plugin/helix-sso/api/tokens}.
 * <ul>
 *   <li>{@code GET tokens}: the signed-in user's tokens, and the limits for new ones.</li>
 *   <li>{@code POST tokens} {@code {"name","days","scopes"}}: makes one; the answer carries the token, the only
 *   time it is shown. Refused when the request itself was signed in with a token. {@code scopes} is optional: without
 *   it the token may do whatever its user may; with {@code ["scheduler:run-now"]} it may only run schedules now and
 *   list the user's own schedules (CWBA-614).</li>
 *   <li>{@code DELETE tokens/{id}}: revokes one of your own tokens (administrators: anyone's).</li>
 *   <li>{@code GET tokens/all[?user=]}: every token, administrators only.</li>
 * </ul>
 * Values are never returned after creation; only ids, names and times.
 */
@Path( "/helix-sso/api/tokens" )
public class AccessTokensResource {

  private static final ObjectMapper JSON = new ObjectMapper();
  private static final Log logger = LogFactory.getLog( AccessTokensResource.class );

  /** The scopes a person may give a token, in the order the console offers them. */
  static final List<String> SCOPES = List.of( ScopedSignIn.SCHEDULER_RUN_NOW );

  private final AccessTokenStore tokens;
  private final SsoSettings settings;
  private final Supplier<Authentication> current;
  private final BooleanSupplier isAdministrator;
  private FederatedUserStore users;

  public AccessTokensResource( AccessTokenStore tokens, SsoSettings settings ) {
    this( tokens, settings, () -> SecurityContextHolder.getContext().getAuthentication(), () -> {
      IAuthorizationPolicy policy = PentahoSystem.get( IAuthorizationPolicy.class );
      return policy != null && policy.isAllowed( FederatedUsersResource.ADMINISTER_SECURITY );
    } );
  }

  /** Federated users' tokens are bound to their identity provider account. */
  public void setFederatedUsers( FederatedUserStore users ) {
    this.users = users;
  }

  AccessTokensResource( AccessTokenStore tokens, SsoSettings settings, Supplier<Authentication> current,
                        BooleanSupplier isAdministrator ) {
    this.tokens = tokens;
    this.settings = settings;
    this.current = current;
    this.isAdministrator = isAdministrator;
  }

  @GET
  @Produces( MediaType.APPLICATION_JSON )
  public Response mine() throws Exception {
    String user = user();
    if ( user == null ) {
      return Response.status( Response.Status.UNAUTHORIZED ).build();
    }
    if ( !settings.tokensEnabled() ) {
      return Response.status( Response.Status.NOT_FOUND ).build();
    }
    Map<String, Object> body = new LinkedHashMap<>();
    body.put( "defaultDays", settings.tokenDefaultDays() );
    body.put( "maxDays", settings.tokenMaxDays() );
    body.put( "maxPerUser", settings.tokenMaxPerUser() );
    body.put( "scopes", SCOPES );
    body.put( "tokens", rows( tokens.tokensOf( user ), false ) );
    return json( Response.ok(), body );
  }

  @POST
  @Consumes( MediaType.APPLICATION_JSON )
  @Produces( MediaType.APPLICATION_JSON )
  public Response create( InputStream body ) throws Exception {
    // Read the raw body: the platform's JSON provider will not bind a JSON object to a String.
    return create( read( body ) );
  }

  private static String read( InputStream body ) throws IOException {
    if ( body == null ) {
      return "";
    }
    byte[] bytes = body.readNBytes( 8192 );
    return new String( bytes, StandardCharsets.UTF_8 );
  }

  Response create( String request ) throws Exception {
    String user = user();
    if ( user == null ) {
      return Response.status( Response.Status.UNAUTHORIZED ).build();
    }
    if ( !settings.tokensEnabled() ) {
      return Response.status( Response.Status.NOT_FOUND ).build();
    }
    if ( AccessTokenAuthenticationProvider.signedInWithToken( current.get() )
      || BearerTokenAuthenticator.signedInWithBearer( current.get() ) ) {
      return problem( Response.Status.FORBIDDEN, "Sign in with your password or single sign-on to make access tokens." );
    }
    JsonNode in;
    try {
      in = JSON.readTree( request == null ? "" : request );
    } catch ( Exception e ) {
      return problem( Response.Status.BAD_REQUEST, "Send {\"name\":\"...\",\"days\":90} (got " + ( request == null ? 0 : request.length() ) + " characters)." );
    }
    String name = in == null || in.path( "name" ).isMissingNode() ? "" : in.path( "name" ).asText( "" ).strip();
    int days = in == null || !in.path( "days" ).canConvertToInt() ? settings.tokenDefaultDays() : in.path( "days" ).asInt();
    if ( name.isEmpty() || name.length() > 64 ) {
      return problem( Response.Status.BAD_REQUEST, "Give the token a name of 1 to 64 characters." );
    }
    List<String> scopes = new ArrayList<>();
    JsonNode asked = in == null ? null : in.get( "scopes" );
    if ( asked != null && !asked.isNull() ) {
      if ( !asked.isArray() ) {
        return problem( Response.Status.BAD_REQUEST, "Send scopes as a list, for example [\"" + ScopedSignIn.SCHEDULER_RUN_NOW + "\"]." );
      }
      for ( JsonNode scope : asked ) {
        if ( !scope.isTextual() || !SCOPES.contains( scope.asText() ) ) {
          return problem( Response.Status.BAD_REQUEST, "A token's scope can be: " + String.join( ", ", SCOPES ) + "." );
        }
        if ( !scopes.contains( scope.asText() ) ) {
          scopes.add( scope.asText() );
        }
      }
    }
    if ( days < 1 || days > settings.tokenMaxDays() ) {
      return problem( Response.Status.BAD_REQUEST, "A token can last 1 to " + settings.tokenMaxDays() + " days." );
    }
    if ( tokens.tokensOf( user ).size() >= settings.tokenMaxPerUser() ) {
      return problem( Response.Status.CONFLICT, "You already have " + settings.tokenMaxPerUser()
        + " access tokens. Revoke one first." );
    }
    AccessTokenStore.Created created = tokens.create( user, name, Duration.ofDays( days ), bindingOf( users, user ),
      scopes );
    Map<String, Object> body = row( created.token, false );
    body.put( "token", created.secret );
    return json( Response.status( Response.Status.CREATED ), body );
  }

  @DELETE
  @Path( "{id}" )
  public Response revoke( @PathParam( "id" ) String id ) throws Exception {
    String user = user();
    if ( user == null ) {
      return Response.status( Response.Status.UNAUTHORIZED ).build();
    }
    AccessToken t = tokens.get( id );
    // Someone else's token answers like a missing one, so ids cannot be probed.
    if ( t == null || !( t.getUser().equals( user ) || isAdministrator.getAsBoolean() ) ) {
      return Response.status( Response.Status.NOT_FOUND ).build();
    }
    tokens.revoke( id );
    return Response.noContent().build();
  }

  @GET
  @Path( "all" )
  @Produces( MediaType.APPLICATION_JSON )
  public Response all( @QueryParam( "user" ) String user ) throws Exception {
    if ( !isAdministrator.getAsBoolean() ) {
      return Response.status( Response.Status.FORBIDDEN ).build();
    }
    List<AccessToken> list = user == null || user.isEmpty() ? tokens.all() : tokens.tokensOf( user );
    return json( Response.ok(), Map.of( "tokens", rows( list, true ) ) );
  }

  static String bindingOf( FederatedUserStore users, String user ) {
    FederatedUserStore.Binding b = users == null ? null : users.binding( user );
    return b == null ? null : b.idp + "|" + b.sub;
  }

  private String user() {
    Authentication auth = current.get();
    if ( auth == null || !auth.isAuthenticated() || auth instanceof AnonymousAuthenticationToken ) {
      return null;
    }
    return auth.getName();
  }

  private static List<Map<String, Object>> rows( List<AccessToken> list, boolean withUser ) {
    List<Map<String, Object>> out = new ArrayList<>();
    for ( AccessToken t : list ) {
      out.add( row( t, withUser ) );
    }
    return out;
  }

  private static Map<String, Object> row( AccessToken t, boolean withUser ) {
    Map<String, Object> row = new LinkedHashMap<>();
    row.put( "id", t.getId() );
    if ( withUser ) {
      row.put( "user", t.getUser() );
    }
    row.put( "name", t.getName() );
    row.put( "created", t.getCreated() == null ? null : t.getCreated().toString() );
    row.put( "expires", t.getExpires() == null ? null : t.getExpires().toString() );
    row.put( "lastUsed", t.getLastUsed() == null ? null : t.getLastUsed().toString() );
    row.put( "scopes", t.getScopes() );
    return row;
  }

  private static Response problem( Response.Status status, String message ) throws Exception {
    // The plugin servlet turns error statuses into the server's error page, so the reason is logged too.
    logger.info( "Access token request refused (" + status.getStatusCode() + "): " + message );
    return json( Response.status( status ), Map.of( "message", message ) );
  }

  private static Response json( Response.ResponseBuilder builder, Object body ) throws Exception {
    CacheControl noStore = new CacheControl();
    noStore.setNoStore( true );
    return builder.entity( JSON.writeValueAsString( body ) ).type( MediaType.APPLICATION_JSON ).cacheControl( noStore ).build();
  }
}
