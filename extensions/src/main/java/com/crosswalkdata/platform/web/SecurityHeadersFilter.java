/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.platform.web;

import jakarta.servlet.Filter;
import jakarta.servlet.FilterChain;
import jakarta.servlet.FilterConfig;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletOutputStream;
import jakarta.servlet.ServletRequest;
import jakarta.servlet.ServletResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpServletResponseWrapper;

import java.io.IOException;
import java.io.PrintWriter;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * CWBA-950: the standard hardening headers on the server's own responses.
 * <ul>
 *   <li>{@code X-Content-Type-Options: nosniff} and {@code Referrer-Policy: same-origin} on every response;</li>
 *   <li>{@code Strict-Transport-Security} only when the request came over HTTPS ({@link HttpServletRequest#isSecure()};
 *   behind a TLS proxy, Tomcat's RemoteIpValve must pass the scheme on);</li>
 *   <li>{@code Cache-Control: no-store} (and {@code Pragma: no-cache}) on the sign-in page, the sign-in and sign-out
 *   requests, and on JSON or XML answers of the REST APIs ({@code /api/...}, {@code /plugin/<id>/api/...}). Static
 *   files, images, plugin resources and report output keep their own caching.</li>
 * </ul>
 * A header the page set itself is kept: the defaults are added only where the response has none, at the last moment
 * before it can be committed (when the body is first asked for, on an error or redirect, on a flush, or after the
 * request), as {@code FrameAncestorsFilter} does for the frame policy. This filter sends no X-Frame-Options and no
 * Content-Security-Policy: those stay with {@code FrameAncestorsFilter} (CWBA-725).
 * <p>
 * Init parameters: {@code hsts-max-age} (seconds, default one year; 0 sends none) and {@code hsts-include-subdomains}
 * ({@code true} to add includeSubDomains; default off, so other sites on the domain are not affected).
 */
public class SecurityHeadersFilter implements Filter {

  public static final String NOSNIFF = "X-Content-Type-Options";
  public static final String REFERRER = "Referrer-Policy";
  public static final String HSTS = "Strict-Transport-Security";
  public static final String CACHE_CONTROL = "Cache-Control";
  public static final String PRAGMA = "Pragma";

  static final long ONE_YEAR = 31536000L;

  /** The sign-in page, the sign-in POST and the sign-out. */
  private static final Set<String> SIGN_IN_PATHS = Set.of( "/Login", "/j_spring_security_check", "/Logout" );
  private static final Pattern API_PATH = Pattern.compile( "^/(api|plugin/[^/]+/api)/.*" );

  private long hstsMaxAge = ONE_YEAR;
  private boolean hstsIncludeSubdomains;

  @Override
  public void init( FilterConfig config ) {
    if ( config == null ) {
      return;
    }
    String maxAge = config.getInitParameter( "hsts-max-age" );
    if ( maxAge != null && !maxAge.isBlank() ) {
      try {
        hstsMaxAge = Math.max( 0L, Long.parseLong( maxAge.trim() ) );
      } catch ( NumberFormatException e ) {
        hstsMaxAge = ONE_YEAR;
      }
    }
    hstsIncludeSubdomains = Boolean.parseBoolean( config.getInitParameter( "hsts-include-subdomains" ) );
  }

  @Override
  public void doFilter( ServletRequest request, ServletResponse response, FilterChain chain )
    throws IOException, ServletException {
    if ( !( request instanceof HttpServletRequest ) || !( response instanceof HttpServletResponse ) ) {
      chain.doFilter( request, response );
      return;
    }
    HttpServletRequest req = (HttpServletRequest) request;
    HeadersResponse wrapped = new HeadersResponse( (HttpServletResponse) response, kind( req ), hsts( req ) );
    try {
      chain.doFilter( request, wrapped );
    } finally {
      wrapped.applyDefaults();
    }
  }

  @Override
  public void destroy() {
    // nothing to release
  }

  /** Which caching rule the request falls under. */
  enum Kind { SIGN_IN, API, OTHER }

  static Kind kind( HttpServletRequest req ) {
    String path = path( req );
    if ( SIGN_IN_PATHS.contains( path ) ) {
      return Kind.SIGN_IN;
    }
    return API_PATH.matcher( path ).matches() ? Kind.API : Kind.OTHER;
  }

  /** The request path inside the web app, without the context path. */
  static String path( HttpServletRequest req ) {
    String uri = req.getRequestURI() == null ? "" : req.getRequestURI();
    String context = req.getContextPath() == null ? "" : req.getContextPath();
    String path = uri.startsWith( context ) ? uri.substring( context.length() ) : uri;
    int semi = path.indexOf( ';' );
    return semi < 0 ? path : path.substring( 0, semi );
  }

  /** The HSTS value for this request, or null when it didn't come over HTTPS. */
  String hsts( HttpServletRequest req ) {
    if ( !req.isSecure() || hstsMaxAge <= 0 ) {
      return null;
    }
    return "max-age=" + hstsMaxAge + ( hstsIncludeSubdomains ? "; includeSubDomains" : "" );
  }

  /** JSON or XML: what the APIs answer with data in it. */
  static boolean isData( String contentType ) {
    if ( contentType == null ) {
      return false;
    }
    String type = contentType.toLowerCase( Locale.ROOT );
    int semi = type.indexOf( ';' );
    type = ( semi < 0 ? type : type.substring( 0, semi ) ).trim();
    return type.equals( "application/json" ) || type.endsWith( "+json" )
      || type.equals( "application/xml" ) || type.equals( "text/xml" ) || type.endsWith( "+xml" );
  }

  /** Public, like FrameAncestorsFilter's wrapper, for code that needs to reach the response underneath. */
  public static class HeadersResponse extends HttpServletResponseWrapper {
    private final Kind kind;
    private final String hsts;
    private boolean applied;

    HeadersResponse( HttpServletResponse response, Kind kind, String hsts ) {
      super( response );
      this.kind = kind;
      this.hsts = hsts;
    }

    /** Adds each default the response doesn't have yet, once, unless the response is already committed. */
    void applyDefaults() {
      if ( applied ) {
        return;
      }
      applied = true;
      HttpServletResponse r = (HttpServletResponse) getResponse();
      if ( r.isCommitted() ) {
        return;
      }
      setIfAbsent( r, NOSNIFF, "nosniff" );
      setIfAbsent( r, REFERRER, "same-origin" );
      if ( hsts != null ) {
        setIfAbsent( r, HSTS, hsts );
      }
      boolean noStore = kind == Kind.SIGN_IN || ( kind == Kind.API && isData( r.getContentType() ) );
      if ( noStore && !r.containsHeader( CACHE_CONTROL ) ) {
        r.setHeader( CACHE_CONTROL, "no-store" );
        setIfAbsent( r, PRAGMA, "no-cache" );
      }
    }

    private static void setIfAbsent( HttpServletResponse r, String name, String value ) {
      if ( !r.containsHeader( name ) ) {
        r.setHeader( name, value );
      }
    }

    @Override
    public ServletOutputStream getOutputStream() throws IOException {
      applyDefaults();
      return super.getOutputStream();
    }

    @Override
    public PrintWriter getWriter() throws IOException {
      applyDefaults();
      return super.getWriter();
    }

    @Override
    public void flushBuffer() throws IOException {
      applyDefaults();
      super.flushBuffer();
    }

    @Override
    public void sendError( int sc ) throws IOException {
      applyDefaults();
      super.sendError( sc );
    }

    @Override
    public void sendError( int sc, String msg ) throws IOException {
      applyDefaults();
      super.sendError( sc, msg );
    }

    @Override
    public void sendRedirect( String location ) throws IOException {
      applyDefaults();
      super.sendRedirect( location );
    }

    @Override
    public void reset() {
      // reset() also clears the headers: start over
      super.reset();
      applied = false;
    }
  }
}
