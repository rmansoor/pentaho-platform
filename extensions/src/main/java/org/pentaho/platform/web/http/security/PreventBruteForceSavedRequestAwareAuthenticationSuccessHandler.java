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
import org.springframework.security.web.authentication.SavedRequestAwareAuthenticationSuccessHandler;

import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;

public class PreventBruteForceSavedRequestAwareAuthenticationSuccessHandler extends
  SavedRequestAwareAuthenticationSuccessHandler {

  private ILoginAttemptService loginAttemptService;

  public PreventBruteForceSavedRequestAwareAuthenticationSuccessHandler( ILoginAttemptService loginAttemptService ) {
    super();
    this.loginAttemptService = loginAttemptService;
  }

  @Override public void onAuthenticationSuccess( HttpServletRequest request, HttpServletResponse response,
                                                 Authentication authentication ) throws ServletException, IOException {
    // CWBA-956: a success clears its own account only; the address keeps its count, so one good account can't be
    // used to clear an address
    this.loginAttemptService.loginSucceeded( SignInGuard.accountKey( authentication.getName() ) );
    super.onAuthenticationSuccess( request, response, authentication );
  }
}
