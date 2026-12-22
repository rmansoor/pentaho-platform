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

package org.pentaho.platform.web.http.filters;

import jakarta.servlet.FilterChain;
import jakarta.servlet.http.HttpServletResponse;
import org.junit.Before;
import org.junit.Test;
import org.springframework.mock.web.MockFilterConfig;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.lang.reflect.Method;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class FrameAncestorsFilterTest {

  private static final String DASHBOARD_POLICY = "frame-ancestors 'self' https://portal.example.com";

  private FrameAncestorsFilter filter;
  private MockHttpServletResponse response;

  @Before
  public void setUp() {
    filter = new FrameAncestorsFilter();
    filter.init( new MockFilterConfig() );
    response = new MockHttpServletResponse();
  }

  private void run( FilterChain chain ) throws Exception {
    filter.doFilter( new MockHttpServletRequest( "GET", "/Login" ), response, chain );
  }

  @Test
  public void aNormalPageGetsBothDefaults() throws Exception {
    run( ( req, res ) -> res.getWriter().write( "<html></html>" ) );
    assertEquals( List.of( "frame-ancestors 'self'" ), response.getHeaders( FrameAncestorsFilter.CSP ) );
    assertEquals( "SAMEORIGIN", response.getHeader( FrameAncestorsFilter.XFO ) );
  }

  @Test
  public void aResponseWithNoBodyErrorOrRedirectGetsThemToo() throws Exception {
    run( ( req, res ) -> ( (HttpServletResponse) res ).setStatus( 304 ) );
    assertEquals( "frame-ancestors 'self'", response.getHeader( FrameAncestorsFilter.CSP ) );

    response = new MockHttpServletResponse();
    run( ( req, res ) -> ( (HttpServletResponse) res ).sendError( 401 ) );
    assertEquals( "frame-ancestors 'self'", response.getHeader( FrameAncestorsFilter.CSP ) );

    response = new MockHttpServletResponse();
    run( ( req, res ) -> ( (HttpServletResponse) res ).sendRedirect( "/pentaho/oauth2/authorization/keycloak" ) );
    assertEquals( "frame-ancestors 'self'", response.getHeader( FrameAncestorsFilter.CSP ) );
    assertEquals( "SAMEORIGIN", response.getHeader( FrameAncestorsFilter.XFO ) );
  }

  @Test
  public void aPageWithItsOwnFramePolicyKeepsOnlyThatOne() throws Exception {
    // as the Studio Dashboards view does it: addHeader, found by reflection, before writing
    run( ( req, res ) -> {
      try {
        Method add = res.getClass().getMethod( "addHeader", String.class, String.class );
        add.invoke( res, "Content-Security-Policy", DASHBOARD_POLICY );
      } catch ( ReflectiveOperationException e ) {
        throw new AssertionError( e );
      }
      res.getWriter().write( "<html></html>" );
    } );
    assertEquals( List.of( DASHBOARD_POLICY ), response.getHeaders( FrameAncestorsFilter.CSP ) );
    assertNull( response.getHeader( FrameAncestorsFilter.XFO ) );
  }

  @Test
  public void anotherContentSecurityPolicyStaysBesideTheDefault() throws Exception {
    String icon = "default-src 'none'; style-src 'unsafe-inline'; sandbox";
    run( ( req, res ) -> {
      ( (HttpServletResponse) res ).setHeader( "Content-Security-Policy", icon );
      res.getOutputStream().write( 1 );
    } );
    List<String> policies = response.getHeaders( FrameAncestorsFilter.CSP );
    assertEquals( 2, policies.size() );
    assertTrue( policies.contains( icon ) );
    assertTrue( policies.contains( "frame-ancestors 'self'" ) );
  }

  @Test
  public void aResetStartsOver() throws Exception {
    run( ( req, res ) -> {
      res.getWriter();
      res.reset();
      res.getWriter().write( "again" );
    } );
    assertEquals( List.of( "frame-ancestors 'self'" ), response.getHeaders( FrameAncestorsFilter.CSP ) );
  }

  @Test
  public void otherAllowedSourcesDropXFrameOptions() throws Exception {
    MockFilterConfig config = new MockFilterConfig();
    config.addInitParameter( "frame-ancestors", "'self' https://intranet.example.com;\r\nscript-src *" );
    filter.init( config );
    run( ( req, res ) -> res.getWriter().write( "x" ) );
    assertEquals( "frame-ancestors 'self' https://intranet.example.com script-src *",
      response.getHeader( FrameAncestorsFilter.CSP ) );
    assertNull( response.getHeader( FrameAncestorsFilter.XFO ) );
  }
}
