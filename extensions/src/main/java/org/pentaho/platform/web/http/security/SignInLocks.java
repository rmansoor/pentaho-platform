/* Copyright (c) 2026 CrossWalk Data. All rights reserved. */

package org.pentaho.platform.web.http.security;

import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.pentaho.platform.api.audit.AuditEvent;
import org.pentaho.platform.api.security.ILoginAttemptService;
import org.pentaho.platform.engine.core.audit.AuditTrail;
import org.pentaho.platform.engine.security.SignInGuard;

import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.FormatStyle;
import java.util.Locale;
import java.util.Optional;

/**
 * CWBA-948: what every password sign-in path (the form, a password in the Authorization header, a password in the
 * address) does with the sign-in guard: check for a lock before the password is checked, refuse while it lasts, and
 * record the refusal.
 */
public final class SignInLocks {

  /** Security audit lines (CWBA-948): one WARN line per new lock. */
  static Log AUDIT = LogFactory.getLog( "helix.audit.security" ); // not final: tests swap it

  static final String REFUSED_DETAIL = "blocked after repeated failures";

  /** When a lock's end isn't known (a service other than {@link SignInGuard}), callers are told to wait this long. */
  static final Duration UNKNOWN_END = Duration.ofMinutes( 1 );

  private SignInLocks() {
  }

  /**
   * When the later of the account's and the address's locks ends, or empty if neither is locked.
   *
   * @param name       the user name as typed
   * @param remoteAddr the address Tomcat gives the request ({@code getRemoteAddr()}), never a request header
   */
  public static Optional<Instant> lockedUntil( ILoginAttemptService service, String name, String remoteAddr,
                                               Clock clock ) {
    if ( service == null ) {
      return Optional.empty();
    }
    if ( service instanceof SignInGuard ) {
      return ( (SignInGuard) service ).lockedUntil( name, remoteAddr );
    }
    if ( service.isBlocked( SignInGuard.accountKey( name ) )
      || service.isBlocked( SignInGuard.addressKey( remoteAddr ) ) ) {
      return Optional.of( clock.instant().plus( UNKNOWN_END ) );
    }
    return Optional.empty();
  }

  /** Records a sign-in refused because of a lock. A refusal raises no authentication event of its own. */
  public static void recordRefusal( String name ) {
    AuditTrail.record( AuditEvent.of( AuditEvent.SIGN_IN )
      .outcome( AuditEvent.Outcome.REFUSED )
      .actor( AuditSignInListener.existingUserOrUnknown( name ) )
      .detail( REFUSED_DETAIL ) );
  }

  /** Seconds until the lock ends, rounded up, at least 1. */
  static long retryAfterSeconds( Instant until, Instant now ) {
    long millis = Duration.between( now, until ).toMillis();
    return Math.max( 1, ( millis + 999 ) / 1000 );
  }

  /**
   * The answer to a script or API call while a lock lasts: {@code 429 Too Many Requests} with {@code Retry-After}
   * in seconds. The body does not say whether the account or the address is locked.
   */
  public static void refuse( HttpServletResponse response, Instant until, Clock clock ) throws IOException {
    long seconds = retryAfterSeconds( until, clock.instant() );
    response.setStatus( 429 );
    response.setHeader( "Retry-After", Long.toString( seconds ) );
    response.setContentType( "text/plain;charset=UTF-8" );
    response.getWriter().write( "Too many failed sign-ins. Try again in " + seconds + " seconds.\n" );
  }

  /** The WARN audit line for a lock that a failure just started. Never carries a password. */
  static void recordNewLock( String key, String name, Instant until, Clock clock ) {
    if ( !AUDIT.isWarnEnabled() ) {
      return;
    }
    long minutes = Math.max( 1, ( Duration.between( clock.instant(), until ).toSeconds() + 59 ) / 60 );
    String what = key.startsWith( SignInGuard.ACCOUNT )
      ? "account " + AuditSignInListener.existingUserOrUnknown( name )
      : "address " + key.substring( SignInGuard.ADDRESS.length() );
    AUDIT.warn( "sign-in lock: " + what + " locked for " + minutes + " min, until " + until
      + " (after repeated failed sign-ins)" );
  }

  /**
   * The end of the lock to show on the sign-in page: from the exception the server kept in this session when it
   * refused the sign-in, so nothing in a link can set it. Empty when the session holds no such exception, it carries
   * no end, or the lock has already ended.
   */
  public static Optional<Instant> lockShownOnPage( Object lastException, Clock clock ) {
    if ( !( lastException instanceof PreventBruteForceException ) ) {
      return Optional.empty();
    }
    Instant until = ( (PreventBruteForceException) lastException ).getLockedUntil();
    return until != null && until.isAfter( clock.instant() ) ? Optional.of( until ) : Optional.empty();
  }

  /** Whole minutes left, rounded up, at least 1. */
  public static long minutesLeft( Instant until, Clock clock ) {
    return Math.max( 1, ( retryAfterSeconds( until, clock.instant() ) + 59 ) / 60 );
  }

  /** The lock's end as a short local time ("14:32", "2:32 PM") in the server's time zone. */
  public static String timeText( Instant until, Locale locale, ZoneId zone ) {
    return DateTimeFormatter.ofLocalizedTime( FormatStyle.SHORT ).withLocale( locale ).withZone( zone )
      .format( until );
  }
}
