/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.platform.security.web.servlet.cors;

import jakarta.servlet.Filter;
import jakarta.servlet.FilterChain;
import jakarta.servlet.FilterConfig;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletRequest;
import jakarta.servlet.ServletResponse;
import com.crosswalkdata.platform.security.web.model.cors.CorsConfiguration;
import org.springframework.web.filter.CorsFilter;

import java.io.IOException;

/**
 * Handles CORS pre-flight ({@code OPTIONS}) and actual cross-origin requests according to the
 * aggregated {@link CorsConfiguration}. A disallowed origin, method, or header yields {@code 403};
 * an allowed request is annotated with the {@code Access-Control-*} headers and passed on.
 * <p>
 * Wraps Spring's {@link CorsFilter} with a {@link CorsConfigurationSourceAdapter}. Clean-room
 * replacement for {@code com.hitachivantara.security.web.impl.service.cors.servlet.CorsProtocolFilter}.
 * Runs after the CSRF gate in {@code filterChainProxy}.
 */
public class CorsProtocolFilter implements Filter {

  private final CorsFilter innerFilter;

  public CorsProtocolFilter( CorsConfiguration configuration ) {
    this.innerFilter = new CorsFilter( new CorsConfigurationSourceAdapter( configuration ) );
  }

  @Override
  public void init( FilterConfig filterConfig ) throws ServletException {
    innerFilter.init( filterConfig );
  }

  @Override
  public void doFilter( ServletRequest request, ServletResponse response, FilterChain chain )
    throws IOException, ServletException {
    innerFilter.doFilter( request, response, chain );
  }

  @Override
  public void destroy() {
    innerFilter.destroy();
  }
}
