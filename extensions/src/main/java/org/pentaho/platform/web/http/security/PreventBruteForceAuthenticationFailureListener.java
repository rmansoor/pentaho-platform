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

import org.pentaho.platform.engine.security.SignInGuard;
import org.pentaho.platform.api.security.ILoginAttemptService;
import org.springframework.context.ApplicationListener;
import org.springframework.security.authentication.event.AuthenticationFailureBadCredentialsEvent;
import org.springframework.security.web.authentication.WebAuthenticationDetails;

public class PreventBruteForceAuthenticationFailureListener implements
  ApplicationListener<AuthenticationFailureBadCredentialsEvent> {

  private ILoginAttemptService loginAttemptService;

  private java.time.Clock clock = java.time.Clock.systemUTC();

  public PreventBruteForceAuthenticationFailureListener( ILoginAttemptService loginAttemptService ) {
    super();
    this.loginAttemptService = loginAttemptService;
  }


  public void onApplicationEvent( AuthenticationFailureBadCredentialsEvent e ) {
    // CWBA-956: count the account as typed and the address the server saw (WebAuthenticationDetails takes it from
    // getRemoteAddr(), not from a header)
    String name = e.getAuthentication().getName();
    failed( SignInGuard.accountKey( name ), name );
    Object details = e.getAuthentication().getDetails();
    if ( details instanceof WebAuthenticationDetails ) {
      failed( SignInGuard.addressKey( ( (WebAuthenticationDetails) details ).getRemoteAddress() ), name );
    }
  }

  private void failed( String key, String name ) {
    if ( loginAttemptService instanceof SignInGuard ) {
      // CWBA-948: one WARN audit line for each lock a failure starts
      ( (SignInGuard) loginAttemptService ).failed( key )
        .ifPresent( until -> SignInLocks.recordNewLock( key, name, until, clock ) );
    } else {
      loginAttemptService.loginFailed( key );
    }
  }

  void setClock( java.time.Clock clock ) {
    this.clock = clock;
  }

}
