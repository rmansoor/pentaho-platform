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

  public PreventBruteForceAuthenticationFailureListener( ILoginAttemptService loginAttemptService ) {
    super();
    this.loginAttemptService = loginAttemptService;
  }


  public void onApplicationEvent( AuthenticationFailureBadCredentialsEvent e ) {
    // CWBA-956: count the account as typed and the address the server saw (WebAuthenticationDetails takes it from
    // getRemoteAddr(), not from a header)
    loginAttemptService.loginFailed( SignInGuard.accountKey( e.getAuthentication().getName() ) );
    Object details = e.getAuthentication().getDetails();
    if ( details instanceof WebAuthenticationDetails ) {
      loginAttemptService.loginFailed( SignInGuard.addressKey( ( (WebAuthenticationDetails) details )
        .getRemoteAddress() ) );
    }
  }

}
