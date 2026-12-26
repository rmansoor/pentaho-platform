/* Copyright (c) 2026 CrossWalk Data. All rights reserved. */

package org.pentaho.platform.web.http.security.csrf;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import org.pentaho.platform.web.gwt.rpc.matcher.AbstractGwtRpcRequestMatcher;
import org.pentaho.platform.web.http.security.matcher.HttpRequestMatcher;
import org.pentaho.platform.web.http.security.matcher.OrRequestMatcher;
import org.pentaho.platform.web.http.security.matcher.RegexRequestMatcher;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Holds the global switch of our CSRF layer and all published request sets, and tells which requests are protected.
 */
public class AggregatedCsrfConfiguration {

  /**
   * The HTTP methods which are tried when only the URL of a request is known.
   */
  private static final List<String> PROBE_METHODS = List.of( "GET", "POST", "PUT", "DELETE", "PATCH", "HEAD" );

  private boolean enabled;
  private List<CsrfRequestSetConfiguration> requestSetConfigurations = Collections.emptyList();

  /**
   * Indicates whether CSRF protection is enabled for the server.
   */
  public boolean isEnabled() {
    return enabled;
  }

  public void setEnabled( boolean enabled ) {
    this.enabled = enabled;
  }

  public List<CsrfRequestSetConfiguration> getRequestSetConfigurations() {
    return requestSetConfigurations;
  }

  public void setRequestSetConfigurations( List<CsrfRequestSetConfiguration> requestSetConfigurations ) {
    this.requestSetConfigurations = requestSetConfigurations == null
      ? Collections.emptyList()
      : new ArrayList<>( requestSetConfigurations );
  }

  /**
   * Tells whether a request must carry a valid CSRF token: protection is on and an enabled request set matches it.
   */
  public boolean isProtected( HttpServletRequest request ) {
    if ( !enabled ) {
      return false;
    }
    for ( CsrfRequestSetConfiguration set : requestSetConfigurations ) {
      if ( set.isEnabled() && set.getRequestMatcher() != null && set.getRequestMatcher().test( request ) ) {
        return true;
      }
    }
    return false;
  }

  /**
   * Tells whether a request to the given path, with some HTTP method, would be protected. The body of the future
   * request is not known, so a GWT-RPC matcher is judged by its path and HTTP method only: every method of a
   * protected GWT-RPC service gets a token.
   *
   * @param request A request to this web application, whose context path is used.
   * @param path    The path inside the web application, starting with a slash.
   */
  public boolean isProtectedPath( HttpServletRequest request, String path ) {
    if ( !enabled ) {
      return false;
    }
    for ( CsrfRequestSetConfiguration set : requestSetConfigurations ) {
      if ( set.isEnabled() && set.getRequestMatcher() != null && probe( set.getRequestMatcher(), request, path ) ) {
        return true;
      }
    }
    return false;
  }

  private static boolean probe( HttpRequestMatcher matcher, HttpServletRequest request, String path ) {
    if ( matcher instanceof OrRequestMatcher ) {
      for ( HttpRequestMatcher child : ( (OrRequestMatcher) matcher ).getMatchers() ) {
        if ( probe( child, request, path ) ) {
          return true;
        }
      }
      return false;
    }

    if ( matcher instanceof AbstractGwtRpcRequestMatcher ) {
      AbstractGwtRpcRequestMatcher gwt = (AbstractGwtRpcRequestMatcher) matcher;
      matcher = new RegexRequestMatcher( gwt.getPattern(), gwt.getMethods() );
    }

    for ( String method : PROBE_METHODS ) {
      if ( matcher.test( new ProbeRequest( request, method, path ) ) ) {
        return true;
      }
    }
    return false;
  }

  private static class ProbeRequest extends HttpServletRequestWrapper {
    private final String method;
    private final String requestUri;
    private final String servletPath;

    ProbeRequest( HttpServletRequest request, String method, String path ) {
      super( request );
      this.method = method;
      String contextPath = request.getContextPath();
      this.requestUri = ( contextPath == null ? "" : contextPath ) + path;
      // The matchers read the servlet path; give them the probed path, normalized as the container would
      this.servletPath = RegexRequestMatcher.normalize( path );
    }

    @Override
    public String getMethod() {
      return method;
    }

    @Override
    public String getRequestURI() {
      return requestUri;
    }

    @Override
    public String getServletPath() {
      return servletPath;
    }

    @Override
    public String getPathInfo() {
      return null;
    }
  }
}
