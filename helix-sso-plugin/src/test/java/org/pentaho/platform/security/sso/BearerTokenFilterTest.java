/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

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

  /** CWBA-1389: a token refused only for its groups passed every other check, so the audit names its user (no groups). */
  @Test
  public void aTokenWithNoMappedGroupIsAuditedUnderItsUser() throws Exception {
    com.crosswalkdata.platform.api.audit.IAuditLog log = mock( com.crosswalkdata.platform.api.audit.IAuditLog.class );
    try ( org.mockito.MockedStatic<org.pentaho.platform.engine.core.system.PentahoSystem> system =
            org.mockito.Mockito.mockStatic( org.pentaho.platform.engine.core.system.PentahoSystem.class ) ) {
      system.when( () -> org.pentaho.platform.engine.core.system.PentahoSystem.get(
        com.crosswalkdata.platform.api.audit.IAuditLog.class ) ).thenReturn( log );
      when( authenticator.enabled() ).thenReturn( true );
      when( authenticator.authenticate( anyString() ) ).thenThrow(
        new BearerTokenAuthenticator.NoMappedGroup( "uma", "kc", List.of( "staff" ) ) );
      MockHttpServletResponse response = new MockHttpServletResponse();
      filter.doFilter( request( "/api/x", "Bearer t.o.k" ), response, ( req, res ) -> { } );
      assertEquals( 401, response.getStatus() );
      org.mockito.ArgumentCaptor<com.crosswalkdata.platform.api.audit.AuditEvent> event =
        org.mockito.ArgumentCaptor.forClass( com.crosswalkdata.platform.api.audit.AuditEvent.class );
      verify( log ).record( event.capture() );
      assertEquals( "uma", event.getValue().getActor() );
      assertEquals( "access token refused: no mapped group (provider kc)", event.getValue().getDetail() );
    }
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
  public void aSessionMadeDuringTheRequestIsInvalidated() throws Exception {
    when( authenticator.enabled() ).thenReturn( true );
    when( authenticator.authenticate( "abc.def.ghi" ) ).thenReturn( svc );
    // the platform saves Spring's context and its own Pentaho session into the HTTP session, inside the chain
    FilterChain savesSession = ( req, res ) -> {
      jakarta.servlet.http.HttpSession session = ( (jakarta.servlet.http.HttpServletRequest) req ).getSession( true );
      session.setAttribute( BearerTokenFilter.CONTEXT, SecurityContextHolder.getContext() );
      session.setAttribute( "pentaho-session", "svc-automation" );
    };
    MockHttpServletRequest fresh = request( "/api/x", "Bearer abc.def.ghi" );
    // the platform's Pentaho session filter made a session earlier in this request: not brought by the client
    fresh.getSession( true );
    filter.doFilter( fresh, new MockHttpServletResponse(), savesSession );
    org.springframework.mock.web.MockHttpSession made = (org.springframework.mock.web.MockHttpSession) fresh.getSession( false );
    assertTrue( made == null || made.isInvalid() );
  }

  @Test
  public void aRequestThatBringsAnySessionIsRefusedAndTheSessionUntouched() throws Exception {
    when( authenticator.enabled() ).thenReturn( true );
    when( authenticator.authenticate( anyString() ) ).thenReturn( svc );
    for ( boolean signedIn : new boolean[] { false, true } ) {
      MockHttpServletRequest brought = request( "/api/x", "Bearer abc.def.ghi" );
      org.springframework.mock.web.MockHttpSession session = new org.springframework.mock.web.MockHttpSession();
      session.setAttribute( "pentaho-session", signedIn ? "alice" : "anonymousUser" );
      if ( signedIn ) {
        org.springframework.security.core.context.SecurityContext browser = SecurityContextHolder.createEmptyContext();
        browser.setAuthentication( UsernamePasswordAuthenticationToken.authenticated( "alice", null, List.of() ) );
        session.setAttribute( BearerTokenFilter.CONTEXT, browser );
      }
      brought.setSession( session );
      brought.setRequestedSessionId( session.getId() );
      brought.setRequestedSessionIdValid( true );
      MockHttpServletResponse response = new MockHttpServletResponse();
      boolean[] ran = { false };
      filter.doFilter( brought, response, ( req, res ) -> ran[ 0 ] = true );
      assertEquals( 400, response.getStatus() );
      assertTrue( !ran[ 0 ] );
      assertTrue( !session.isInvalid() );
      assertEquals( signedIn ? "alice" : "anonymousUser", session.getAttribute( "pentaho-session" ) );
    }
    verify( authenticator, never() ).authenticate( any() );
    verify( events, never() ).publishAuthenticationSuccess( any() );
  }
}
