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

import com.google.common.annotations.VisibleForTesting;
import edu.umd.cs.findbugs.annotations.NonNull;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.ApplicationEventPublisherAware;
import org.pentaho.platform.api.security.ILoginAttemptService;
import org.pentaho.platform.engine.security.SignInGuard;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.authentication.event.AuthenticationSuccessEvent;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.authentication.www.BasicAuthenticationConverter;
import org.springframework.security.web.authentication.www.BasicAuthenticationFilter;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.SessionCookieConfig;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.time.Clock;
import java.time.Instant;
import java.util.Arrays;
import java.util.Optional;

/**
 * This class's sole purpose is to defeat the persistence of Basic-Auth credentials in the browser.
 * The mechanism used to accomplish this is to detect an expired (invalid) HttpSession from the client.
 * <p/>
 * If the first request after a session becomes invalid is a Basic-Auth request, we automatically deny, forcing
 * reauthentication.
 * <p/>
 * The second path is if the first request after session invalidation is not a basic-auth (user manually logged out and
 * was presented with the login page), we drop a cookie in the response noting the event. The next request with
 * Basic-Auth and a valid HttpSession checks for this cookie and if present, forces reauthentication.
 * <p/>
 * <p/>
 * User: nbaker Date: 8/15/13
 */
public class PentahoBasicProcessingFilter extends BasicAuthenticationFilter implements ApplicationEventPublisherAware {

  @VisibleForTesting
  static final String SESSION_FLUSHED_COOKIE_NAME = "session-flushed";

  @VisibleForTesting
  static final String SESSION_ID_COOKIE_NAME = "JSESSIONID";


  private ApplicationEventPublisher applicationEventPublisher;

  private ILoginAttemptService loginAttemptService;

  private final BasicAuthenticationConverter basicConverter = new BasicAuthenticationConverter();

  private Clock clock = Clock.systemUTC();

  public PentahoBasicProcessingFilter( AuthenticationManager authenticationManager,
                                       AuthenticationEntryPoint authenticationEntryPoint ) {
    super( authenticationManager, authenticationEntryPoint );
  }

  public void setApplicationEventPublisher( ApplicationEventPublisher applicationEventPublisher ) {
    this.applicationEventPublisher = applicationEventPublisher;
  }

  /** CWBA-948: the sign-in guard shared with the sign-in form. Without one, nothing is refused. */
  public void setLoginAttemptService( ILoginAttemptService loginAttemptService ) {
    this.loginAttemptService = loginAttemptService;
  }

  void setClock( Clock clock ) {
    this.clock = clock;
  }

  @Override
  public void doFilterInternal( HttpServletRequest request, HttpServletResponse response, FilterChain chain )
    throws IOException, ServletException {

    if ( request.getRequestedSessionId() != null && !request.isRequestedSessionIdValid() ) {
      // Expired session detected.

      if ( isBasicAuthRequest( request ) ) {
        if ( isBrowserRequest( request ) ) {
          // Session is expired and a browser re-sends (possibly cached) Basic-Auth credentials.
          // [helix] CWBA-703: only browsers are re-prompted. A script with a stale session cookie (a cookie jar, a
          // session that timed out, another server's cookie) sends credentials it means to use; they are checked as
          // if no cookie had been sent, which is what the same request without the cookie already gets.

          // Clear any session-flushed cookie.
          clearSessionFlushedCookie( request, response );

          // Ignore provided credentials, and force the prompt for (new) credentials.
          getAuthenticationEntryPoint()
            .commence( request, response, new BadCredentialsException( "Clearing Basic-Auth" ) );
          return;
        }
        // Not a browser: check the credentials below, as for a request without the session cookie.
      } else {
        // Check that this definitely is a browser with an expired session.
        Cookie[] cookies = request.getCookies();
        boolean hasExpiredSessionCookie = cookies != null && Arrays.stream( cookies )
          .anyMatch( cookie -> SESSION_ID_COOKIE_NAME.equals( cookie.getName() ) );

        if ( hasExpiredSessionCookie ) {
          // Session is expired but this request does not include basic-auth,
          // drop a cookie to keep track that session had expired.
          response.addCookie( createSessionFlushedCookie( request ) );
        }
      }
    } else if ( isBasicAuthRequest( request ) && isBrowserRequest( request )
      && SecurityContextHolder.getContext().getAuthentication() == null ) {
      // Session is valid, not authenticated, and Basic-auth is supplied.
      // Check to see if the session-flushed cookie we created is present, and, if so, force reauthentication for
      // the Pentaho realm.
      if ( clearSessionFlushedCookie( request, response ) ) {
        getAuthenticationEntryPoint()
          .commence( request, response, new BadCredentialsException( "Clearing Basic-Auth" ) );
        return;
      }
    }

    if ( refusedWhileLocked( request, response ) ) {
      return;
    }
    doFilterInternalSuper( request, response, chain );
  }

