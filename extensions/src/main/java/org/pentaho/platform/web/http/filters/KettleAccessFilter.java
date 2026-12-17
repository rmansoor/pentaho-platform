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

package org.pentaho.platform.web.http.filters;

import java.io.IOException;
import java.util.Set;

import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.pentaho.platform.api.engine.IAuthorizationPolicy;
import org.pentaho.platform.engine.core.system.PentahoSystem;
import org.pentaho.platform.security.policy.rolebased.actions.AdministerSecurityAction;
import org.pentaho.platform.web.servlet.matchers.WebBrowserSecFetchRequestMatcher;
import org.pentaho.platform.web.servlet.matchers.WebBrowserUserAgentRequestMatcher;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.util.matcher.OrRequestMatcher;
import org.springframework.security.web.util.matcher.RequestMatcher;

import jakarta.servlet.Filter;
import jakarta.servlet.FilterChain;
import jakarta.servlet.FilterConfig;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletRequest;
import jakarta.servlet.ServletResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/**
 * Guards the server's own Carte (/kettle/*), which can run any transformation or job: only users with Administer Security
 * get through, whichever of its servlets they call, and a web browser only gets its pages that show something. Carte
 * changes things on a GET too and knows no token, so another website could otherwise use an administrator's browser.
 * <p>
 * applicationContext-spring-security.xml has the same rules. This filter is mapped to the servlet itself, not to an
 * address, so it also holds when that file was customised, an address is spelled in another way or another servlet
 * forwards to Carte. It uses nothing from that file, and refuses when the permission can't be determined.
 */
public class KettleAccessFilter implements Filter {

  private static final Log logger = LogFactory.getLog( KettleAccessFilter.class );

  /** Carte's pages that change nothing, as it looks them up (one trailing "/" removed). */
  private static final Set<String> SHOWS =
    Set.of( "", "/status", "/transStatus", "/jobStatus", "/transImage", "/jobImage" );

  private static final RequestMatcher BROWSER =
    new OrRequestMatcher( new WebBrowserSecFetchRequestMatcher(), new WebBrowserUserAgentRequestMatcher() );

  @Override
  public void init( FilterConfig config ) {
    // nothing to set up
  }

  @Override
  public void destroy() {
    // nothing to release
  }

  @Override
  public void doFilter( ServletRequest request, ServletResponse response, FilterChain chain )
    throws IOException, ServletException {
    HttpServletRequest req = (HttpServletRequest) request;
    HttpServletResponse resp = (HttpServletResponse) response;

    if ( !isSignedIn() ) {
      resp.sendError( HttpServletResponse.SC_UNAUTHORIZED );
    } else if ( !isAdministrator() || ( !onlyShows( req ) && BROWSER.matches( req ) ) ) {
      resp.sendError( HttpServletResponse.SC_FORBIDDEN );
    } else {
      chain.doFilter( request, response );
    }
  }

  private static boolean isSignedIn() {
    Authentication who = SecurityContextHolder.getContext().getAuthentication();
    return who != null && who.isAuthenticated() && !( who instanceof AnonymousAuthenticationToken );
  }

  /** Reads the path as Carte does, so both always mean the same servlet. */
  private static boolean onlyShows( HttpServletRequest req ) {
    String path = req.getPathInfo() == null ? "" : req.getPathInfo();
    return SHOWS.contains( path.endsWith( "/" ) ? path.substring( 0, path.length() - 1 ) : path );
  }

  /** No policy, or one that fails, means no. */
  private static boolean isAdministrator() {
    try {
      IAuthorizationPolicy policy = PentahoSystem.get( IAuthorizationPolicy.class );
      return policy != null && policy.isAllowed( AdministerSecurityAction.NAME );
    } catch ( RuntimeException e ) {
      logger.error( "Couldn't check the permission for the server's own Carte; the request is refused", e );
      return false;
    }
  }
}
