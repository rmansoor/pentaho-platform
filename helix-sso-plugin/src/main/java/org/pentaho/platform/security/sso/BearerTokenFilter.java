/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package org.pentaho.platform.security.sso;

import jakarta.servlet.Filter;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletRequest;
import jakarta.servlet.ServletResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.springframework.security.authentication.AuthenticationEventPublisher;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;

import java.io.IOException;

/**
 * {@code Authorization: Bearer <JWT>} on the REST API ({@code /api/**} and {@code /plugin/**}), for
 * services that hold identity provider credentials (CWBA-294). Runs in the platform's authentication
 * slot, before Basic authentication. Other requests pass through untouched.
 * <ul>
 *   <li>A valid token signs the request in through {@link BearerTokenAuthenticator}; the success is
 *   raised through the platform's event publisher, so the Pentaho session gets the user and roles as
 *   with Basic authentication.</li>
 *   <li>Stateless: the sign-in lasts for this request only. The platform keeps both Spring's security
 *   context and its own Pentaho session in the HTTP session, so the session this request creates is
 *   invalidated afterwards: a session cookie never carries a bearer sign-in, and services calling
 *   often leave no sessions behind.</li>
 *   <li>A request that brings any existing HTTP session (a session cookie, signed in or not) as well as
 *   a bearer token answers {@code 400} and changes nothing: bearer clients are machines and need no
 *   session, and a browser's session is never touched.</li>
 *   <li>An invalid token answers {@code 401} with {@code WWW-Authenticate: Bearer error="invalid_token"};
 *   the reason is logged (never the token).</li>
 * </ul>
 */
public class BearerTokenFilter implements Filter {

  private static final Log logger = LogFactory.getLog( BearerTokenFilter.class );

  private final BearerTokenAuthenticator authenticator;
  private final AuthenticationEventPublisher events;

  public BearerTokenFilter( BearerTokenAuthenticator authenticator, AuthenticationEventPublisher events ) {
    this.authenticator = authenticator;
    this.events = events;
  }

  @Override
  public void doFilter( ServletRequest req, ServletResponse res, FilterChain chain ) throws IOException, ServletException {
    HttpServletRequest request = (HttpServletRequest) req;
    String token = bearer( request );
    if ( token == null || !onApi( request ) || !authenticator.enabled() ) {
      chain.doFilter( req, res );
      return;
    }
    if ( bringsSession( request ) ) {
      logger.warn( "Bearer token refused on " + request.getMethod() + " " + path( request ) + " from "
        + request.getRemoteAddr() + ": the request also brings a session cookie; send one or the other" );
      ( (HttpServletResponse) res ).sendError( HttpServletResponse.SC_BAD_REQUEST );
      return;
    }
    Authentication auth;
    try {
      auth = authenticator.authenticate( token );
    } catch ( AuthenticationException e ) {
      logger.warn( "Bearer token refused on " + request.getMethod() + " " + path( request ) + " from "
        + request.getRemoteAddr() + ": " + e.getMessage() );
      HttpServletResponse response = (HttpServletResponse) res;
      // CWBA-1020: a refused access token names no one (the token is not a name); CWBA-1389: but one refused only for
      // its groups passed every other check, so it names its user and provider (never the groups)
      BearerTokenAuthenticator.NoMappedGroup noRole = e instanceof BearerTokenAuthenticator.NoMappedGroup n ? n : null;
      com.crosswalkdata.platform.util.AuditTrail.record( com.crosswalkdata.platform.api.audit.AuditEvent
        .of( com.crosswalkdata.platform.api.audit.AuditEvent.SIGN_IN ).outcome( com.crosswalkdata.platform.api.audit.AuditEvent.Outcome.REFUSED )
        .actor( noRole != null ? noRole.userName : com.crosswalkdata.platform.api.audit.AuditEvent.UNKNOWN_USER )
        .clientIp( request.getRemoteAddr() )
        .detail( noRole != null ? "access token refused: no mapped group (provider " + noRole.registrationId + ")"
          : "access token refused" ) );
      response.setHeader( "WWW-Authenticate", "Bearer error=\"invalid_token\"" );
      response.sendError( HttpServletResponse.SC_UNAUTHORIZED );
      return;
    }
    if ( events != null ) {
      events.publishAuthenticationSuccess( auth );
    }
    SecurityContext context = SecurityContextHolder.createEmptyContext();
    context.setAuthentication( auth );
    SecurityContextHolder.setContext( context );
    try {
      chain.doFilter( req, res );
    } finally {
      // Stateless: nothing of this sign-in outlives the request.
      SecurityContextHolder.clearContext();
      forget( request );
    }
  }

  static final String CONTEXT = HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY;

  /**
   * True when the client sent a cookie for a live session. Not {@code getSession(false)}: the platform's
   * Pentaho session filter, earlier in the chain, makes a session for every request.
   */
  static boolean bringsSession( HttpServletRequest request ) {
    return request.getRequestedSessionId() != null && request.isRequestedSessionIdValid();
  }

  /** The request came without a live session, so any session now is this request's: invalidate it. */
  private static void forget( HttpServletRequest request ) {
    HttpSession now = request.getSession( false );
    if ( now == null ) {
      return;
    }
    try {
      now.invalidate();
    } catch ( IllegalStateException alreadyInvalid ) {
      // nothing left to forget
    }
  }

  static String bearer( HttpServletRequest request ) {
    String header = request.getHeader( "Authorization" );
    if ( header == null || header.length() <= 7 || !header.regionMatches( true, 0, "Bearer ", 0, 7 ) ) {
      return null;
    }
    String token = header.substring( 7 ).trim();
    return token.isEmpty() ? null : token;
  }

  private static boolean onApi( HttpServletRequest request ) {
    String path = path( request );
    return path.startsWith( "/api/" ) || path.startsWith( "/plugin/" );
  }

  private static String path( HttpServletRequest request ) {
    return request.getServletPath() + ( request.getPathInfo() == null ? "" : request.getPathInfo() );
  }
}
