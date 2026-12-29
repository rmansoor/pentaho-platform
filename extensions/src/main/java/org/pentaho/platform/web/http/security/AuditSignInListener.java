/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package org.pentaho.platform.web.http.security;

import com.crosswalkdata.platform.security.AccountNames;
import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;
import org.pentaho.platform.api.audit.AuditEvent;
import org.pentaho.platform.engine.core.audit.AuditTrail;
import org.pentaho.platform.engine.core.system.PentahoSystem;
import org.springframework.context.ApplicationListener;
import org.springframework.security.authentication.event.AbstractAuthenticationEvent;
import org.springframework.security.authentication.event.AbstractAuthenticationFailureEvent;
import org.springframework.security.authentication.event.AuthenticationFailureBadCredentialsEvent;
import org.springframework.security.authentication.event.AuthenticationFailureCredentialsExpiredEvent;
import org.springframework.security.authentication.event.AuthenticationFailureDisabledEvent;
import org.springframework.security.authentication.event.AuthenticationFailureExpiredEvent;
import org.springframework.security.authentication.event.AuthenticationFailureLockedEvent;
import org.springframework.security.authentication.event.AuthenticationSuccessEvent;
import org.springframework.security.authentication.event.InteractiveAuthenticationSuccessEvent;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

/**
 * Records sign-ins and refused sign-ins to the audit trail (CWBA-1020 b), from the events Spring Security publishes for
 * every sign-in through the platform's authentication manager (form, Basic, SSO, access tokens).
 *
 * <ul>
 *   <li>Only sign-ins from an HTTP request whose authentication carries the request's details; the repository's own
 *   logins on behalf of a user carry none and are not sign-ins.</li>
 *   <li>A success once per request, and not again for a session that already recorded this user. Without a session
 *   (access tokens, scripts sending their password with every call) at most once per user and address every 30
 *   minutes, so API callers add an entry now and then, not one per call.</li>
 *   <li>A refused sign-in names the user only if the account exists, otherwise {@link AuditEvent#UNKNOWN_USER}: the
 *   name as typed is never kept, because people sometimes type their password into it.</li>
 * </ul>
 */
public class AuditSignInListener implements ApplicationListener<AbstractAuthenticationEvent> {

  private static final Log SIGN_IN_LOG = LogFactory.getLog( AuditSignInListener.class );

  static final String RECORDED = AuditSignInListener.class.getName() + ".recorded";
  static final long SESSIONLESS_EVERY = TimeUnit.MINUTES.toMillis( 30 );
  private static final int SESSIONLESS_MAX = 10_000;

  /** user + address → when a sign-in without a session was last recorded. */
  private final Map<String, Long> sessionless = new ConcurrentHashMap<>();

  @Override
  public void onApplicationEvent( AbstractAuthenticationEvent event ) {
    HttpServletRequest request = request();
    Authentication authentication = event.getAuthentication();
    if ( request == null || authentication == null || authentication.getDetails() == null ) {
      return;
    }
    if ( event instanceof AuthenticationSuccessEvent || event instanceof InteractiveAuthenticationSuccessEvent ) {
      signedIn( request, authentication );
    } else if ( event instanceof AbstractAuthenticationFailureEvent ) {
      refused( (AbstractAuthenticationFailureEvent) event );
    }
  }

  private void signedIn( HttpServletRequest request, Authentication authentication ) {
    String user = authentication.getName();
    if ( request.getAttribute( RECORDED ) != null ) {
      return;
    }
    request.setAttribute( RECORDED, Boolean.TRUE );
    HttpSession session = request.getSession( false );
    if ( session != null ) {
      if ( user != null && user.equals( session.getAttribute( RECORDED ) ) ) {
        return;
      }
      session.setAttribute( RECORDED, user );
    } else if ( !sessionlessDue( user + "|" + request.getRemoteAddr(), now() ) ) {
      return;
    }
    String warning = markupWarning( user );
    if ( warning != null ) {
      SIGN_IN_LOG.warn( warning );
    }
    AuditTrail.record( AuditEvent.of( AuditEvent.SIGN_IN ).actor( user ).detail( how( authentication ) ) );
  }

  private void refused( AbstractAuthenticationFailureEvent event ) {
    String typed = event.getAuthentication().getName();
    AuditTrail.record( AuditEvent.of( AuditEvent.SIGN_IN ).outcome( AuditEvent.Outcome.REFUSED )
      .actor( existingUserOrUnknown( typed ) ).detail( why( event ) ) );
  }

  /**
   * CWBA-951: names from LDAP or single sign-on are not refused (the identity provider owns them); pages and mails show
   * them as text. A name with markup or control characters is logged, once per session, with control characters as '?'.
   * Null for an ordinary name.
   */
  static String markupWarning( String user ) {
    if ( !AccountNames.looksLikeMarkup( user ) ) {
      return null;
    }
    StringBuilder b = new StringBuilder( "Signed-in user name has characters that are markup in a page or mail (shown "
      + "as text): " );
    user.codePoints().forEach( c -> b.appendCodePoint( Character.isISOControl( c ) ? '?' : c ) );
    return b.toString();
  }

  /** Whether a sign-in without a session is due to be recorded for this key, and notes it if so. */
  boolean sessionlessDue( String key, long now ) {
    Long last = sessionless.get( key );
    if ( last != null && now - last < SESSIONLESS_EVERY ) {
      return false;
    }
    if ( sessionless.size() >= SESSIONLESS_MAX ) {
      sessionless.values().removeIf( t -> now - t >= SESSIONLESS_EVERY );
      if ( sessionless.size() >= SESSIONLESS_MAX ) {
        sessionless.clear();
      }
    }
    sessionless.put( key, now );
    return true;
  }

  long now() {
    return System.currentTimeMillis();
  }

  /** The name if it is an existing user's; otherwise "unknown user", never the text as typed. */
  static String existingUserOrUnknown( String typed ) {
    if ( typed == null || typed.isBlank() ) {
      return AuditEvent.UNKNOWN_USER;
    }
    try {
      UserDetailsService users = PentahoSystem.get( UserDetailsService.class );
      if ( users != null && users.loadUserByUsername( typed ) != null ) {
        return typed;
      }
    } catch ( RuntimeException e ) {
      // no such user, or the user store can't say: either way, not a name to keep
    }
    return AuditEvent.UNKNOWN_USER;
  }

  static String how( Authentication authentication ) {
    Object details = authentication.getDetails();
    String type = authentication.getClass().getSimpleName();
    if ( type.contains( "OAuth2" ) || type.contains( "Oidc" ) || type.contains( "Saml" ) ) {
      return "single sign-on";
    }
    if ( details instanceof Map || type.contains( "Token" ) && !type.startsWith( "UsernamePassword" ) ) {
      return "access token";
    }
    return "password";
  }

  static String why( AbstractAuthenticationFailureEvent event ) {
    if ( event instanceof AuthenticationFailureBadCredentialsEvent ) {
      return "wrong name or password";
    }
    if ( event instanceof AuthenticationFailureLockedEvent ) {
      return "account locked";
    }
    if ( event instanceof AuthenticationFailureDisabledEvent ) {
      return "account disabled";
    }
    if ( event instanceof AuthenticationFailureExpiredEvent ) {
      return "account expired";
    }
    if ( event instanceof AuthenticationFailureCredentialsExpiredEvent ) {
      return "password expired";
    }
    return "refused";
  }

  private static HttpServletRequest request() {
    Object attributes = RequestContextHolder.getRequestAttributes();
    return attributes instanceof ServletRequestAttributes ? ( (ServletRequestAttributes) attributes ).getRequest() : null;
  }
}
