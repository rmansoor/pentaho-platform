

package org.pentaho.platform.web.http.security.cors;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsUtils;
import org.springframework.web.cors.DefaultCorsProcessor;
import org.springframework.web.filter.CorsFilter;

import java.io.IOException;

/**
 * Our CORS filter. It handles pre-flight and actual CORS requests with the configuration which
 * {@link AggregatedCorsConfiguration} resolves for each request.
 * <p>
 * When CORS is not allowed for a request, no CORS headers are added. Pre-flight requests are then rejected as Spring
 * does for a request from a not allowed origin; other requests continue down the filter chain.
 */
public class CorsRequestSetFilter extends CorsFilter {

  private final AggregatedCorsConfiguration configuration;

  public CorsRequestSetFilter( AggregatedCorsConfiguration configuration ) {
    super( configuration );
    this.configuration = configuration;
  }

  @Override
  protected void doFilterInternal( HttpServletRequest request, HttpServletResponse response, FilterChain chain )
    throws ServletException, IOException {

    if ( configuration.getCorsConfiguration( request ) == null ) {
      if ( CorsUtils.isPreFlightRequest( request ) ) {
        // An empty configuration allows nothing, so the default processor rejects the request.
        new DefaultCorsProcessor().processRequest( new CorsConfiguration(), request, response );
        return;
      }
      chain.doFilter( request, response );
      return;
    }

    super.doFilterInternal( request, response, chain );
  }
}
