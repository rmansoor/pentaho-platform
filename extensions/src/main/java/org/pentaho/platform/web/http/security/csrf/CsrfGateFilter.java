/* Copyright (c) 2026 CrossWalk Data. All rights reserved. */

package org.pentaho.platform.web.http.security.csrf;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpHeaders;
import org.springframework.security.web.access.AccessDeniedHandler;
import org.springframework.security.web.csrf.CsrfFilter;
import org.springframework.security.web.csrf.CsrfTokenRepository;
import org.springframework.security.web.csrf.CsrfTokenRequestAttributeHandler;
import org.springframework.security.web.csrf.HttpSessionCsrfTokenRepository;

import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

/**
 * The gate of our CSRF layer. A request which matches an enabled request set must carry the token of its session,
 * in the {@value #HEADER_NAME} header or, failing that, in the {@value #PARAMETER_NAME} request parameter (which
 * includes the parts of a multipart body, when the container parses them). Other requests pass untouched. When
 * protection is off, every request passes.
 * <p>
 * The check is done by Spring Security's {@link CsrfFilter}, which this filter configures and delegates to.
 * <p>
 * A refused request gets status 403 and a plain text body, {@value #REFUSAL_BODY}.
 */
public class CsrfGateFilter extends OncePerRequestFilter {

  public static final String HEADER_NAME = "X-CSRF-TOKEN";
  public static final String PARAMETER_NAME = "_csrf";
  public static final String REFUSAL_BODY = "Forbidden: a valid CSRF token is required.";

  private final CsrfFilter delegate;

  public CsrfGateFilter( AggregatedCsrfConfiguration configuration ) {
    delegate = new CsrfFilter( newTokenRepository() );

    delegate.setRequireCsrfProtectionMatcher( configuration::isProtected );

    // The token is sent as is; the default handler expects a masked token.
    delegate.setRequestHandler( new CsrfTokenRequestAttributeHandler() );

    delegate.setAccessDeniedHandler( getRefusalHandler() );
  }

  @Override
  protected void doFilterInternal( HttpServletRequest request, HttpServletResponse response, FilterChain chain )
    throws ServletException, IOException {
    delegate.doFilter( request, response, chain );
  }

  /**
   * Creates the session based token repository which the gate and the token endpoint share.
   */
  public static CsrfTokenRepository newTokenRepository() {
    HttpSessionCsrfTokenRepository repository = new HttpSessionCsrfTokenRepository();
    repository.setHeaderName( HEADER_NAME );
    repository.setParameterName( PARAMETER_NAME );
    return repository;
  }

  private static AccessDeniedHandler getRefusalHandler() {
    return ( request, response, exception ) -> {
      response.setStatus( HttpServletResponse.SC_FORBIDDEN );
      response.setHeader( HttpHeaders.CACHE_CONTROL, "no-store" );
      response.setContentType( "text/plain" );
      response.setCharacterEncoding( StandardCharsets.UTF_8.name() );
      response.getWriter().write( REFUSAL_BODY );
    };
  }
}
