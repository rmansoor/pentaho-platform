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

import jakarta.servlet.Filter;
import jakarta.servlet.FilterChain;
import jakarta.servlet.FilterConfig;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletRequest;
import jakarta.servlet.ServletResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.springframework.security.web.csrf.CsrfFilter;
import org.springframework.security.web.csrf.HttpSessionCsrfTokenRepository;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

/**
 * Protects state-changing requests from cross-site forgery (CWBA-746), in every filter chain, without a plugin.
 * <p>
 * A request must carry the session's CSRF token (header {@code X-CSRF-TOKEN}, or parameter {@code _csrf}) when all of
 * these hold:
 * <ul>
 *   <li>its method changes state: anything but GET, HEAD, OPTIONS and TRACE;</li>
 *   <li>it is authenticated by the browser's session cookie: it came with a session cookie and without an
 *   {@code Authorization} header (Basic, Bearer and other header authentication, as PDI, scripts and SOAP clients use,
 *   is not checked: a page on another site can't set that header);</li>
 *   <li>its path (without the context path) matches none of {@link #setExemptPaths exempt paths}.</li>
 * </ul>
 * A request without the token is refused with 403 and {@code X-CSRF-REJECTED: true}, which the console and the Studio
 * plugins answer by fetching a new token from {@code /api/csrf/token} and sending once more.
 * <p>
 * The token is the one Spring Security keeps in the HTTP session, so it is the same one the optional Helix Security
 * Web plugin's gate checks, and {@code /api/csrf/token} (this filter is on its chain) hands it out.
 * <p>
 * {@code csrf-enforce=false} in {@code system.properties} turns the check off. That is an escape hatch for one release,
 * for clients that can't send the token yet.
 */
public class CsrfProtectionFilter implements Filter {

  /** Set on this filter's own 403, as the plugin's gate does (CWBA-396). */
  public static final String REJECTED_HEADER = "X-CSRF-REJECTED";

  private static final Set<String> SAFE_METHODS = Set.of( "GET", "HEAD", "OPTIONS", "TRACE" );
  private static final Log logger = LogFactory.getLog( CsrfProtectionFilter.class );

  private final CsrfFilter inner;
  private volatile boolean enforce = true;
  private volatile List<Pattern> exemptPaths = Collections.emptyList();

  public CsrfProtectionFilter() {
    inner = new CsrfFilter( new HttpSessionCsrfTokenRepository() );
    // Its own name: Spring runs a filter once per request by name, and the plugin's gate wraps a CsrfFilter too.
    inner.setBeanName( CsrfProtectionFilter.class.getName() );
    inner.setRequireCsrfProtectionMatcher( this::requiresToken );
    inner.setAccessDeniedHandler( ( request, response, denied ) -> {
      if ( !response.isCommitted() ) {
        response.setHeader( REJECTED_HEADER, "true" );
        response.sendError( HttpServletResponse.SC_FORBIDDEN,
          "This request changes data and needs the page's security token. Reload the page and try again." );
      }
    } );
  }

  public boolean isEnforce() {
    return enforce;
  }

  public void setEnforce( boolean enforce ) {
    this.enforce = enforce;
    if ( !enforce ) {
      logger.warn( "CSRF protection is off (csrf-enforce=false): state-changing requests are not checked for a token" );
    }
  }

  /**
   * Regular expressions, separated by commas or white space, matched against the start of the path without the
   * context path, e.g. {@code ^/j_spring_security_check}. An invalid expression is logged and skipped.
   */
  public void setExemptPaths( String csv ) {
    List<Pattern> list = new ArrayList<>();
    if ( csv != null ) {
      for ( String s : csv.split( "[\\s,]+" ) ) {
        if ( s.isBlank() ) {
          continue;
        }
        try {
          list.add( Pattern.compile( s.trim() ) );
        } catch ( PatternSyntaxException e ) {
          logger.error( "csrf-exempt-paths: skipped an invalid expression: " + s.trim() );
        }
      }
    }
    exemptPaths = List.copyOf( list );
  }

  /** Whether the request must carry the token. */
  boolean requiresToken( HttpServletRequest request ) {
    if ( !enforce || SAFE_METHODS.contains( request.getMethod().toUpperCase( Locale.ROOT ) ) ) {
      return false;
    }
    String authorization = request.getHeader( "Authorization" );
    if ( authorization != null && !authorization.isBlank() ) {
      return false;
    }
    if ( request.getRequestedSessionId() == null || !request.isRequestedSessionIdFromCookie() ) {
      return false;
    }
    String path = path( request );
    for ( Pattern p : exemptPaths ) {
      if ( p.matcher( path ).lookingAt() ) {
        return false;
      }
    }
    return true;
  }

  static String path( HttpServletRequest request ) {
    String uri = request.getRequestURI() == null ? "" : request.getRequestURI();
    String context = request.getContextPath() == null ? "" : request.getContextPath();
    return uri.startsWith( context ) ? uri.substring( context.length() ) : uri;
  }

  @Override
  public void init( FilterConfig filterConfig ) throws ServletException {
    inner.init( filterConfig );
  }

  @Override
  public void doFilter( ServletRequest request, ServletResponse response, FilterChain chain )
    throws IOException, ServletException {
    if ( !( request instanceof HttpServletRequest ) ) {
      chain.doFilter( request, response );
      return;
    }
    // Always through Spring's filter, also when not enforcing, so /api/csrf/token can hand out the token.
    inner.doFilter( request, response, chain );
  }

  @Override
  public void destroy() {
    inner.destroy();
  }
}
