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
package org.pentaho.platform.security.sso;

import jakarta.servlet.Filter;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletRequest;
import jakarta.servlet.ServletResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Predicate;

/**
 * Runs before Spring's redirect to the identity provider ({@code /oauth2/authorization/<id>}). When the
 * provider is unknown, or its discovery document cannot be read (the provider is down or unreachable),
 * the browser goes back to the sign-in page with a message naming the provider
 * ({@code /Login?sso_error=unavailable&idp=<id>}) instead of an error page, and the password form
 * stays available.
 * <p>
 * The provider's details are cached after the first sign-in, so that alone does not notice a later
 * outage: the filter also asks for the discovery document ({@code <issuer>/.well-known/openid-configuration},
 * 2 s timeout) and remembers the answer for 30 s, so a busy sign-in page does not hammer the provider.
 */
public class SsoStartFilter implements Filter {

  static final String START = "/oauth2/authorization/";

  static final Duration REMEMBER = Duration.ofSeconds( 30 );
  static final Duration TIMEOUT = Duration.ofSeconds( 2 );

  private final SsoSettings settings;
  private final ClientRegistrationRepository registrations;
  private final Predicate<String> issuerAnswers;
  private final Clock clock;
  private final Map<String, Instant> upUntil = new ConcurrentHashMap<>();

  public SsoStartFilter( SsoSettings settings, ClientRegistrationRepository registrations ) {
    this( settings, registrations, SsoStartFilter::discoveryAnswers, Clock.systemUTC() );
  }

  SsoStartFilter( SsoSettings settings, ClientRegistrationRepository registrations, Predicate<String> issuerAnswers,
                  Clock clock ) {
    this.settings = settings;
    this.registrations = registrations;
    this.issuerAnswers = issuerAnswers;
    this.clock = clock;
  }

  /** True when the provider is configured, its details can be read, and it answers now. */
  boolean available( String id ) {
    SsoSettings.Registration r = settings.registration( id );
    if ( r == null || registrations.findByRegistrationId( id ) == null ) {
      return false;
    }
    Instant now = clock.instant();
    // by issuer: a provider whose issuer is changed in the settings is asked again
    Instant until = upUntil.get( r.issuerUri );
    if ( until != null && now.isBefore( until ) ) {
      return true;
    }
    if ( issuerAnswers.test( r.issuerUri ) ) {
      upUntil.put( r.issuerUri, now.plus( REMEMBER ) );
      return true;
    }
    upUntil.remove( r.issuerUri );
    return false;
  }

  static boolean discoveryAnswers( String issuer ) {
    String url = issuer.endsWith( "/" ) ? issuer + ".well-known/openid-configuration" : issuer + "/.well-known/openid-configuration";
    try {
      HttpClient client = HttpClient.newBuilder().connectTimeout( TIMEOUT ).followRedirects( HttpClient.Redirect.NORMAL ).build();
      HttpResponse<Void> response = client.send( HttpRequest.newBuilder( URI.create( url ) ).timeout( TIMEOUT ).GET().build(),
        HttpResponse.BodyHandlers.discarding() );
      return response.statusCode() == 200;
    } catch ( IOException e ) {
      return false;
    } catch ( InterruptedException e ) {
      Thread.currentThread().interrupt();
      return false;
    } catch ( RuntimeException e ) {
      return false;
    }
  }

  @Override
  public void doFilter( ServletRequest req, ServletResponse res, FilterChain chain ) throws IOException, ServletException {
    HttpServletRequest request = (HttpServletRequest) req;
    String path = request.getServletPath() + ( request.getPathInfo() == null ? "" : request.getPathInfo() );
    if ( path.startsWith( START ) ) {
      String id = path.substring( START.length() );
      if ( !available( id ) ) {
        ( (HttpServletResponse) res ).sendRedirect( request.getContextPath() + "/Login?sso_error=unavailable&idp="
          + URLEncoder.encode( id, StandardCharsets.UTF_8 ) );
        return;
      }
    }
    chain.doFilter( req, res );
  }
}
