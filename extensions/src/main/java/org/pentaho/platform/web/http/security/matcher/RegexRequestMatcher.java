/* Copyright (c) 2026 CrossWalk Data. All rights reserved. */

package org.pentaho.platform.web.http.security.matcher;

import jakarta.servlet.http.HttpServletRequest;

import java.io.UnsupportedEncodingException;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.Collection;
import java.util.Collections;
import java.util.Deque;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * A request matcher which tests the path of the request inside the web application (the request URI without the
 * context path) against a regular expression, and optionally restricts the HTTP methods.
 * <p>
 * The expression must match from the start of the path (see {@link java.util.regex.Matcher#lookingAt()}); it need not
 * match the whole path. When no methods are given, any method matches. Methods are compared case-insensitively.
 */
public class RegexRequestMatcher implements HttpRequestMatcher {

  private final Pattern pattern;
  private final Set<String> methods;

  /**
   * @param pattern The path regular expression.
   * @param methods A space, comma or newline separated list of HTTP methods. Can be {@code null} or blank, to match
   *                any method.
   */
  public RegexRequestMatcher( String pattern, String methods ) {
    this( pattern, parseMethods( methods ), false );
  }

  public RegexRequestMatcher( String pattern, Collection<String> methods ) {
    this( pattern, methods, false );
  }

  public RegexRequestMatcher( String pattern, Collection<String> methods, boolean caseInsensitive ) {
    if ( pattern == null ) {
      throw new IllegalArgumentException( "pattern is required" );
    }
    this.pattern = Pattern.compile( pattern, caseInsensitive ? Pattern.CASE_INSENSITIVE : 0 );

    Set<String> set = new LinkedHashSet<>();
    if ( methods != null ) {
      for ( String method : methods ) {
        if ( method != null && !method.trim().isEmpty() ) {
          set.add( method.trim().toUpperCase( Locale.ROOT ) );
        }
      }
    }
    this.methods = Collections.unmodifiableSet( set );
  }

  public String getPattern() {
    return pattern.pattern();
  }

  /**
   * Gets the upper-cased HTTP methods; empty when any method matches.
   */
  public Set<String> getMethods() {
    return methods;
  }

  @Override
  public boolean test( HttpServletRequest request ) {
    if ( !methods.isEmpty() ) {
      String method = request.getMethod();
      if ( method == null || !methods.contains( method.toUpperCase( Locale.ROOT ) ) ) {
        return false;
      }
    }
    return pattern.matcher( getPath( request ) ).lookingAt();
  }

  /**
   * Gets the path the request is routed on: the servlet path plus the path info, which the container has already
   * decoded and normalized (no path parameters, no dot segments, no repeated slashes). Only when the request carries
   * neither (it was not dispatched to a servlet) is the raw request URI, minus the context path, normalized here the
   * same way.
   */
  static String getPath( HttpServletRequest request ) {
    String servletPath = request.getServletPath();
    String pathInfo = request.getPathInfo();
    boolean hasServletPath = servletPath != null && !servletPath.isEmpty();
    boolean hasPathInfo = pathInfo != null && !pathInfo.isEmpty();
    if ( hasServletPath || hasPathInfo ) {
      return ( hasServletPath ? servletPath : "" ) + ( hasPathInfo ? pathInfo : "" );
    }

    String uri = request.getRequestURI();
    if ( uri == null ) {
      return "";
    }
    String contextPath = request.getContextPath();
    if ( contextPath != null && !contextPath.isEmpty() && uri.startsWith( contextPath ) ) {
      uri = uri.substring( contextPath.length() );
    }
    return normalize( uri );
  }

  /**
   * Normalizes a raw request path the way a servlet container does before routing: removes path parameters
   * ({@code ;name=value}) from every segment, percent-decodes each segment (UTF-8), drops empty and {@code .}
   * segments and resolves {@code ..} segments. The result starts with {@code /} when the input did, and keeps a
   * trailing {@code /}.
   */
  public static String normalize( String rawPath ) {
    if ( rawPath.isEmpty() ) {
      return rawPath;
    }
    Deque<String> segments = new ArrayDeque<>();
    for ( String segment : rawPath.split( "/", -1 ) ) {
      int semicolon = segment.indexOf( ';' );
      if ( semicolon >= 0 ) {
        segment = segment.substring( 0, semicolon );
      }
      segment = decode( segment );
      if ( segment.isEmpty() || ".".equals( segment ) ) {
        continue;
      }
      if ( "..".equals( segment ) ) {
        segments.pollLast();
        continue;
      }
      segments.addLast( segment );
    }
    StringBuilder path = new StringBuilder();
    for ( String segment : segments ) {
      path.append( '/' ).append( segment );
    }
    if ( rawPath.endsWith( "/" ) || path.length() == 0 ) {
      path.append( '/' );
    }
    return path.toString();
  }

  private static String decode( String segment ) {
    if ( segment.indexOf( '%' ) < 0 ) {
      return segment;
    }
    try {
      // URLDecoder also turns '+' into ' ', which is right for queries but not for paths; keep '+' as is
      return URLDecoder.decode( segment.replace( "+", "%2B" ), StandardCharsets.UTF_8.name() );
    } catch ( IllegalArgumentException | UnsupportedEncodingException e ) {
      return segment;
    }
  }

  private static Collection<String> parseMethods( String methods ) {
    if ( methods == null || methods.trim().isEmpty() ) {
      return Collections.emptyList();
    }
    Set<String> result = new LinkedHashSet<>();
    for ( String method : methods.split( "[\\s,]+" ) ) {
      if ( !method.isEmpty() ) {
        result.add( method );
      }
    }
    return result;
  }

  @Override
  public String toString() {
    return "RegexRequestMatcher[pattern=" + pattern.pattern() + ", methods=" + methods + "]";
  }
}
