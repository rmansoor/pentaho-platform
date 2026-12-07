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

import org.junit.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.security.oauth2.core.AuthorizationGrantType;

import java.util.Properties;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;

public class SsoStartFilterTest {

  private static final ClientRegistration KC = ClientRegistration.withRegistrationId( "kc" )
    .clientId( "helix" ).authorizationGrantType( AuthorizationGrantType.AUTHORIZATION_CODE )
    .redirectUri( "{baseUrl}/login/oauth2/code/{registrationId}" )
    .authorizationUri( "https://idp.example/auth" ).tokenUri( "https://idp.example/token" ).build();

  private static SsoSettings settings() {
    Properties p = new Properties();
    p.setProperty( "sso.registrations", "kc" );
    p.setProperty( "sso.registration.kc.issuer-uri", "https://idp.example/kc" );
    p.setProperty( "sso.registration.kc.client-id", "helix" );
    return new SsoSettings( p, n -> null );
  }

  private static MockHttpServletResponse start( String id, boolean idpUp ) throws Exception {
    MockHttpServletRequest request = new MockHttpServletRequest( "GET", "/pentaho/oauth2/authorization/" + id );
    request.setContextPath( "/pentaho" );
    request.setServletPath( "/oauth2/authorization/" + id );
    MockHttpServletResponse response = new MockHttpServletResponse();
    MockFilterChain chain = new MockFilterChain();
    new SsoStartFilter( settings(), r -> "kc".equals( r ) ? KC : null, issuer -> idpUp, java.time.Clock.systemUTC() )
      .doFilter( request, response, chain );
    if ( chain.getRequest() != null ) {
      response.setHeader( "X-Passed", "yes" );
    }
    return response;
  }

  @Test
  public void anAvailableProviderGoesOnToTheRedirect() throws Exception {
    MockHttpServletResponse response = start( "kc", true );
    assertNull( response.getRedirectedUrl() );
    assertNotNull( response.getHeader( "X-Passed" ) );
  }

  @Test
  public void aProviderThatIsDownSendsTheBrowserBackWithAMessage() throws Exception {
    assertEquals( "/pentaho/Login?sso_error=unavailable&idp=kc", start( "kc", false ).getRedirectedUrl() );
  }

  @Test
  public void anUnknownProviderIsTreatedAsUnavailable() throws Exception {
    assertEquals( "/pentaho/Login?sso_error=unavailable&idp=%3Cscript%3E", start( "<script>", true ).getRedirectedUrl() );
  }

  @Test
  public void aLaterOutageIsNoticedOnceTheRememberedAnswerExpires() {
    FederatedUserStoreTest.MutableClock clock = new FederatedUserStoreTest.MutableClock();
    boolean[] up = { true };
    int[] probes = { 0 };
    SsoStartFilter filter = new SsoStartFilter( settings(), r -> KC, issuer -> {
      probes[ 0 ]++;
      return up[ 0 ];
    }, clock );
    org.junit.Assert.assertTrue( filter.available( "kc" ) );
    up[ 0 ] = false;
    org.junit.Assert.assertTrue( "remembered for a while", filter.available( "kc" ) );
    org.junit.Assert.assertEquals( 1, probes[ 0 ] );
    clock.advance( SsoStartFilter.REMEMBER.plusSeconds( 1 ) );
    org.junit.Assert.assertFalse( filter.available( "kc" ) );
    org.junit.Assert.assertFalse( "a down provider is asked again each time", filter.available( "kc" ) );
    org.junit.Assert.assertEquals( 3, probes[ 0 ] );
  }

  @Test
  public void anUnreachableIssuerDoesNotAnswer() {
    org.junit.Assert.assertFalse( SsoStartFilter.discoveryAnswers( "http://127.0.0.1:9/realms/none" ) );
  }
}
