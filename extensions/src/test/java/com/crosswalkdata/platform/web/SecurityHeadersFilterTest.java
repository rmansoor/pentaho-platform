/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.platform.web;

import jakarta.servlet.FilterChain;
import jakarta.servlet.http.HttpServletResponse;
import org.junit.Before;
import org.junit.Test;
import org.springframework.mock.web.MockFilterConfig;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class SecurityHeadersFilterTest {

  private SecurityHeadersFilter filter;
  private MockHttpServletResponse response;

  @Before
  public void setUp() {
    filter = new SecurityHeadersFilter();
    filter.init( new MockFilterConfig() );
    response = new MockHttpServletResponse();
  }

  private static MockHttpServletRequest get( String path ) {
    MockHttpServletRequest req = new MockHttpServletRequest( "GET", "/pentaho" + path );
    req.setContextPath( "/pentaho" );
    return req;
  }

  private MockHttpServletResponse run( MockHttpServletRequest req, FilterChain chain ) throws Exception {
    response = new MockHttpServletResponse();
    filter.doFilter( req, response, chain );
    return response;
  }

  private static FilterChain json() {
    return ( req, res ) -> {
      res.setContentType( "application/json;charset=UTF-8" );
      res.getWriter().write( "{}" );
    };
  }

  @Test
  public void everyResponseGetsNosniffAndReferrerPolicy() throws Exception {
    run( get( "/content/whatever.js" ), ( req, res ) -> {
      res.setContentType( "text/javascript" );
      res.getWriter().write( "x" );
    } );
    assertEquals( "nosniff", response.getHeader( SecurityHeadersFilter.NOSNIFF ) );
    assertEquals( "same-origin", response.getHeader( SecurityHeadersFilter.REFERRER ) );
    assertNull( "static files keep their own caching", response.getHeader( SecurityHeadersFilter.CACHE_CONTROL ) );
  }

  @Test
  public void noFrameOrContentSecurityHeaders() throws Exception {
    run( get( "/Login" ), ( req, res ) -> res.getWriter().write( "<html></html>" ) );
    assertNull( response.getHeader( "X-Frame-Options" ) );
    assertNull( response.getHeader( "Content-Security-Policy" ) );
  }

  @Test
  public void hstsOnlyOverHttps() throws Exception {
    run( get( "/Login" ), ( req, res ) -> res.getWriter().write( "x" ) );
    assertNull( response.getHeader( SecurityHeadersFilter.HSTS ) );

    MockHttpServletRequest secure = get( "/Login" );
    secure.setSecure( true );
    run( secure, ( req, res ) -> res.getWriter().write( "x" ) );
    assertEquals( "max-age=31536000", response.getHeader( SecurityHeadersFilter.HSTS ) );
  }

  @Test
  public void hstsSettings() throws Exception {
    MockFilterConfig config = new MockFilterConfig();
    config.addInitParameter( "hsts-max-age", "600" );
    config.addInitParameter( "hsts-include-subdomains", "true" );
    filter.init( config );
    MockHttpServletRequest secure = get( "/Home" );
    secure.setSecure( true );
    run( secure, ( req, res ) -> res.getWriter().write( "x" ) );
    assertEquals( "max-age=600; includeSubDomains", response.getHeader( SecurityHeadersFilter.HSTS ) );

    config = new MockFilterConfig();
    config.addInitParameter( "hsts-max-age", "0" );
    filter = new SecurityHeadersFilter();
    filter.init( config );
    run( secure, ( req, res ) -> res.getWriter().write( "x" ) );
    assertNull( response.getHeader( SecurityHeadersFilter.HSTS ) );
  }

  @Test
  public void signInPagesAreNotStored() throws Exception {
    for ( String path : List.of( "/Login", "/j_spring_security_check", "/Logout", "/Login;jsessionid=abc" ) ) {
      run( get( path ), ( req, res ) -> res.getWriter().write( "<html></html>" ) );
      assertEquals( path, "no-store", response.getHeader( SecurityHeadersFilter.CACHE_CONTROL ) );
      assertEquals( path, "no-cache", response.getHeader( SecurityHeadersFilter.PRAGMA ) );
    }
    run( get( "/j_spring_security_check" ), ( req, res ) -> ( (HttpServletResponse) res ).sendRedirect( "/pentaho/Home" ) );
    assertEquals( "the sign-in redirect too", "no-store", response.getHeader( SecurityHeadersFilter.CACHE_CONTROL ) );
  }

  @Test
  public void apiDataIsNotStored() throws Exception {
    run( get( "/api/userrolelist/roles" ), json() );
    assertEquals( "no-store", response.getHeader( SecurityHeadersFilter.CACHE_CONTROL ) );
    run( get( "/plugin/studio-reporting/api/reports" ), json() );
    assertEquals( "no-store", response.getHeader( SecurityHeadersFilter.CACHE_CONTROL ) );
    run( get( "/api/repo/files/tree" ), ( req, res ) -> {
      res.setContentType( "application/xml" );
      res.getOutputStream().write( "<a/>".getBytes() );
    } );
    assertEquals( "no-store", response.getHeader( SecurityHeadersFilter.CACHE_CONTROL ) );
  }

  @Test
  public void apiFilesAndImagesKeepTheirCaching() throws Exception {
    run( get( "/api/repos/studio-reporting/web/app.js" ), ( req, res ) -> {
      res.setContentType( "text/javascript" );
      res.getWriter().write( "x" );
    } );
    assertNull( response.getHeader( SecurityHeadersFilter.CACHE_CONTROL ) );
    run( get( "/api/connectors/icon" ), ( req, res ) -> {
      res.setContentType( "image/png" );
      res.getOutputStream().write( 1 );
    } );
    assertNull( response.getHeader( SecurityHeadersFilter.CACHE_CONTROL ) );
    run( get( "/content/data.json" ), json() );
    assertNull( "not an API path", response.getHeader( SecurityHeadersFilter.CACHE_CONTROL ) );
  }

  @Test
  public void aHeaderThePageSetIsKept() throws Exception {
    run( get( "/api/console/bootstrap" ), ( req, res ) -> {
      HttpServletResponse r = (HttpServletResponse) res;
      r.setHeader( "Cache-Control", "private, max-age=60" );
      r.setHeader( "Referrer-Policy", "no-referrer" );
      r.setHeader( "X-Content-Type-Options", "nosniff" );
      r.setContentType( "application/json" );
      r.getWriter().write( "{}" );
    } );
    assertEquals( List.of( "private, max-age=60" ), response.getHeaders( SecurityHeadersFilter.CACHE_CONTROL ) );
    assertNull( response.getHeader( SecurityHeadersFilter.PRAGMA ) );
    assertEquals( List.of( "no-referrer" ), response.getHeaders( SecurityHeadersFilter.REFERRER ) );
    assertEquals( List.of( "nosniff" ), response.getHeaders( SecurityHeadersFilter.NOSNIFF ) );
  }

  @Test
  public void aResponseWithNoBodyOrAnErrorGetsThemToo() throws Exception {
    run( get( "/Home" ), ( req, res ) -> ( (HttpServletResponse) res ).setStatus( 304 ) );
    assertEquals( "nosniff", response.getHeader( SecurityHeadersFilter.NOSNIFF ) );
    run( get( "/api/system/missing" ), ( req, res ) -> ( (HttpServletResponse) res ).sendError( 404 ) );
    assertEquals( "nosniff", response.getHeader( SecurityHeadersFilter.NOSNIFF ) );
    assertEquals( "same-origin", response.getHeader( SecurityHeadersFilter.REFERRER ) );
  }

  @Test
  public void aCommittedResponseIsLeftAlone() throws Exception {
    run( get( "/Home" ), ( req, res ) -> {
      ( (MockHttpServletResponse) ( (SecurityHeadersFilter.HeadersResponse) res ).getResponse() ).setCommitted( true );
    } );
    assertFalse( response.containsHeader( SecurityHeadersFilter.NOSNIFF ) );
  }

  @Test
  public void resetStartsOver() throws Exception {
    run( get( "/Login" ), ( req, res ) -> {
      res.getWriter().write( "x" );
      res.reset();
      res.getWriter().write( "y" );
    } );
    assertEquals( "nosniff", response.getHeader( SecurityHeadersFilter.NOSNIFF ) );
    assertEquals( "no-store", response.getHeader( SecurityHeadersFilter.CACHE_CONTROL ) );
  }

  @Test
  public void dataTypes() {
    assertTrue( SecurityHeadersFilter.isData( "application/json" ) );
    assertTrue( SecurityHeadersFilter.isData( "application/problem+json; charset=UTF-8" ) );
    assertTrue( SecurityHeadersFilter.isData( "TEXT/XML" ) );
    assertTrue( SecurityHeadersFilter.isData( "application/atom+xml" ) );
    assertFalse( SecurityHeadersFilter.isData( "text/html" ) );
    assertFalse( SecurityHeadersFilter.isData( "application/octet-stream" ) );
    assertFalse( SecurityHeadersFilter.isData( null ) );
  }
}
