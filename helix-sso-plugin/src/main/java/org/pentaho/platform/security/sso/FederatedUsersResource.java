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

import org.pentaho.platform.security.tokens.AccessTokenStore;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.ws.rs.DELETE;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.CacheControl;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.pentaho.platform.api.engine.IAuthorizationPolicy;
import org.pentaho.platform.engine.core.system.PentahoSessionHolder;
import org.pentaho.platform.engine.core.system.PentahoSystem;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BooleanSupplier;

/**
 * The users SSO has signed in, for the Users and Roles screen: {@code /plugin/helix-sso/api/users}.
 * Administrators only (Administer Security). Plugin resources carry the full {@code /<plugin>/api}
 * prefix in their path: the plugin's Jersey application is rooted at {@code /plugin}.
 * <ul>
 *   <li>{@code GET users}: {@code {"enabled":true,"users":[{"name","roles","idp","email","lastSignIn"}]}}</li>
 *   <li>{@code DELETE users/{name}}: forgets the user. They disappear from pickers and their schedules
 *   run without roles until they sign in again, and their access tokens are revoked; to keep them out,
 *   remove them at the identity provider.</li>
 * </ul>
 */
@Path( "/helix-sso/api/users" )
public class FederatedUsersResource {

  static final String ADMINISTER_SECURITY = "org.pentaho.security.administerSecurity";

  private static final Log logger = LogFactory.getLog( FederatedUsersResource.class );
  private static final ObjectMapper JSON = new ObjectMapper();

  private final FederatedUserStore store;
  private final BooleanSupplier isAdministrator;
  private AccessTokenStore tokens;

  public FederatedUsersResource( FederatedUserStore store ) {
    this( store, () -> {
      IAuthorizationPolicy policy = PentahoSystem.get( IAuthorizationPolicy.class );
      return policy != null && policy.isAllowed( ADMINISTER_SECURITY );
    } );
  }

  /** Removing a user also revokes their access tokens. */
  public void setAccessTokens( AccessTokenStore tokens ) {
    this.tokens = tokens;
  }

  FederatedUsersResource( FederatedUserStore store, BooleanSupplier isAdministrator ) {
    this.store = store;
    this.isAdministrator = isAdministrator;
  }

  @GET
  @Produces( MediaType.APPLICATION_JSON )
  public Response list() throws JsonProcessingException {
    if ( !isAdministrator.getAsBoolean() ) {
      return Response.status( Response.Status.FORBIDDEN ).build();
    }
    List<Map<String, Object>> users = new ArrayList<>();
    for ( FederatedUser user : store.users() ) {
      Map<String, Object> row = new LinkedHashMap<>();
      row.put( "name", user.getName() );
      row.put( "roles", user.getRoles() );
      row.put( "idp", user.getIdp() );
      row.put( "email", user.getEmail() );
      row.put( "lastSignIn", user.getLastSignIn() == null ? null : user.getLastSignIn().toString() );
      // Microsoft Entra ID: the account the name is bound to (null until its next sign-in for older users)
      row.put( "tenantId", user.getTid() );
      row.put( "objectId", user.getOid() );
      users.add( row );
    }
    Map<String, Object> body = new LinkedHashMap<>();
    body.put( "enabled", store.isEnabled() );
    body.put( "users", users );
    CacheControl noStore = new CacheControl();
    noStore.setNoStore( true );
    return Response.ok( JSON.writeValueAsString( body ), MediaType.APPLICATION_JSON ).cacheControl( noStore ).build();
  }

  @DELETE
  @Path( "{name}" )
  public Response remove( @PathParam( "name" ) String name ) throws Exception {
    if ( !isAdministrator.getAsBoolean() ) {
      return Response.status( Response.Status.FORBIDDEN ).build();
    }
    if ( !store.remove( name ) ) {
      return Response.status( Response.Status.NOT_FOUND ).build();
    }
    if ( tokens != null ) {
      tokens.revokeAllOf( name );
    }
    PlatformUserCache.evict( name );
    logger.info( "SSO user '" + name + "' removed by " + currentUser() );
    return Response.noContent().build();
  }

  private static String currentUser() {
    return PentahoSessionHolder.getSession() == null ? "unknown" : PentahoSessionHolder.getSession().getName();
  }
}
