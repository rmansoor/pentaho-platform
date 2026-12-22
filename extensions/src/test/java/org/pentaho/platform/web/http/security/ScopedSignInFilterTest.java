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
import org.pentaho.platform.engine.security.ScopedSignIn;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class ScopedSignInFilterTest {

  @After
  public void tearDown() {
    SecurityContextHolder.clearContext();
  }

  static MockHttpServletRequest request( String servletPath, String pathInfo, MockHttpSession session ) {
    MockHttpServletRequest r = new MockHttpServletRequest( "GET", "/pentaho" + servletPath + ( pathInfo == null ? "" : pathInfo ) );
    r.setContextPath( "/pentaho" );
    r.setServletPath( servletPath );
    r.setPathInfo( pathInfo );
    r.setSession( session );
    return r;
  }

  static void signIn( boolean scoped ) {
    UsernamePasswordAuthenticationToken a = UsernamePasswordAuthenticationToken.authenticated( "x", null, List.of() );
    if ( scoped ) {
      a.setDetails( Map.of( ScopedSignIn.DETAIL_SCOPE, ScopedSignIn.PLUGIN_MANAGER ) );
    }
    SecurityContextHolder.getContext().setAuthentication( a );
  }

  @Test
  public void aScriptIsRefusedOutsideThePluginManagerAndItsSessionEnds() throws Exception {
    for ( String[] p : new String[][] { { "/api", "/repos/files" }, { "/plugin", "/helix-sso/api/tokens" },
      { "/api", "/plugin-manager/v2/x" }, { "/Home", null }, { "/api", "/plugin-manager/v1/../../repos" } } ) {
      signIn( true );
      MockHttpSession session = new MockHttpSession();
      MockHttpServletResponse response = new MockHttpServletResponse();
      MockFilterChain chain = new MockFilterChain();
      new ScopedSignInFilter().doFilter( request( p[ 0 ], p[ 1 ], session ), response, chain );
      assertEquals( p[ 0 ] + p[ 1 ], 403, response.getStatus() );
      assertNull( chain.getRequest() );
      assertTrue( session.isInvalid() );
      assertNull( SecurityContextHolder.getContext().getAuthentication() );
    }
  }

  @Test
  public void aScriptPassesOnThePluginManagerAndPeoplePassEverywhere() throws Exception {
    signIn( true );
    MockFilterChain chain = new MockFilterChain();
    new ScopedSignInFilter().doFilter( request( "/api", "/plugin-manager/v1/installed", null ), new MockHttpServletResponse(), chain );
    assertNotNull( chain.getRequest() );

    signIn( false );
    chain = new MockFilterChain();
    new ScopedSignInFilter().doFilter( request( "/api", "/repos/files", null ), new MockHttpServletResponse(), chain );
    assertNotNull( chain.getRequest() );
  }

  private static int call( String scope, String method, String servletPath, String pathInfo ) throws Exception {
    UsernamePasswordAuthenticationToken a = UsernamePasswordAuthenticationToken.authenticated( "alice", null, List.of() );
    a.setDetails( Map.of( ScopedSignIn.DETAIL_SCOPE, scope, "helix.sso.scopes", List.of( scope ) ) );
    SecurityContextHolder.getContext().setAuthentication( a );
    MockHttpServletRequest r = request( servletPath, pathInfo, null );
    r.setMethod( method );
    MockHttpServletResponse response = new MockHttpServletResponse();
    MockFilterChain chain = new MockFilterChain();
    new ScopedSignInFilter().doFilter( r, response, chain );
    return chain.getRequest() == null ? response.getStatus() : 200;
  }

  /** CWBA-614: a token made for an external scheduler may run a schedule now and list schedules, nothing else. */
  @Test
  public void aRunNowTokenMayOnlyRunSchedulesAndListThem() throws Exception {
    String s = ScopedSignIn.SCHEDULER_RUN_NOW;
    assertEquals( 200, call( s, "POST", "/api", "/scheduler/jobs/run-now" ) );
    assertEquals( 200, call( s, "GET", "/api", "/scheduler/getJobs" ) );
    assertEquals( 200, call( s, "GET", "/api", "/scheduler/jobs" ) );
    assertEquals( 403, call( s, "GET", "/api", "/scheduler/jobs/run-now" ) );
    assertEquals( 403, call( s, "POST", "/api", "/scheduler/triggerNow" ) );
    assertEquals( 403, call( s, "POST", "/api", "/scheduler/job" ) );
    assertEquals( 403, call( s, "DELETE", "/api", "/scheduler/removeJob" ) );
    assertEquals( 403, call( s, "POST", "/api", "/scheduler/jobs/run-now/" ) );
    assertEquals( 403, call( s, "POST", "/api", "/scheduler/x/../jobs/run-now" ) );
    assertEquals( 403, call( s, "GET", "/api", "/repos/files" ) );
    assertEquals( 403, call( s, "GET", "/plugin", "/helix-sso/api/tokens" ) );
    assertEquals( 403, call( s, "POST", "/api", "/plugin-manager/v1/installed" ) );
    // a scope the server doesn't know is refused everywhere
    assertEquals( 403, call( "scheduler:run-now scheduler:other", "POST", "/api", "/scheduler/jobs/run-now" ) );
  }

  @Test
  public void thePluginManagersScopeDoesntReachTheScheduler() throws Exception {
    assertEquals( 403, call( ScopedSignIn.PLUGIN_MANAGER, "POST", "/api", "/scheduler/jobs/run-now" ) );
    assertEquals( 200, call( ScopedSignIn.PLUGIN_MANAGER, "POST", "/api", "/plugin-manager/v1/installed" ) );
  }
}
