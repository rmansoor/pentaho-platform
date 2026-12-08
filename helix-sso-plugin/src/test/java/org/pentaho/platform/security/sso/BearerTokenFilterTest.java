/*! ******************************************************************************
 *
 * Pentaho
 *
 * Copyright (C) 2026 by Pentaho Canada Inc. : http://www.pentaho.com
 *
 * Use of this software is governed by the Business Source License included
 * in the LICENSE.TXT file.
 *
 * Change Date: 2030-06-15
 ******************************************************************************/
package org.pentaho.platform.security.sso;

import jakarta.servlet.FilterChain;
import org.junit.After;
import org.junit.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.AuthenticationEventPublisher;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

public class BearerTokenFilterTest {

  private final BearerTokenAuthenticator authenticator = mock( BearerTokenAuthenticator.class );
  private final AuthenticationEventPublisher events = mock( AuthenticationEventPublisher.class );
  private final BearerTokenFilter filter = new BearerTokenFilter( authenticator, events );
  private final Authentication svc = UsernamePasswordAuthenticationToken.authenticated( "svc-automation", null, List.of() );

  @After
  public void clear() {
    SecurityContextHolder.clearContext();
  }

  private static MockHttpServletRequest request( String path, String authorization ) {
    MockHttpServletRequest r = new MockHttpServletRequest( "GET", "/pentaho" + path );
    r.setContextPath( "/pentaho" );
    r.setServletPath( path );
    if ( authorization != null ) {
      r.addHeader( "Authorization", authorization );
    }
    return r;
  }

  @Test
  public void aValidTokenSignsInForThisRequestOnly() throws Exception {
    when( authenticator.enabled() ).thenReturn( true );
    when( authenticator.authenticate( "abc.def.ghi" ) ).thenReturn( svc );
    Authentication[] seen = new Authentication[ 1 ];
    FilterChain chain = ( req, res ) -> seen[ 0 ] = SecurityContextHolder.getContext().getAuthentication();
    filter.doFilter( request( "/api/repo/files/:public/children", "Bearer abc.def.ghi" ), new MockHttpServletResponse(), chain );
    assertEquals( svc, seen[ 0 ] );
    assertNull( "stateless: cleared after the request", SecurityContextHolder.getContext().getAuthentication() );
    verify( events ).publishAuthenticationSuccess( svc );
  }

  @Test
  public void anInvalidTokenGets401WithTheBearerChallenge() throws Exception {
    when( authenticator.enabled() ).thenReturn( true );
    when( authenticator.authenticate( anyString() ) ).thenThrow( new BadCredentialsException( "expired" ) );
    MockHttpServletResponse response = new MockHttpServletResponse();
    boolean[] ran = { false };
    filter.doFilter( request( "/api/x", "Bearer bad" ), response, ( req, res ) -> ran[ 0 ] = true );
    assertEquals( 401, response.getStatus() );
    assertEquals( "Bearer error=\"invalid_token\"", response.getHeader( "WWW-Authenticate" ) );
    assertTrue( !ran[ 0 ] );
  }

  @Test
  public void otherRequestsPassThroughUntouched() throws Exception {
    when( authenticator.enabled() ).thenReturn( true );
    int[] passed = { 0 };
    FilterChain chain = ( req, res ) -> passed[ 0 ]++;
    filter.doFilter( request( "/Home", "Bearer abc" ), new MockHttpServletResponse(), chain );
    filter.doFilter( request( "/api/x", "Basic YWxpY2U6eA==" ), new MockHttpServletResponse(), chain );
    filter.doFilter( request( "/api/x", null ), new MockHttpServletResponse(), chain );
    when( authenticator.enabled() ).thenReturn( false );
    filter.doFilter( request( "/api/x", "Bearer abc" ), new MockHttpServletResponse(), chain );
    assertEquals( 4, passed[ 0 ] );
    verify( authenticator, never() ).authenticate( any() );
  }

  @Test
  public void aSessionMadeDuringTheRequestIsInvalidatedAndABroughtOneKeepsItsContext() throws Exception {
    when( authenticator.enabled() ).thenReturn( true );
    when( authenticator.authenticate( "abc.def.ghi" ) ).thenReturn( svc );
    // the platform saves the context into the session when the response is committed, inside the chain
    FilterChain savesContext = ( req, res ) -> ( (jakarta.servlet.http.HttpServletRequest) req ).getSession( true )
      .setAttribute( BearerTokenFilter.CONTEXT, SecurityContextHolder.getContext() );

    MockHttpServletRequest fresh = request( "/api/x", "Bearer abc.def.ghi" );
    filter.doFilter( fresh, new MockHttpServletResponse(), savesContext );
    assertTrue( ( (org.springframework.mock.web.MockHttpSession) fresh.getSession( false ) ) == null
      || ( (org.springframework.mock.web.MockHttpSession) fresh.getSession( false ) ).isInvalid() );

    // a signed-in browser session plus a bearer token: refused, the session untouched
    MockHttpServletRequest brought = request( "/api/x", "Bearer abc.def.ghi" );
    org.springframework.mock.web.MockHttpSession session = new org.springframework.mock.web.MockHttpSession();
    org.springframework.security.core.context.SecurityContext browser = SecurityContextHolder.createEmptyContext();
    browser.setAuthentication( UsernamePasswordAuthenticationToken.authenticated( "alice", null, List.of() ) );
    session.setAttribute( BearerTokenFilter.CONTEXT, browser );
    brought.setSession( session );
    MockHttpServletResponse mixed = new MockHttpServletResponse();
    filter.doFilter( brought, mixed, savesContext );
    assertEquals( 400, mixed.getStatus() );
    assertEquals( browser, session.getAttribute( BearerTokenFilter.CONTEXT ) );

    MockHttpServletRequest anonymous = request( "/api/x", "Bearer abc.def.ghi" );
    org.springframework.mock.web.MockHttpSession empty = new org.springframework.mock.web.MockHttpSession();
    anonymous.setSession( empty );
    filter.doFilter( anonymous, new MockHttpServletResponse(), savesContext );
    assertNull( empty.getAttribute( BearerTokenFilter.CONTEXT ) );
  }
}
