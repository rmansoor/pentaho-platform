/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package org.pentaho.platform.security.sso;

import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.web.authentication.AuthenticationFailureHandler;
import org.springframework.security.web.authentication.SimpleUrlAuthenticationFailureHandler;

import java.io.IOException;

/**
 * Back to the sign-in page after a refused sign-in. The page says why only where the person can do
 * something about it themselves: use their company account, or ask an administrator for a group that gives a role
 * (CWBA-1389). Anything else is for the log.
 */
public class SsoFailureHandler implements AuthenticationFailureHandler {

  private final AuthenticationFailureHandler refused = new SimpleUrlAuthenticationFailureHandler( "/Login?sso_error=refused" );
  private final AuthenticationFailureHandler companyAccount =
    new SimpleUrlAuthenticationFailureHandler( "/Login?sso_error=company_account" );
  /** CWBA-1389: their account is in no group that gives a role; they can ask an administrator to add them to one. */
  private final AuthenticationFailureHandler noRole = new SimpleUrlAuthenticationFailureHandler( "/Login?sso_error=no_role" );

  @Override
  public void onAuthenticationFailure( HttpServletRequest request, HttpServletResponse response, AuthenticationException e )
    throws IOException, ServletException {
    boolean company = e instanceof OAuth2AuthenticationException o
      && HelixOidcUserService.COMPANY_ACCOUNT_NEEDED.equals( o.getError().getErrorCode() );
    HelixOidcUserService.NoMappedGroup noGroup = e instanceof HelixOidcUserService.NoMappedGroup n ? n : null;
    // CWBA-1020: refused single sign-ons raise no authentication event; who it was isn't known for sure, so no name.
    // CWBA-1389: someone refused only for their groups passed every other check, so they are named (the groups aren't)
    com.crosswalkdata.platform.util.AuditTrail.record( com.crosswalkdata.platform.api.audit.AuditEvent
      .of( com.crosswalkdata.platform.api.audit.AuditEvent.SIGN_IN ).outcome( com.crosswalkdata.platform.api.audit.AuditEvent.Outcome.REFUSED )
      .actor( noGroup != null ? noGroup.userName() : com.crosswalkdata.platform.api.audit.AuditEvent.UNKNOWN_USER )
      .clientIp( request.getRemoteAddr() )
      .detail( noGroup != null ? "single sign-on refused: no mapped group (provider " + noGroup.registrationId() + ")"
        : company ? "single sign-on: company account needed" : "single sign-on refused" ) );
    ( noGroup != null ? noRole : company ? companyAccount : refused ).onAuthenticationFailure( request, response, e );
  }
}