  /**
   * CWBA-948: a password in the Authorization header goes through the same sign-in guard as the sign-in form. While
   * the account or the address is locked, the password is not checked and the caller gets {@code 429} with
   * {@code Retry-After}. A request whose session is already signed in as that user is let through, as Spring would
   * not check its password again either.
   */
  boolean refusedWhileLocked( HttpServletRequest request, HttpServletResponse response ) throws IOException {
    if ( loginAttemptService == null || !isBasicAuthRequest( request ) ) {
      return false;
    }
    String name;
    try {
      UsernamePasswordAuthenticationToken token = basicConverter.convert( request );
      name = token == null ? null : token.getName();
    } catch ( AuthenticationException e ) {
      return false; // a malformed header: Spring answers it as before
    }
    if ( name == null || !authenticationIsRequired( name ) ) {
      return false;
    }
    Optional<Instant> until = SignInLocks.lockedUntil( loginAttemptService, name, request.getRemoteAddr(), clock );
    if ( until.isEmpty() ) {
      return false;
    }
    SignInLocks.recordRefusal( name );
    SecurityContextHolder.clearContext();
    SignInLocks.refuse( response, until.get(), clock );
    return true;
  }

  @VisibleForTesting
  void doFilterInternalSuper( HttpServletRequest request, HttpServletResponse response, FilterChain chain )
    throws IOException, ServletException {
    super.doFilterInternal( request, response, chain );
  }

  @Override
  protected void onSuccessfulAuthentication( HttpServletRequest request, HttpServletResponse response,
                                             Authentication authResult ) throws IOException {
    super.onSuccessfulAuthentication( request, response, authResult );
    request.getSession().setAttribute( "BasicAuth", "true" );
    if ( loginAttemptService != null ) {
      // CWBA-948: as on the sign-in form, a success clears its own account's count, never the address's
      loginAttemptService.loginSucceeded( SignInGuard.accountKey( authResult.getName() ) );
    }
    if ( applicationEventPublisher != null ) {
      applicationEventPublisher.publishEvent( new AuthenticationSuccessEvent( authResult ) );
    }
  }

  protected boolean isBasicAuthRequest( @NonNull HttpServletRequest request ) {
    String header = request.getHeader( "Authorization" );
    return header != null && header.indexOf( "Basic" ) == 0;
  }

  /**
   * [helix] CWBA-703: whether the request comes from a web browser, the only kind of client that caches Basic-Auth
   * credentials and re-sends them on its own, which the forced re-prompt above exists for. Browsers send
   * {@code Sec-Fetch-*} headers (secure contexts) and a {@code User-Agent} starting with {@code Mozilla/}. This is
   * not a security check: a client that is not taken for a browser only gets its credentials checked, as it
   * would by leaving the session cookie out.
   */
  protected boolean isBrowserRequest( @NonNull HttpServletRequest request ) {
    if ( request.getHeader( "Sec-Fetch-Mode" ) != null || request.getHeader( "Sec-Fetch-Dest" ) != null ) {
      return true;
    }
    String userAgent = request.getHeader( "User-Agent" );
    return userAgent != null && userAgent.startsWith( "Mozilla/" );
  }

  @NonNull
  protected Cookie createSessionFlushedCookie( @NonNull HttpServletRequest request ) {
    Cookie cookie = new Cookie( SESSION_FLUSHED_COOKIE_NAME, "true" );
    // maxAge: -1 means the cookie is cleared when the web-browser session ends.
    configureSessionFlushedCookie( cookie, request, -1 );
    return cookie;
  }

  protected static void configureSessionFlushedCookie( @NonNull Cookie cookie,
                                                     @NonNull HttpServletRequest request,
                                                     int maxAge ) {
    SessionCookieConfig sessionCookieConfig = request.getServletContext().getSessionCookieConfig();
    cookie.setPath( request.getContextPath() != null ? request.getContextPath() : "/" );
    cookie.setHttpOnly( sessionCookieConfig.isHttpOnly() );
    cookie.setSecure( sessionCookieConfig.isSecure() );
    cookie.setMaxAge( maxAge );
  }

  // Used by PentahoBasicAuthenticationEntryPoint
  static boolean clearSessionFlushedCookie( @NonNull HttpServletRequest request,
                                            @NonNull HttpServletResponse response ) {
    Cookie[] cookies = request.getCookies();
    if ( cookies != null ) {
      for ( Cookie cookie : cookies ) {
        if ( SESSION_FLUSHED_COOKIE_NAME.equals( cookie.getName() ) ) {
          // maxAge: 0 causes the browser to remove the cookie.
          configureSessionFlushedCookie( cookie, request, 0 );
          response.addCookie( cookie );
          return true;
        }
      }
    }

    return false;
  }
}
