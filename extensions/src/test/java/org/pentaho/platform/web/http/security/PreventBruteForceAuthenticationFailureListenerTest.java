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
import org.pentaho.platform.api.security.ILoginAttemptService;
import org.pentaho.platform.engine.security.SignInGuard;
import org.springframework.security.authentication.event.AuthenticationFailureBadCredentialsEvent;
import org.springframework.security.core.Authentication;
import org.springframework.security.web.authentication.WebAuthenticationDetails;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

/** CWBA-956: a failure counts against the account as typed and the address the server saw. */
public class PreventBruteForceAuthenticationFailureListenerTest {

  private ILoginAttemptService service;
  private AuthenticationFailureBadCredentialsEvent event;
  private Authentication authentication;

  @Before
  public void setUp() {
    service = mock( ILoginAttemptService.class );
    event = mock( AuthenticationFailureBadCredentialsEvent.class );
    authentication = mock( Authentication.class );
    when( event.getAuthentication() ).thenReturn( authentication );
    when( authentication.getName() ).thenReturn( "Kim" );
  }

  @Test
  public void countsTheAccountAndTheAddress() {
    WebAuthenticationDetails details = mock( WebAuthenticationDetails.class );
    when( details.getRemoteAddress() ).thenReturn( "192.168.0.25" );
    when( authentication.getDetails() ).thenReturn( details );

    new PreventBruteForceAuthenticationFailureListener( service ).onApplicationEvent( event );
    verify( service, times( 1 ) ).loginFailed( SignInGuard.accountKey( "kim" ) );
    verify( service, times( 1 ) ).loginFailed( SignInGuard.addressKey( "192.168.0.25" ) );
    verifyNoMoreInteractions( service );
  }

  @Test
  public void withoutWebDetailsOnlyTheAccountIsCounted() {
    when( authentication.getDetails() ).thenReturn( null );
    new PreventBruteForceAuthenticationFailureListener( service ).onApplicationEvent( event );
    verify( service, times( 1 ) ).loginFailed( SignInGuard.accountKey( "kim" ) );
    verifyNoMoreInteractions( service );
  }
}
