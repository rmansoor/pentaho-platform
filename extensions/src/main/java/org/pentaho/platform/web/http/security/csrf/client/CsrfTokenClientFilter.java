/* Copyright (c) 2026 CrossWalk Data. All rights reserved. */

package org.pentaho.platform.web.http.security.csrf.client;

import jakarta.annotation.Priority;
import jakarta.ws.rs.client.ClientRequestContext;
import jakarta.ws.rs.client.ClientRequestFilter;
import jakarta.ws.rs.core.Response;

import java.io.IOException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;

/**
 * A Jersey 3 client filter of our CSRF layer. For each request to the server, it asks the token endpoint
 * ({@code <server>/api/csrf/token?url=<request URL>}) for a token and, when one comes back, sends it in the request
 * header which the endpoint names in {@code X-CSRF-HEADER}. When no token comes back, the request is sent as is.
 * <p>
 * The token request is made with the client of the request, so it goes through the same filters. The session must be
 * the same for the token and for the request: register a {@link SessionCookieClientFilter} before this filter, and
 * pass it to the constructor.
 */
@Priority( CsrfTokenClientFilter.PRIORITY )
public class CsrfTokenClientFilter implements ClientRequestFilter {

  static final int PRIORITY = 4100;

  private static final String TOKEN_PATH = "/api/csrf/token";

  private final String serverUrl;
  private final SessionCookieClientFilter cookieFilter;

  /**
   * @param serverUrl    The base URL of the server web application, such as {@code http://localhost:8080/pentaho}.
   * @param cookieFilter The cookie filter registered on the same client; can be {@code null}.
   */
  public CsrfTokenClientFilter( String serverUrl, SessionCookieClientFilter cookieFilter ) {
    if ( serverUrl == null ) {
      throw new IllegalArgumentException( "serverUrl is required" );
    }
    this.serverUrl = serverUrl.endsWith( "/" ) ? serverUrl.substring( 0, serverUrl.length() - 1 ) : serverUrl;
    this.cookieFilter = cookieFilter;
  }

  @Override
  public void filter( ClientRequestContext requestContext ) throws IOException {
    String url = requestContext.getUri().toString();

    // Only requests to our server get a token, and the token requests themselves do not.
    if ( !url.startsWith( serverUrl + "/" ) || url.startsWith( serverUrl + TOKEN_PATH ) ) {
      return;
    }

    String header;
    String token;
    try ( Response response = requestContext.getClient()
      .target( serverUrl + TOKEN_PATH )
      .queryParam( "url", URLEncoder.encode( url, StandardCharsets.UTF_8 ) )
      .request()
      .get() ) {

      if ( response.getStatus() != 200 && response.getStatus() != 204 ) {
        return;
      }
      token = response.getHeaderString( "X-CSRF-TOKEN" );
      header = response.getHeaderString( "X-CSRF-HEADER" );
    } catch ( RuntimeException e ) {
      // No token could be had; let the server decide on the request.
      return;
    }

    if ( token == null || header == null ) {
      return;
    }

    requestContext.getHeaders().putSingle( header, token );

    // The token request may have started the session.
    if ( cookieFilter != null ) {
      cookieFilter.applyCookies( requestContext );
    }
  }
}
