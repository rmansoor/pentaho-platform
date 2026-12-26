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

import org.junit.Test;
import org.pentaho.platform.api.security.ILoginAttemptService;
import org.pentaho.platform.engine.security.SignInGuard;
import org.springframework.security.core.Authentication;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import java.io.IOException;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

/** CWBA-956: a success clears its own account only, never the address. */
public class PreventBruteForceSavedRequestAwareAuthenticationSuccessHandlerTest {

  @Test
  public void clearsOnlyTheAccount() throws ServletException, IOException {
    ILoginAttemptService service = mock( ILoginAttemptService.class );
    HttpServletRequest request = mock( HttpServletRequest.class );
    when( request.getRemoteAddr() ).thenReturn( "192.168.0.25" );
    when( request.getHeader( "X-Forwarded-For" ) ).thenReturn( "198.51.100.9" );
    Authentication authentication = mock( Authentication.class );
    when( authentication.getName() ).thenReturn( "kim" );

    new PreventBruteForceSavedRequestAwareAuthenticationSuccessHandler( service )
      .onAuthenticationSuccess( request, mock( HttpServletResponse.class ), authentication );
    verify( service, times( 1 ) ).loginSucceeded( SignInGuard.accountKey( "kim" ) );
    verifyNoMoreInteractions( service );
  }
}
