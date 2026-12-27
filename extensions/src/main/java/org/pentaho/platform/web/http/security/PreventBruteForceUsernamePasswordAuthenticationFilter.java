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
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.time.Clock;
import java.time.Instant;
import java.util.Optional;

public class PreventBruteForceUsernamePasswordAuthenticationFilter extends UsernamePasswordAuthenticationFilter {

  private ILoginAttemptService loginAttemptService;

  private Clock clock = Clock.systemUTC();

  public PreventBruteForceUsernamePasswordAuthenticationFilter( ILoginAttemptService loginAttemptService ) {
    super();
    this.loginAttemptService = loginAttemptService;
  }

  @Override public Authentication attemptAuthentication( HttpServletRequest request, HttpServletResponse response ) {
    // CWBA-956: the address Tomcat sees, never a request header (behind a proxy, Tomcat's RemoteIpValve with the
    // proxy's addresses sets it); and the account as typed, so spreading attempts over addresses does not help
    String name = obtainUsername( request );
    Optional<Instant> until = SignInLocks.lockedUntil( loginAttemptService, name, request.getRemoteAddr(), clock );
    if ( until.isPresent() ) {
      // CWBA-1020: a blocked sign-in raises no authentication event, so it is recorded here
      SignInLocks.recordRefusal( name );
      throw new PreventBruteForceException( "Authentication blocked to prevent brute force login", until.get() );
    }
    return super.attemptAuthentication( request, response );
  }

  /**
   * CWBA-948: the failure that starts a lock already says so on the sign-in page, with when it ends, instead of "user
   * name and password do not match" first. The failure has been counted by then: the authentication manager
   * publishes the failure event before it throws.
   */
  @Override protected void unsuccessfulAuthentication( HttpServletRequest request, HttpServletResponse response,
                                                       AuthenticationException failed )
    throws IOException, ServletException {
    AuthenticationException shown = failed;
    if ( !( failed instanceof PreventBruteForceException ) ) {
      Optional<Instant> until =
        SignInLocks.lockedUntil( loginAttemptService, obtainUsername( request ), request.getRemoteAddr(), clock );
      if ( until.isPresent() ) {
        shown = new PreventBruteForceException( "Authentication blocked to prevent brute force login", until.get() );
      }
    }
    // the sign-in page reads when the lock ends from here: a plain Instant, kept by the server, never from the link
    Instant until = shown instanceof PreventBruteForceException
      ? ( (PreventBruteForceException) shown ).getLockedUntil() : null;
    if ( until != null ) {
      request.getSession( true ).setAttribute( SignInLocks.LOCKED_UNTIL_ATTRIBUTE, until );
    } else if ( request.getSession( false ) != null ) {
      request.getSession( false ).removeAttribute( SignInLocks.LOCKED_UNTIL_ATTRIBUTE );
    }
    super.unsuccessfulAuthentication( request, response, shown );
  }

  void setClock( Clock clock ) {
    this.clock = clock;
  }
}
