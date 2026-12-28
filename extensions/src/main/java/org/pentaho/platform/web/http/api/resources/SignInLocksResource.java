/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package org.pentaho.platform.web.http.api.resources;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.ws.rs.DELETE;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.QueryParam;
import jakarta.ws.rs.core.Context;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import org.pentaho.platform.api.audit.AuditEvent;
import org.pentaho.platform.api.engine.IAuthorizationPolicy;
import org.pentaho.platform.api.engine.IPentahoSession;
import org.pentaho.platform.engine.core.audit.AuditTrail;
import org.pentaho.platform.engine.core.system.PentahoSessionHolder;
import org.pentaho.platform.engine.core.system.PentahoSystem;
import org.pentaho.platform.engine.security.SignInGuard;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * CWBA-1105: locked password sign-ins for administrators who may administer security. Lists the accounts and
 * addresses locked after failed sign-ins and when each lock ends, and unlocks one. Each unlock is recorded in the audit
 * trail with who did it. Restarting the server still clears every lock.
 */
@Path( "/sign-in-locks" )
public class SignInLocksResource {

  static final String ADMINISTER_SECURITY = "org.pentaho.security.administerSecurity";
  static final int MAX_LISTED = 500;

  private static final ObjectMapper JSON = new ObjectMapper();

  @Context
  HttpServletRequest request;

  /** The server's sign-in guard; protected for tests. */
  protected SignInGuard guard() {
    return PentahoSystem.get( SignInGuard.class );
  }

  protected boolean mayAdministerSecurity() {
    IAuthorizationPolicy policy = PentahoSystem.get( IAuthorizationPolicy.class );
    return policy != null && policy.isAllowed( ADMINISTER_SECURITY );
  }

  protected String caller() {
    IPentahoSession session = PentahoSessionHolder.getSession();
    return session == null ? null : session.getName();
  }

  /**
   * {"accounts": [{"name", "until"}], "addresses": [{"address", "until"}]}: what is locked now, at most
   * {@value #MAX_LISTED} of each. Names are as the guard keeps them: trimmed and lower case. {@code until} is an
   * ISO-8601 instant.
   */
  @GET
  @Produces( MediaType.APPLICATION_JSON )
  public Response list() throws JsonProcessingException {
    if ( !mayAdministerSecurity() ) {
      return Response.status( Response.Status.FORBIDDEN ).build();
    }
    SignInGuard guard = guard();
    List<Map<String, String>> accounts = new ArrayList<>();
    List<Map<String, String>> addresses = new ArrayList<>();
    if ( guard != null ) {
      for ( Map.Entry<String, Instant> e : guard.locks().entrySet() ) {
        String key = e.getKey();
        if ( key.startsWith( SignInGuard.ACCOUNT ) && accounts.size() < MAX_LISTED ) {
          accounts.add( lock( "name", key.substring( SignInGuard.ACCOUNT.length() ), e.getValue() ) );
        } else if ( key.startsWith( SignInGuard.ADDRESS ) && addresses.size() < MAX_LISTED ) {
          addresses.add( lock( "address", key.substring( SignInGuard.ADDRESS.length() ), e.getValue() ) );
        }
      }
    }
    Map<String, Object> body = new LinkedHashMap<>();
    body.put( "accounts", accounts );
    body.put( "addresses", addresses );
    return Response.ok( JSON.writeValueAsString( body ), MediaType.APPLICATION_JSON ).build();
  }

  /** Unlocks an account's password sign-in: clears its lock and its count. 204, or 404 when it isn't locked. */
  @DELETE
  @Path( "/accounts" )
  public Response unlockAccount( @QueryParam( "name" ) String name ) {
    if ( !mayAdministerSecurity() ) {
      return Response.status( Response.Status.FORBIDDEN ).build();
    }
    if ( name == null || name.isBlank() ) {
      return Response.status( Response.Status.BAD_REQUEST ).build();
    }
    return unlock( SignInGuard.accountKey( name ), "account " + name.trim() );
  }

  /** Unlocks sign-ins from an address. 204, or 404 when it isn't locked. */
  @DELETE
  @Path( "/addresses" )
  public Response unlockAddress( @QueryParam( "address" ) String address ) {
    if ( !mayAdministerSecurity() ) {
      return Response.status( Response.Status.FORBIDDEN ).build();
    }
    if ( address == null || address.isBlank() ) {
      return Response.status( Response.Status.BAD_REQUEST ).build();
    }
    return unlock( SignInGuard.addressKey( address.trim() ), "address " + address.trim() );
  }

  private Response unlock( String key, String target ) {
    if ( !mayAdministerSecurity() ) {
      return Response.status( Response.Status.FORBIDDEN ).build();
    }
    SignInGuard guard = guard();
    if ( guard == null || !guard.clear( key ) ) {
      return Response.status( Response.Status.NOT_FOUND ).build();
    }
    AuditTrail.record( AuditEvent.of( AuditEvent.SECURITY ).actor( caller() )
      .target( "sign-in lock: " + target ).detail( "unlocked" )
      .clientIp( request == null ? null : request.getRemoteAddr() ) );
    return Response.noContent().build();
  }

  private static Map<String, String> lock( String what, String value, Instant until ) {
    Map<String, String> m = new LinkedHashMap<>();
    m.put( what, value );
    m.put( "until", until.toString() );
    return m;
  }
}
