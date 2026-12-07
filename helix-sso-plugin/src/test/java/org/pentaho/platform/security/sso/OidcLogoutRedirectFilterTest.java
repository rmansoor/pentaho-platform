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

import jakarta.servlet.FilterChain;
import jakarta.servlet.http.HttpServletResponse;
import org.junit.After;
import org.junit.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.security.oauth2.core.AuthorizationGrantType;

import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class OidcLogoutRedirectFilterTest {

  private static final ClientRegistration KC = ClientRegistration.withRegistrationId( "kc" )
    .clientId( "helix-server" )
    .authorizationGrantType( AuthorizationGrantType.AUTHORIZATION_CODE )
    .redirectUri( "{baseUrl}/login/oauth2/code/{registrationId}" )
    .authorizationUri( "https://idp.example/auth" )
    .tokenUri( "https://idp.example/token" )
    .providerConfigurationMetadata( Map.of( "end_session_endpoint", "https://idp.example/logout" ) )
    .build();

  /** Stands in for the platform's logoutFilter: redirects to /index.jsp. */
  private static final FilterChain PLATFORM_LOGOUT =
    ( req, res ) -> ( (HttpServletResponse) res ).sendRedirect( "/pentaho/index.jsp" );

  @After
  public void clear() {
    SecurityContextHolder.clearContext();
  }

  private static MockHttpServletRequest request( String path ) {
    MockHttpServletRequest request = new MockHttpServletRequest( "GET", "/pentaho" + path );
    request.setScheme( "https" );
    request.setServerName( "bi.example" );
    request.setServerPort( 443 );
    request.setContextPath( "/pentaho" );
    request.setServletPath( path );
    return request;
  }

  private static void signIn( Map<String, String> details ) {
    UsernamePasswordAuthenticationToken auth = UsernamePasswordAuthenticationToken.authenticated( "alice", null, List.of() );
    auth.setDetails( details );
    SecurityContextHolder.getContext().setAuthentication( auth );
  }

  private String logout( String path ) throws Exception {
    MockHttpServletResponse response = new MockHttpServletResponse();
    new OidcLogoutRedirectFilter( id -> "kc".equals( id ) ? KC : null ).doFilter( request( path ), response, PLATFORM_LOGOUT );
    return response.getRedirectedUrl();
  }

  @Test
  public void oidcSignOutEndsTheIdentityProviderSession() throws Exception {
    signIn( Map.of( HelixOidcLoginFilter.DETAIL_REGISTRATION, "kc", HelixOidcLoginFilter.DETAIL_ID_TOKEN, "the.id.token" ) );
    String location = logout( "/Logout" );
    assertTrue( location, location.startsWith( "https://idp.example/logout?" ) );
    assertTrue( location, location.contains( "id_token_hint=the.id.token" ) );
    assertTrue( location, location.contains( "client_id=helix-server" ) );
    assertTrue( location, location.contains( "post_logout_redirect_uri=https://bi.example/pentaho/index.jsp" ) );
  }

  @Test
  public void passwordSignOutIsUnchanged() throws Exception {
    SecurityContextHolder.getContext().setAuthentication(
      UsernamePasswordAuthenticationToken.authenticated( "breakglass", null, List.of() ) );
    assertEquals( "/pentaho/index.jsp", logout( "/Logout" ) );
  }

  @Test
  public void otherPathsAreUntouched() throws Exception {
    signIn( Map.of( HelixOidcLoginFilter.DETAIL_REGISTRATION, "kc", HelixOidcLoginFilter.DETAIL_ID_TOKEN, "t" ) );
    assertEquals( "/pentaho/index.jsp", logout( "/Home" ) );
  }

  @Test
  public void providerWithoutEndSessionEndpointSignsOutLocally() throws Exception {
    signIn( Map.of( HelixOidcLoginFilter.DETAIL_REGISTRATION, "gone", HelixOidcLoginFilter.DETAIL_ID_TOKEN, "t" ) );
    assertEquals( "/pentaho/index.jsp", logout( "/Logout" ) );
  }
}
