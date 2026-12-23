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

package org.pentaho.platform.web.http.security;

import org.junit.After;
import org.junit.Test;
import org.pentaho.platform.engine.core.system.PentahoSessionHolder;
import org.pentaho.platform.engine.core.system.StandaloneSession;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * CWBA-819: a service identity never signs in interactively, whichever way it tried: the sign-in form and Basic auth
 * (both leave an authentication with the user's roles), SSO and bearer or API tokens (authorities the provider mapped,
 * which may lack the role: the user store is asked), or a trusted proxy (a Pentaho session only).
 */
public class ServiceIdentityFilterTest {

  private final Map<String, List<String>> store = new HashMap<>( Map.of(
    "kiosk", List.of( "Authenticated", "Service Identity" ), "suzy", List.of( "Authenticated", "Power User" ) ) );
  private final List<String> lookups = new ArrayList<>();
  private final AtomicLong now = new AtomicLong( 1_000_000L );
  private final ServiceIdentities identities = new ServiceIdentities( () -> "Service Identity", u -> {
    lookups.add( u );
    return store.get( u );
  }, now::get );
  private final ServiceIdentityFilter filter = new ServiceIdentityFilter( identities );

  @After
  public void tearDown() {
    SecurityContextHolder.clearContext();
    PentahoSessionHolder.removeSession();
  }

  private MockHttpServletResponse run( MockHttpServletRequest request, MockFilterChain chain ) throws Exception {
    MockHttpServletResponse response = new MockHttpServletResponse();
    filter.doFilter( request, response, chain );
    return response;
  }

  private static void signIn( String user, String... roles ) {
    List<SimpleGrantedAuthority> authorities = new ArrayList<>();
    for ( String r : roles ) {
      authorities.add( new SimpleGrantedAuthority( r ) );
    }
    SecurityContextHolder.getContext().setAuthentication( UsernamePasswordAuthenticationToken.authenticated( user, null, authorities ) );
  }

  @Test
  public void aFormOrBasicSignInIsRefusedOnceWithAPageNotARedirect() throws Exception {
    signIn( "kiosk", "Authenticated", "Service Identity" );
    MockHttpServletRequest request = new MockHttpServletRequest( "GET", "/home" );
    MockHttpSession session = new MockHttpSession();
    request.setSession( session );
    MockFilterChain chain = new MockFilterChain();

    MockHttpServletResponse response = run( request, chain );

    assertEquals( 403, response.getStatus() );
    assertNull( "the chain must not run", chain.getRequest() );
    assertNull( response.getRedirectedUrl() );
    assertTrue( response.getContentType().startsWith( "text/html" ) );
    assertTrue( response.getContentAsString().contains( "service identity" ) );
    assertEquals( "no-store", response.getHeader( "Cache-Control" ) );
    assertNull( SecurityContextHolder.getContext().getAuthentication() );
    assertTrue( "the session ends, so the next visit is a plain sign-in page", session.isInvalid() );
  }

  @Test
  public void aTokenSignInIsRefusedEvenWhenTheMappedRolesLackTheRole() throws Exception {
    // SSO, bearer and API tokens: the provider's own mapping, without the role; the user store has it
    signIn( "kiosk", "Authenticated" );
    MockFilterChain chain = new MockFilterChain();
    MockHttpServletRequest request = new MockHttpServletRequest( "GET", "/api/repo/files/children" );
    request.addHeader( "Authorization", "Bearer x" );
    assertEquals( 403, run( request, chain ).getStatus() );
    assertNull( chain.getRequest() );
  }

  @Test
  public void aTrustedProxySessionIsRefused() throws Exception {
    StandaloneSession session = new StandaloneSession( "kiosk" );
    session.setAuthenticated( "kiosk" );
    PentahoSessionHolder.setSession( session );
    MockFilterChain chain = new MockFilterChain();
    assertEquals( 403, run( new MockHttpServletRequest(), chain ).getStatus() );
    assertNull( chain.getRequest() );
  }

  @Test
  public void otherUsersAndAnonymousGoThrough() throws Exception {
    signIn( "suzy", "Authenticated", "Power User" );
    MockFilterChain chain = new MockFilterChain();
    assertEquals( 200, run( new MockHttpServletRequest(), chain ).getStatus() );
    assertNotNull( chain.getRequest() );

    SecurityContextHolder.getContext().setAuthentication( new AnonymousAuthenticationToken( "k", "anonymousUser",
      List.of( new SimpleGrantedAuthority( "Anonymous" ) ) ) );
    chain = new MockFilterChain();
    run( new MockHttpServletRequest(), chain );
    assertNotNull( chain.getRequest() );
    assertFalse( "anonymous is never looked up", lookups.contains( "anonymousUser" ) );

    SecurityContextHolder.clearContext();
    chain = new MockFilterChain();
    run( new MockHttpServletRequest(), chain );
    assertNotNull( chain.getRequest() );
  }

  @Test
  public void theStoreIsAskedAtMostEveryThirtySecondsAndARoleGivenLaterCounts() throws Exception {
    signIn( "suzy", "Authenticated" );
    MockFilterChain chain = new MockFilterChain();
    run( new MockHttpServletRequest(), chain );
    run( new MockHttpServletRequest(), new MockFilterChain() );
    assertEquals( List.of( "suzy" ), lookups );
    store.put( "suzy", List.of( "Authenticated", "Service Identity" ) );
    now.addAndGet( ServiceIdentities.TTL_MS + 1 );
    signIn( "suzy", "Authenticated" );
    chain = new MockFilterChain();
    assertEquals( 403, run( new MockHttpServletRequest(), chain ).getStatus() );
    assertNull( chain.getRequest() );
  }

  @Test
  public void anUnreadableStoreLeavesOnlyTheAuthorities() throws Exception {
    ServiceIdentities blind = new ServiceIdentities( () -> "Service Identity", u -> null, now::get );
    assertFalse( blind.is( "kiosk", List.of() ) );
    assertTrue( blind.is( "kiosk", List.of( new SimpleGrantedAuthority( "Service Identity" ) ) ) );
    assertFalse( blind.is( null, List.of() ) );
  }

  @Test
  public void theRoleNameIsASetting() {
    ServiceIdentities named = new ServiceIdentities( () -> "Kiosk Accounts", u -> List.of( "Kiosk Accounts" ), now::get );
    assertTrue( named.is( "wall", List.of() ) );
    assertFalse( identities.is( "wall", List.of() ) );
    assertEquals( "Service Identity", ServiceIdentities.DEFAULT_ROLE );
  }
}
