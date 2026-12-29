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
 * something about it themselves: use their company account. Anything else is for the log.
 */
public class SsoFailureHandler implements AuthenticationFailureHandler {

  private final AuthenticationFailureHandler refused = new SimpleUrlAuthenticationFailureHandler( "/Login?sso_error=refused" );
  private final AuthenticationFailureHandler companyAccount =
    new SimpleUrlAuthenticationFailureHandler( "/Login?sso_error=company_account" );

  @Override
  public void onAuthenticationFailure( HttpServletRequest request, HttpServletResponse response, AuthenticationException e )
    throws IOException, ServletException {
    boolean company = e instanceof OAuth2AuthenticationException o
      && HelixOidcUserService.COMPANY_ACCOUNT_NEEDED.equals( o.getError().getErrorCode() );
    // CWBA-1020: refused single sign-ons raise no authentication event; who it was isn't known for sure, so no name
    org.pentaho.platform.engine.core.audit.AuditTrail.record( org.pentaho.platform.api.audit.AuditEvent
      .of( org.pentaho.platform.api.audit.AuditEvent.SIGN_IN ).outcome( org.pentaho.platform.api.audit.AuditEvent.Outcome.REFUSED )
      .actor( org.pentaho.platform.api.audit.AuditEvent.UNKNOWN_USER ).clientIp( request.getRemoteAddr() )
      .detail( company ? "single sign-on: company account needed" : "single sign-on refused" ) );
    ( company ? companyAccount : refused ).onAuthenticationFailure( request, response, e );
  }
}
