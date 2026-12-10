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

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.pentaho.platform.api.engine.IPentahoSession;
import org.pentaho.platform.engine.core.system.PentahoSessionHolder;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;

/**
 * Placed after every sign-in filter: refuses a request whose user is the reserved repository admin name (CWBA-183),
 * whichever way it signed in. {@link ReservedUserNameAuthenticationProvider} stops the {@code authenticationManager}'s
 * sign-ins; this catches those that don't go through it (SSO, bearer tokens, a trusted proxy's header). It clears the
 * security context, ends the HTTP session and answers 403.
 */
public class ReservedUserNameFilter extends OncePerRequestFilter {

  private static final Log logger = LogFactory.getLog( ReservedUserNameFilter.class );

  private final ReservedUserNames reserved;

  public ReservedUserNameFilter( ReservedUserNames reserved ) {
    this.reserved = reserved;
  }

  @Override
  protected void doFilterInternal( HttpServletRequest request, HttpServletResponse response, FilterChain chain )
    throws ServletException, IOException {
    Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
    IPentahoSession pentahoSession = PentahoSessionHolder.getSession();
    boolean refused = ( authentication != null && reserved.isReserved( authentication.getName() ) )
      || ( pentahoSession != null && pentahoSession.isAuthenticated() && reserved.isReserved( pentahoSession.getName() ) );
    if ( !refused ) {
      chain.doFilter( request, response );
      return;
    }
    logger.warn( "Refused a request signed in under the reserved repository admin user name" );
    SecurityContextHolder.clearContext();
    HttpSession httpSession = request.getSession( false );
    if ( httpSession != null ) {
      httpSession.invalidate();
    }
    response.sendError( HttpServletResponse.SC_FORBIDDEN );
  }
}
