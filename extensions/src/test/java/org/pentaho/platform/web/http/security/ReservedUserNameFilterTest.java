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
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/** CWBA-183: a request signed in under the repository admin's name is refused, however it signed in. */
public class ReservedUserNameFilterTest {

  private final ReservedUserNameFilter filter =
    new ReservedUserNameFilter( new ReservedUserNames( "pentahoRepoAdmin" ) );

  @After
  public void tearDown() {
    SecurityContextHolder.clearContext();
    PentahoSessionHolder.removeSession();
  }

  @Test
  public void refusesAnAuthenticationWithTheReservedName() throws Exception {
    SecurityContextHolder.getContext().setAuthentication(
      UsernamePasswordAuthenticationToken.authenticated( "PentahoRepoAdmin", null, List.of() ) );
    MockHttpServletRequest request = new MockHttpServletRequest( "GET", "/api/repo/files/children" );
    MockHttpSession httpSession = new MockHttpSession();
    request.setSession( httpSession );
    MockHttpServletResponse response = new MockHttpServletResponse();
    MockFilterChain chain = new MockFilterChain();

    filter.doFilter( request, response, chain );

    assertEquals( 403, response.getStatus() );
    assertNull( "the chain must not run", chain.getRequest() );
    assertNull( SecurityContextHolder.getContext().getAuthentication() );
    assertTrue( httpSession.isInvalid() );
  }

  @Test
  public void refusesAPentahoSessionWithTheReservedName() throws Exception {
    // e.g. a trusted proxy's header, which names the Pentaho session directly
    StandaloneSession session = new StandaloneSession( "pentahoRepoAdmin" );
    session.setAuthenticated( "pentahoRepoAdmin" );
    PentahoSessionHolder.setSession( session );
    MockHttpServletResponse response = new MockHttpServletResponse();
    MockFilterChain chain = new MockFilterChain();

    filter.doFilter( new MockHttpServletRequest(), response, chain );

    assertEquals( 403, response.getStatus() );
    assertNull( chain.getRequest() );
  }

  @Test
  public void letsOtherUsersAndAnonymousThrough() throws Exception {
    for ( String name : new String[] { "suzy", null } ) {
      SecurityContextHolder.clearContext();
      if ( name != null ) {
        SecurityContextHolder.getContext().setAuthentication(
          UsernamePasswordAuthenticationToken.authenticated( name, null, List.of() ) );
      }
      MockHttpServletResponse response = new MockHttpServletResponse();
      MockFilterChain chain = new MockFilterChain();
      filter.doFilter( new MockHttpServletRequest(), response, chain );
      assertEquals( 200, response.getStatus() );
      assertNotNull( chain.getRequest() );
    }
  }
}
