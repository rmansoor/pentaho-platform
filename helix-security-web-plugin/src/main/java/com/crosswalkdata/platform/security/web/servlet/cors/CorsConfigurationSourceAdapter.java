/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.platform.security.web.servlet.cors;

import jakarta.servlet.http.HttpServletRequest;
import com.crosswalkdata.platform.security.web.model.cors.CorsRequestSetConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * Adapts a Helix {@link com.crosswalkdata.platform.security.web.model.cors.CorsConfiguration} to Spring's
 * {@link CorsConfigurationSource}, so it can drive {@link org.springframework.web.filter.CorsFilter}.
 * <p>
 * Clean-room replacement for
 * {@code com.hitachivantara.security.web.impl.model.spring.CorsConfigurationSourceAdapter}.
 */
public class CorsConfigurationSourceAdapter implements CorsConfigurationSource {

  private final com.crosswalkdata.platform.security.web.model.cors.CorsConfiguration configuration;

  public CorsConfigurationSourceAdapter(
    com.crosswalkdata.platform.security.web.model.cors.CorsConfiguration configuration ) {
    this.configuration = configuration;
  }

  /** An empty configuration: a cross-origin request that reaches it is rejected. */
  private static final org.springframework.web.cors.CorsConfiguration DENY =
    new org.springframework.web.cors.CorsConfiguration();

  @Override
  public org.springframework.web.cors.CorsConfiguration getCorsConfiguration( HttpServletRequest request ) {
    if ( configuration == null || !configuration.isEnabled() ) {
      // CORS disabled entirely — no processing, request passes through untouched
      return null;
    }
    CorsRequestSetConfiguration effective = configuration.getRequestConfiguration( request );
    if ( effective == null ) {
      // CORS is enabled but nothing allows CORS for this endpoint — deny any cross-origin request
      return DENY;
    }
    return toSpring( effective );
  }

  static org.springframework.web.cors.CorsConfiguration toSpring( CorsRequestSetConfiguration in ) {
    org.springframework.web.cors.CorsConfiguration out = new org.springframework.web.cors.CorsConfiguration();

    out.setAllowedOrigins( toList( in.getAllowedOrigins() ) );

    List<String> methods = toList( in.getAllowedMethods() );
    out.setAllowedMethods( methods == null || methods.isEmpty() ? null : methods );

    List<String> headers = toList( in.getAllowedHeaders() );
    // no explicit allow-list -> reflect whatever the client asks for
    out.setAllowedHeaders( headers == null || headers.isEmpty() ? List.of( "*" ) : headers );

    List<String> exposed = toList( in.getExposedHeaders() );
    if ( exposed != null && !exposed.isEmpty() ) {
      out.setExposedHeaders( exposed );
    }

    out.setAllowCredentials( in.getAllowCredentials() );
    out.setMaxAge( in.getMaxAge() );
    return out;
  }

  private static List<String> toList( Set<String> set ) {
    return set == null ? null : new ArrayList<>( set );
  }
}
