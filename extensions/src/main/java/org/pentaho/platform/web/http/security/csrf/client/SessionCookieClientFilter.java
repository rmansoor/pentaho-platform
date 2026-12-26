/* Copyright (c) 2026 CrossWalk Data. All rights reserved. */

package org.pentaho.platform.web.http.security.csrf.client;

import jakarta.annotation.Priority;
import jakarta.ws.rs.client.ClientRequestContext;
import jakarta.ws.rs.client.ClientRequestFilter;
import jakarta.ws.rs.client.ClientResponseContext;
import jakarta.ws.rs.client.ClientResponseFilter;
import jakarta.ws.rs.core.HttpHeaders;
import jakarta.ws.rs.core.NewCookie;

import java.io.IOException;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

/**
 * A Jersey 3 client filter of our CSRF layer which keeps the cookies that the server sets, such as the session cookie,
 * and sends them on later requests, so that a token obtained in a session is valid for the requests which follow.
 * <p>
 * It is meant for a client which talks to a single server, so cookies are kept by name only, regardless of domain
 * and path. Register it before {@link CsrfTokenClientFilter}.
 */
@Priority( SessionCookieClientFilter.PRIORITY )
public class SessionCookieClientFilter implements ClientRequestFilter, ClientResponseFilter {

  static final int PRIORITY = 4000;

  private final Map<String, String> cookies = new ConcurrentHashMap<>();

  @Override
  public void filter( ClientRequestContext requestContext ) throws IOException {
    applyCookies( requestContext );
  }

  @Override
  public void filter( ClientRequestContext requestContext, ClientResponseContext responseContext )
    throws IOException {

    for ( NewCookie cookie : responseContext.getCookies().values() ) {
      if ( cookie.getMaxAge() == 0 || cookie.getValue() == null || cookie.getValue().isEmpty() ) {
        cookies.remove( cookie.getName() );
      } else {
        cookies.put( cookie.getName(), cookie.getValue() );
      }
    }
  }

  /**
   * Sets the {@code Cookie} header of a request to the cookies which are kept, replacing any previous value.
   * Does nothing when there are none.
   */
  void applyCookies( ClientRequestContext requestContext ) {
    if ( cookies.isEmpty() ) {
      return;
    }
    String header = cookies.entrySet().stream()
      .map( entry -> entry.getKey() + "=" + entry.getValue() )
      .collect( Collectors.joining( "; " ) );
    requestContext.getHeaders().putSingle( HttpHeaders.COOKIE, header );
  }

  /**
   * Gets the value of a kept cookie, or {@code null}.
   */
  public String getCookie( String name ) {
    return cookies.get( name );
  }
}
