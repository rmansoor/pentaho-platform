/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package org.pentaho.platform.web.http.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.pentaho.platform.api.engine.IPentahoSession;
import org.pentaho.platform.engine.core.system.PentahoSessionHolder;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;

/**
 * CWBA-819: placed after every sign-in filter, next to {@link ReservedUserNameFilter}. A service identity may never
 * sign in, whichever way it tried: the sign-in form, Basic auth, SSO, an API or bearer token, or a trusted proxy's
 * header. The filter clears the security context, ends the HTTP session and answers 403 with a short page, never a
 * redirect, so a browser shows it once instead of going round the sign-in page.
 *
 * <p>Nothing that runs as a user without a request is affected (the scheduler, {@code runAsUser}): Studio Dashboards
 * runs embedded dashboards as the service identity that way. Schedules can't be made to run as a service identity
 * (ScheduleOutputFolderFilter).</p>
 */
public class ServiceIdentityFilter extends OncePerRequestFilter {

  private static final Log logger = LogFactory.getLog( ServiceIdentityFilter.class );
  private static final Log AUDIT = LogFactory.getLog( "helix.audit.security" );

  static final String PAGE = "<!DOCTYPE html><html lang=\"en\"><head><meta charset=\"utf-8\"><title>Sign-in refused</title></head>"
    + "<body><h1>This account can't sign in</h1><p>It is a service identity: sites use it to show dashboards, and nobody "
    + "signs in with it. Sign in with your own account instead.</p></body></html>";

  private final ServiceIdentities identities;

  public ServiceIdentityFilter( ServiceIdentities identities ) {
    this.identities = identities;
  }

  @Override
  protected void doFilterInternal( HttpServletRequest request, HttpServletResponse response, FilterChain chain )
    throws ServletException, IOException {
    Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
    String user = null;
    if ( authentication != null && authentication.isAuthenticated() && !( authentication instanceof AnonymousAuthenticationToken ) ) {
      user = authentication.getName();
    }
    IPentahoSession pentahoSession = PentahoSessionHolder.getSession();
    String sessionUser = pentahoSession != null && pentahoSession.isAuthenticated() ? pentahoSession.getName() : null;
    boolean refused = ( user != null && identities.is( user, authentication.getAuthorities() ) )
      || ( sessionUser != null && !sessionUser.equals( user ) && identities.is( sessionUser, List.of() ) );
    if ( !refused ) {
      chain.doFilter( request, response );
      return;
    }
    String who = user != null ? user : sessionUser;
    AUDIT.warn( "sign-in refused user=" + clean( who ) + " reason=\"service identity\" from=" + request.getRemoteAddr() );
    // CWBA-1020: also in the audit trail (the name is an existing account: it signed in before being refused here)
    com.crosswalkdata.platform.util.AuditTrail.record( com.crosswalkdata.platform.api.audit.AuditEvent
      .of( com.crosswalkdata.platform.api.audit.AuditEvent.SIGN_IN ).outcome( com.crosswalkdata.platform.api.audit.AuditEvent.Outcome.REFUSED )
      .actor( who ).clientIp( request.getRemoteAddr() ).detail( "service identity used for an interactive sign-in" ) );
    logger.warn( "Refused a request signed in as a service identity" );
    SecurityContextHolder.clearContext();
    HttpSession httpSession = request.getSession( false );
    if ( httpSession != null ) {
      try {
        httpSession.invalidate();
      } catch ( IllegalStateException alreadyInvalid ) {
        // nothing left to end
      }
    }
    response.resetBuffer();
    response.setStatus( HttpServletResponse.SC_FORBIDDEN );
    response.setHeader( "Cache-Control", "no-store" );
    response.setContentType( "text/html;charset=UTF-8" );
    byte[] page = PAGE.getBytes( StandardCharsets.UTF_8 );
    response.setContentLength( page.length );
    response.getOutputStream().write( page );
  }

  private static String clean( String s ) {
    return s == null ? "" : s.replaceAll( "[\\r\\n\\t]", "_" );
  }
}
