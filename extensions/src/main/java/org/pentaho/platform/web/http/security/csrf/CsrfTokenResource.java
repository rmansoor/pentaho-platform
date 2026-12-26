/* Copyright (c) 2026 CrossWalk Data. All rights reserved. */

package org.pentaho.platform.web.http.security.csrf;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.QueryParam;
import jakarta.ws.rs.core.Context;
import jakarta.ws.rs.core.HttpHeaders;
import jakarta.ws.rs.core.Response;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.security.web.csrf.CsrfTokenRepository;

import java.net.URI;

/**
 * The token endpoint of our CSRF layer, {@code GET /api/csrf/token?url=<absolute URL>}.
 * <p>
 * A client asks for a token for the request it is about to make. When protection is on and the URL is inside this
 * server and protected, the response is 200 with the headers {@value #TOKEN_HEADER}, {@value #HEADER_HEADER} and
 * {@value #PARAMETER_HEADER}, for the token of the session (created if needed). Otherwise the response is 204 without
 * a token. A missing or malformed URL gives 400. The endpoint needs no authentication.
 */
@Path( "/csrf/token" )
public class CsrfTokenResource {

  public static final String TOKEN_HEADER = "X-CSRF-TOKEN";
  public static final String HEADER_HEADER = "X-CSRF-HEADER";
  public static final String PARAMETER_HEADER = "X-CSRF-PARAM";

  private final AggregatedCsrfConfiguration configuration;
  private final CsrfTokenRepository tokenRepository = CsrfGateFilter.newTokenRepository();

  public CsrfTokenResource( AggregatedCsrfConfiguration configuration ) {
    this.configuration = configuration;
  }

  @GET
  public Response getToken( @QueryParam( "url" ) String url,
                            @Context HttpServletRequest request,
                            @Context HttpServletResponse response ) {

    if ( url == null || url.trim().isEmpty() ) {
      return Response.status( Response.Status.BAD_REQUEST ).header( HttpHeaders.CACHE_CONTROL, "no-store" ).build();
    }

    String path;
    try {
      path = getPathInsideWebApp( URI.create( url.trim() ), request );
    } catch ( IllegalArgumentException e ) {
      return Response.status( Response.Status.BAD_REQUEST ).header( HttpHeaders.CACHE_CONTROL, "no-store" ).build();
    }

    if ( path == null || !configuration.isProtectedPath( request, path ) ) {
      return Response.noContent().header( HttpHeaders.CACHE_CONTROL, "no-store" ).build();
    }

    CsrfToken token = tokenRepository.loadToken( request );
    if ( token == null ) {
      token = tokenRepository.generateToken( request );
      tokenRepository.saveToken( token, request, response );
    }

    return Response.ok()
      .header( HttpHeaders.CACHE_CONTROL, "no-store" )
      .header( HEADER_HEADER, token.getHeaderName() )
      .header( PARAMETER_HEADER, token.getParameterName() )
      .header( TOKEN_HEADER, token.getToken() )
      .build();
  }

  /**
   * Gets the path of the URL inside this web application, or {@code null} if the URL is not of this server.
   */
  private static String getPathInsideWebApp( URI uri, HttpServletRequest request ) {
    if ( !uri.isAbsolute() || uri.getHost() == null ) {
      throw new IllegalArgumentException( "The URL must be absolute." );
    }

    if ( !uri.getScheme().equalsIgnoreCase( request.getScheme() )
      || !uri.getHost().equalsIgnoreCase( request.getServerName() )
      || getPort( uri.getScheme(), uri.getPort() ) != getPort( request.getScheme(), request.getServerPort() ) ) {
      return null;
    }

    String path = uri.normalize().getRawPath();
    if ( path == null || path.isEmpty() ) {
      path = "/";
    }

    String contextPath = request.getContextPath() == null ? "" : request.getContextPath();
    if ( contextPath.isEmpty() ) {
      return path;
    }
    if ( path.equals( contextPath ) ) {
      return "/";
    }
    return path.startsWith( contextPath + "/" ) ? path.substring( contextPath.length() ) : null;
  }

  private static int getPort( String scheme, int port ) {
    if ( port > 0 ) {
      return port;
    }
    return "https".equalsIgnoreCase( scheme ) ? 443 : 80;
  }
}
