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
import jakarta.servlet.http.HttpServletResponseWrapper;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository;
import org.springframework.web.util.UriComponentsBuilder;

import java.io.IOException;
import java.util.Map;

/**
 * RP-initiated logout (OpenID Connect RP-Initiated Logout 1.0). Runs in the authentication slot,
 * before the platform's {@code logoutFilter}. On {@code /Logout} by a user who signed in through
 * OIDC (see {@link HelixOidcLoginFilter}) it lets the platform sign out as usual (Pentaho session,
 * security context), then turns the platform's redirect into a redirect to the identity provider's
 * {@code end_session_endpoint}, which comes back to the platform's own target. Without this the next
 * visit signs straight back in.
 * <p>
 * Password sign-ins, and identity providers without an end-session endpoint, sign out as before.
 */
public class OidcLogoutRedirectFilter implements Filter {

  private final ClientRegistrationRepository registrations;

  public OidcLogoutRedirectFilter( ClientRegistrationRepository registrations ) {
    this.registrations = registrations;
  }

  @Override
  public void doFilter( ServletRequest req, ServletResponse res, FilterChain chain )
    throws IOException, ServletException {
    HttpServletRequest request = (HttpServletRequest) req;
    String path = request.getServletPath() + ( request.getPathInfo() == null ? "" : request.getPathInfo() );
    Authentication auth = SecurityContextHolder.getContext().getAuthentication();
    Map<?, ?> details = auth != null && auth.getDetails() instanceof Map<?, ?> m ? m : null;
    Object registrationId = details == null ? null : details.get( HelixOidcLoginFilter.DETAIL_REGISTRATION );
    Object idToken = details == null ? null : details.get( HelixOidcLoginFilter.DETAIL_ID_TOKEN );
    if ( !"/Logout".equals( path ) || registrationId == null || idToken == null ) {
      chain.doFilter( req, res );
      return;
    }
    ClientRegistration registration = registrations.findByRegistrationId( registrationId.toString() );
    Object endSession = registration == null ? null
      : registration.getProviderDetails().getConfigurationMetadata().get( "end_session_endpoint" );
    if ( endSession == null ) {
      chain.doFilter( req, res );
      return;
    }
    String base = UriComponentsBuilder.fromUriString( request.getRequestURL().toString() )
      .replacePath( request.getContextPath() ).replaceQuery( null ).build().toUriString();

    chain.doFilter( req, new HttpServletResponseWrapper( (HttpServletResponse) res ) {
      @Override
      public void sendRedirect( String location ) throws IOException {
        String back = location.startsWith( "http" ) ? location
          : location.startsWith( request.getContextPath() ) ? base + location.substring( request.getContextPath().length() )
          : base + ( location.startsWith( "/" ) ? location : "/" + location );
        super.sendRedirect( UriComponentsBuilder.fromUriString( endSession.toString() )
          .queryParam( "id_token_hint", idToken )
          .queryParam( "client_id", registration.getClientId() )
          .queryParam( "post_logout_redirect_uri", back )
          .encode().build().toUriString() );
      }
    } );
  }
}
