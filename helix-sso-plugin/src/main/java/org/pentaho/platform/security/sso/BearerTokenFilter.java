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
 *   <li>Stateless: the sign-in lasts for this request only. The platform's filters save the security
 *   context into the HTTP session when the response is committed, so afterwards a session this request
 *   created is invalidated, and a session the client brought gets its previous context back: a session
 *   cookie never carries a bearer sign-in, and services calling often leave no sessions behind.</li>
 *   <li>A request that brings a signed-in session as well as a bearer token answers {@code 400} and
 *   changes nothing: one identity per request, and a browser session is never touched.</li>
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
    if ( signedInSession( request ) ) {
      logger.warn( "Bearer token refused on " + request.getMethod() + " " + path( request ) + " from "
        + request.getRemoteAddr() + ": the request also brings a signed-in session; send one or the other" );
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
      response.setHeader( "WWW-Authenticate", "Bearer error=\"invalid_token\"" );
      response.sendError( HttpServletResponse.SC_UNAUTHORIZED );
      return;
    }
    if ( events != null ) {
      events.publishAuthenticationSuccess( auth );
    }
    HttpSession before = request.getSession( false );
    Object previous = before == null ? null : before.getAttribute( CONTEXT );
    SecurityContext context = SecurityContextHolder.createEmptyContext();
    context.setAuthentication( auth );
    SecurityContextHolder.setContext( context );
    try {
      chain.doFilter( req, res );
    } finally {
      // Stateless: nothing of this sign-in outlives the request.
      SecurityContextHolder.clearContext();
      forget( request, before, previous );
    }
  }

  static final String CONTEXT = HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY;

  private static boolean signedInSession( HttpServletRequest request ) {
    HttpSession session = request.getSession( false );
    Object stored = session == null ? null : session.getAttribute( CONTEXT );
    Authentication auth = stored instanceof SecurityContext c ? c.getAuthentication() : null;
    return auth != null && auth.isAuthenticated()
      && !( auth instanceof org.springframework.security.authentication.AnonymousAuthenticationToken );
  }

  private static void forget( HttpServletRequest request, HttpSession before, Object previous ) {
    HttpSession now = request.getSession( false );
    if ( now == null ) {
      return;
    }
    try {
      if ( before == null ) {
        now.invalidate();
      } else if ( previous == null ) {
        now.removeAttribute( CONTEXT );
      } else {
        now.setAttribute( CONTEXT, previous );
      }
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
