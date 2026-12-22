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

package org.pentaho.platform.web.http.security;

import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.pentaho.platform.engine.security.ScopedSignIn;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import java.io.IOException;

/**
 * Placed after every sign-in filter: a sign-in with a scope (a Plugin Manager token, CWBA-565, or an access token made
 * for an external scheduler, CWBA-614) may only make the calls of its scope.
 * Anywhere else, however it got there (the same request or a session cookie from an earlier one), the security context
 * is cleared, the HTTP session ended and the request answered 403.
 */
public class ScopedSignInFilter extends OncePerRequestFilter {

  private static final Log logger = LogFactory.getLog( ScopedSignInFilter.class );

  @Override
  protected void doFilterInternal( HttpServletRequest request, HttpServletResponse response, FilterChain chain )
    throws ServletException, IOException {
    Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
    String scope = ScopedSignIn.scopeOf( authentication );
    String path = pathOf( request );
    if ( scope == null || ScopedSignIn.allows( scope, request.getMethod(), path ) ) {
      chain.doFilter( request, response );
      return;
    }
    logger.warn( "Refused " + authentication.getName() + " (signed in for " + scope + " only) on " + request.getMethod() + " " + path );
    SecurityContextHolder.clearContext();
    HttpSession session = request.getSession( false );
    if ( session != null ) {
      session.invalidate();
    }
    response.sendError( HttpServletResponse.SC_FORBIDDEN );
  }

  /** The request's path below the web application, as the container decoded it. */
  static String pathOf( HttpServletRequest request ) {
    String servlet = request.getServletPath();
    String info = request.getPathInfo();
    return ( servlet == null ? "" : servlet ) + ( info == null ? "" : info );
  }
}
