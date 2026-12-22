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

import jakarta.servlet.Filter;
import jakarta.servlet.FilterChain;
import jakarta.servlet.FilterConfig;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletOutputStream;
import jakarta.servlet.ServletRequest;
import jakarta.servlet.ServletResponse;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpServletResponseWrapper;

import java.io.IOException;
import java.io.PrintWriter;
import java.util.Locale;

/**
 * CWBA-725: says which pages may show this server's pages in a frame. Every response gets
 * {@code Content-Security-Policy: frame-ancestors 'self'} and, for older browsers, {@code X-Frame-Options: SAMEORIGIN}.
 * <p>
 * A page that sends its own {@code frame-ancestors} policy (the Studio Dashboards view, which also allows the listed
 * embed hosts) keeps it, and then neither default header is sent, so a response never carries two frame policies. The
 * defaults are added at the last moment before the response can be committed: when the body is first asked for, on
 * an error or redirect, on a flush, or after the request. A page must therefore send its own policy before it writes.
 * <p>
 * Init parameter {@code frame-ancestors}: the sources allowed by default (default {@code 'self'}). With anything other
 * than {@code 'self'}, no X-Frame-Options is sent, since it cannot name other sites.
 */
public class FrameAncestorsFilter implements Filter {

  public static final String CSP = "Content-Security-Policy";
  public static final String XFO = "X-Frame-Options";
  static final String SELF = "'self'";

  private String ancestors = SELF;

  @Override
  public void init( FilterConfig config ) {
    String value = config == null ? null : config.getInitParameter( "frame-ancestors" );
    if ( value != null ) {
      // one directive's sources only: no other directives, no header splitting
      value = value.replaceAll( "[;,\\r\\n]", " " ).trim().replaceAll( "\\s+", " " );
      if ( !value.isEmpty() ) {
        ancestors = value;
      }
    }
  }

  @Override
  public void doFilter( ServletRequest request, ServletResponse response, FilterChain chain )
    throws IOException, ServletException {
    if ( !( response instanceof HttpServletResponse ) ) {
      chain.doFilter( request, response );
      return;
    }
    FramePolicyResponse wrapped = new FramePolicyResponse( (HttpServletResponse) response, ancestors );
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

  static boolean isFramePolicy( String name, String value ) {
    return name != null && CSP.equalsIgnoreCase( name ) && value != null
      && value.toLowerCase( Locale.ROOT ).contains( "frame-ancestors" );
  }

  /** Public, so that plugins which add their header through reflection (Studio Dashboards) can call it. */
  public static class FramePolicyResponse extends HttpServletResponseWrapper {
    private final String ancestors;
    private boolean ownPolicy;
    private boolean applied;

    public FramePolicyResponse( HttpServletResponse response, String ancestors ) {
      super( response );
      this.ancestors = ancestors;
    }

    /** Adds the default headers once, unless the page sent its own frame policy or the response is committed. */
    void applyDefaults() {
      if ( applied ) {
        return;
      }
      applied = true;
      HttpServletResponse r = (HttpServletResponse) getResponse();
      if ( ownPolicy || r.isCommitted() ) {
        return;
      }
      r.addHeader( CSP, "frame-ancestors " + ancestors );
      if ( SELF.equals( ancestors ) ) {
        r.setHeader( XFO, "SAMEORIGIN" );
      }
    }

    private void noteHeader( String name, String value ) {
      if ( isFramePolicy( name, value ) ) {
        ownPolicy = true;
      }
    }

    @Override
    public void setHeader( String name, String value ) {
      noteHeader( name, value );
      super.setHeader( name, value );
    }

    @Override
    public void addHeader( String name, String value ) {
      noteHeader( name, value );
      super.addHeader( name, value );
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
      ownPolicy = false;
    }
  }
}
