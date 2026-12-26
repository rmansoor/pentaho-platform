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
import org.springframework.security.core.Authentication;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

public class PreventBruteForceUsernamePasswordAuthenticationFilter extends UsernamePasswordAuthenticationFilter {

  private ILoginAttemptService loginAttemptService;

  public PreventBruteForceUsernamePasswordAuthenticationFilter( ILoginAttemptService loginAttemptService ) {
    super();
    this.loginAttemptService = loginAttemptService;
  }

  @Override public Authentication attemptAuthentication( HttpServletRequest request, HttpServletResponse response ) {
    // CWBA-956: the address Tomcat sees, never a request header (behind a proxy, Tomcat's RemoteIpValve with the
    // proxy's addresses sets it); and the account as typed, so spreading attempts over addresses does not help
    String name = obtainUsername( request );
    if ( this.loginAttemptService.isBlocked( SignInGuard.accountKey( name ) )
      || this.loginAttemptService.isBlocked( SignInGuard.addressKey( request.getRemoteAddr() ) ) ) {
      // CWBA-1020: a blocked sign-in raises no authentication event, so it is recorded here
      org.pentaho.platform.engine.core.audit.AuditTrail.record( org.pentaho.platform.api.audit.AuditEvent
        .of( org.pentaho.platform.api.audit.AuditEvent.SIGN_IN )
        .outcome( org.pentaho.platform.api.audit.AuditEvent.Outcome.REFUSED )
        .actor( AuditSignInListener.existingUserOrUnknown( name ) )
        .detail( "blocked after repeated failures" ) );
      throw new PreventBruteForceException( "Authentication blocked to prevent brute force login" );
    }
    return super.attemptAuthentication( request, response );
  }
}
