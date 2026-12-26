/*! ******************************************************************************
 *
 * Pentaho
 *
 * Copyright (C) 2024 - 2026 by Pentaho Canada Inc. : http://www.pentaho.com
 *
 * Use of this software is governed by the Business Source License included
 * in the LICENSE.TXT file.
 *
 * Change Date: 2030-06-15
 ******************************************************************************/


package org.pentaho.platform.web.http.security;

import org.junit.Before;
import org.junit.Test;
import org.pentaho.platform.engine.security.SignInGuard;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.core.Authentication;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** CWBA-956: the filter checks the account as typed and the address Tomcat sees; no request header changes either. */
public class PreventBruteForceUsernamePasswordAuthenticationFilterTest {

  private static final String ADDRESS = "192.168.0.25";

  private SignInGuard guard;
  private AuthenticationManager manager;
  private Authentication signedIn;
  private PreventBruteForceUsernamePasswordAuthenticationFilter filter;

  @Before
  public void setUp() {
    guard = new SignInGuard();
    manager = mock( AuthenticationManager.class );
    signedIn = mock( Authentication.class );
    when( manager.authenticate( any() ) ).thenReturn( signedIn );
    filter = new PreventBruteForceUsernamePasswordAuthenticationFilter( guard );
    filter.setAuthenticationManager( manager );
  }

  private HttpServletRequest signIn( String name, String address, String forwardedFor ) {
    HttpServletRequest request = mock( HttpServletRequest.class );
    when( request.getMethod() ).thenReturn( "POST" );
    when( request.getParameter( "username" ) ).thenReturn( name );
    when( request.getParameter( "password" ) ).thenReturn( "secret" );
    when( request.getRemoteAddr() ).thenReturn( address );
    when( request.getHeader( "X-Forwarded-For" ) ).thenReturn( forwardedFor );
    return request;
  }

  private void fail( String key, int times ) {
    for ( int i = 0; i < times; i++ ) {
      guard.loginFailed( key );
    }
  }

  @Test
  public void notLockedSignsIn() {
    assertSame( signedIn, filter.attemptAuthentication( signIn( "kim", ADDRESS, null ),
      mock( HttpServletResponse.class ) ) );
  }

  @Test
  public void aLockedAddressIsRefusedWhateverHeaderIsSent() {
    fail( SignInGuard.addressKey( ADDRESS ), 20 );
    assertThrows( PreventBruteForceException.class, () -> filter.attemptAuthentication(
      signIn( "kim", ADDRESS, "198.51.100.9" ), mock( HttpServletResponse.class ) ) );
    verify( manager, never() ).authenticate( any() );
  }

  @Test
  public void aHeaderNamingALockedAddressDoesNotLockAnyoneElse() {
    fail( SignInGuard.addressKey( "198.51.100.9" ), 20 );
    assertSame( signedIn, filter.attemptAuthentication( signIn( "kim", ADDRESS, "198.51.100.9" ),
      mock( HttpServletResponse.class ) ) );
  }

  @Test
  public void aLockedAccountIsRefusedFromAnyAddress() {
    fail( SignInGuard.accountKey( "kim" ), 5 );
    assertThrows( PreventBruteForceException.class, () -> filter.attemptAuthentication(
      signIn( " KIM ", "203.0.113.50", null ), mock( HttpServletResponse.class ) ) );
  }

  @Test
  public void anotherAccountFromTheSameAddressIsNotAffectedByOneAccountsLock() {
    fail( SignInGuard.accountKey( "kim" ), 5 );
    assertSame( signedIn, filter.attemptAuthentication( signIn( "ana", ADDRESS, null ),
      mock( HttpServletResponse.class ) ) );
  }
}
