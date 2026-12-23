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



package org.pentaho.platform.web.http.filters;

import org.springframework.mock.web.MockFilterChain;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletRequest;
import jakarta.servlet.ServletResponse;
import org.junit.Before;
import org.junit.Test;
import org.springframework.mock.web.MockFilterConfig;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockServletContext;
import org.springframework.core.io.FileSystemResourceLoader;
import org.junit.Rule;
import org.junit.rules.TemporaryFolder;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletMapping;
import jakarta.servlet.http.HttpSession;
import jakarta.servlet.http.MappingMatch;

import java.io.File;
import java.nio.file.Files;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.spy;

public class PentahoAwareCharacterEncodingFilterTest {

  private static final String NEW_ENCODING = "win-1252";

  private PentahoAwareCharacterEncodingFilter filter;
  private HttpServletRequest request;
  private MockFilterConfig filterConfig;

  @Before
  public void setUp() {
    MockHttpServletRequest req = new MockHttpServletRequest();
    HttpSession session = req.getSession();
    MockServletContext ctx = (MockServletContext) session.getServletContext();
    ctx.addInitParameter( PentahoAwareCharacterEncodingFilter.INIT_PARAM_ENCODING, NEW_ENCODING );

    request = spy( req );
    doReturn( session ).when( request ).getSession( anyBoolean() );

    filterConfig = new MockFilterConfig();

    filter = new PentahoAwareCharacterEncodingFilter();
  }


  @Test
  public void doFilter_ignoreFlagIsSet() throws Exception {
    filterConfig.addInitParameter( "ignore", Boolean.TRUE.toString() );

    filter.init( filterConfig );
    filter.doFilter((ServletRequest) request, (ServletResponse) new MockHttpServletResponse(), (FilterChain) new MockFilterChain());

    assertEquals( NEW_ENCODING, request.getCharacterEncoding() );
  }

  @Test
  public void doFilter_ignoreFlagIsCleared_requestEncodingIsNull() throws Exception {
    filterConfig.addInitParameter( "ignore", Boolean.FALSE.toString() );

    request.setCharacterEncoding( null );

    filter.init( filterConfig );
    filter.doFilter((ServletRequest) request, (ServletResponse) new MockHttpServletResponse(), (FilterChain) new MockFilterChain());

    assertEquals( NEW_ENCODING, request.getCharacterEncoding() );
  }

  @Test
  public void doFilter_ignoreFlagIsCleared_requestEncodingNotNull() throws Exception {
    filterConfig.addInitParameter( "ignore", Boolean.FALSE.toString() );

    request.setCharacterEncoding( NEW_ENCODING );

    filter.init( filterConfig );
    filter.doFilter((ServletRequest) request, (ServletResponse) new MockHttpServletResponse(), (FilterChain) new MockFilterChain());

    assertEquals( NEW_ENCODING, request.getCharacterEncoding() );
  }

  @Test
  public void doFilter_noEncodingIsProvided() throws Exception {
    filterConfig.addInitParameter( "ignore", Boolean.FALSE.toString() );

    request.setCharacterEncoding( null );

    MockServletContext ctx = (MockServletContext) request.getSession().getServletContext();
    ctx.addInitParameter( PentahoAwareCharacterEncodingFilter.INIT_PARAM_ENCODING, "" );

    filter.init( filterConfig );
    filter.doFilter((ServletRequest) request, (ServletResponse) new MockHttpServletResponse(), (FilterChain) new MockFilterChain());

    assertEquals( PentahoAwareCharacterEncodingFilter.DEFAULT_CHAR_ENCODING, request.getCharacterEncoding() );
  }

  @Test
  public void aWorkersAddressGetsTheEncodingWithoutASession() throws Exception {
    MockHttpServletRequest req = new MockHttpServletRequest( "POST", "/plugin/studio-pipelines/api/v1/worker/runs/8f6d2c1e-5b7a-4e3d-9c2f-1a0b3c4d5e6f/claim" );
    req.setServletPath( "/plugin" );
    req.setPathInfo( "/studio-pipelines/api/v1/worker/runs/8f6d2c1e-5b7a-4e3d-9c2f-1a0b3c4d5e6f/claim" );
    ( (MockServletContext) req.getServletContext() ).addInitParameter( PentahoAwareCharacterEncodingFilter.INIT_PARAM_ENCODING, NEW_ENCODING );
    req.setCharacterEncoding( null );
    filter.init( filterConfig );
    filter.doFilter( req, new MockHttpServletResponse(), new MockFilterChain() );
    assertEquals( NEW_ENCODING, req.getCharacterEncoding() );
    assertNull( req.getSession( false ) );
  }

  @Test
  public void anyOtherAddressStillGetsItsSession() throws Exception {
    MockHttpServletRequest req = new MockHttpServletRequest( "POST", "/plugin/studio-pipelines/api/v1/runs" );
    req.setServletPath( "/plugin" );
    req.setPathInfo( "/studio-pipelines/api/v1/runs" );
    filter.init( filterConfig );
    filter.doFilter( req, new MockHttpServletResponse(), new MockFilterChain() );
    assertNotNull( req.getSession( false ) );
  }

  @Test
  public void theEmbedAddressesGetNoSessionButTheirNeighboursDo() throws Exception {
    // CWBA-715: Studio Dashboards embedded in another site; exactly these addresses
    for ( String a : new String[] { "view", "app.js", "app.css", "session", "refresh", "dashboard" } ) {
      MockHttpServletRequest req = new MockHttpServletRequest( "POST", "/plugin/studio-dashboards/api/embed/" + a );
      req.setServletPath( "/plugin" );
      req.setPathInfo( "/studio-dashboards/api/embed/" + a );
      filter.init( filterConfig );
      filter.doFilter( req, new MockHttpServletResponse(), new MockFilterChain() );
      assertNull( a, req.getSession( false ) );
    }
    for ( String a : new String[] { "authorize", "keys/rotate", "view/", "View", "appxjs", "session/x", "sessions", "",
      "dashboard/../x", "dashboard;x", "data", "members", "file" } ) {
      MockHttpServletRequest req = new MockHttpServletRequest( "POST", "/plugin/studio-dashboards/api/embed/" + a );
      req.setServletPath( "/plugin" );
      req.setPathInfo( "/studio-dashboards/api/embed/" + a );
      filter.init( filterConfig );
      filter.doFilter( req, new MockHttpServletResponse(), new MockFilterChain() );
      assertNotNull( a, req.getSession( false ) );
    }
    MockHttpServletRequest other = new MockHttpServletRequest( "POST", "/plugin/other/api/embed/session" );
    other.setServletPath( "/plugin" );
    other.setPathInfo( "/other/api/embed/session" );
    filter.init( filterConfig );
    filter.doFilter( other, new MockHttpServletResponse(), new MockFilterChain() );
    assertNotNull( other.getSession( false ) );
  }

  // CWBA-521: anonymous requests for the web app's own files get no session; everything else is as before

  @Rule
  public TemporaryFolder webapp = new TemporaryFolder();

  private MockHttpServletRequest fileRequest( String method, String path, MappingMatch match ) throws Exception {
    File root = webapp.getRoot();
    new File( root, "ping" ).mkdirs();
    new File( root, "js" ).mkdirs();
    Files.writeString( new File( root, "ping/alive.gif" ).toPath(), "GIF89a" );
    Files.writeString( new File( root, "js/dojo.js" ).toPath(), "//" );
    Files.writeString( new File( root, "webcontext.js" ).toPath(), "//" );
    MockServletContext ctx = new MockServletContext( "file:" + root.getAbsolutePath(), new FileSystemResourceLoader() );
    ctx.addInitParameter( PentahoAwareCharacterEncodingFilter.INIT_PARAM_ENCODING, NEW_ENCODING );
    MockHttpServletRequest req = new MockHttpServletRequest( ctx, method, path );
    req.setServletPath( match == MappingMatch.DEFAULT ? path : "/api" );
    req.setPathInfo( match == MappingMatch.DEFAULT ? null : path.substring( 4 ) );
    req.setHttpServletMapping( new HttpServletMapping() {
      @Override public String getMatchValue() {
        return "";
      }

      @Override public String getPattern() {
        return match == MappingMatch.DEFAULT ? "/" : "/api/*";
      }

      @Override public String getServletName() {
        return match == MappingMatch.DEFAULT ? "default" : "jaxrsEndpoint-spring";
      }

      @Override public MappingMatch getMappingMatch() {
        return match;
      }
    } );
    req.setCharacterEncoding( null );
    return req;
  }

  private MockHttpServletRequest filtered( MockHttpServletRequest req ) throws Exception {
    filter.init( filterConfig );
    filter.doFilter( req, new MockHttpServletResponse(), new MockFilterChain() );
    assertEquals( NEW_ENCODING, req.getCharacterEncoding() );
    return req;
  }

  @Test
  public void anAnonymousRequestForAFileOfTheWebAppGetsNoSession() throws Exception {
    assertNull( filtered( fileRequest( "GET", "/ping/alive.gif", MappingMatch.DEFAULT ) ).getSession( false ) );
    assertNull( filtered( fileRequest( "HEAD", "/js/dojo.js", MappingMatch.DEFAULT ) ).getSession( false ) );
  }

  @Test
  public void aRequestWithASessionOrCredentialsIsAsBefore() throws Exception {
    MockHttpServletRequest withSession = fileRequest( "GET", "/ping/alive.gif", MappingMatch.DEFAULT );
    withSession.setRequestedSessionId( "ABC" );
    assertNotNull( filtered( withSession ).getSession( false ) );
    MockHttpServletRequest basic = fileRequest( "GET", "/ping/alive.gif", MappingMatch.DEFAULT );
    basic.addHeader( "Authorization", "Basic eDp5" );
    assertNotNull( filtered( basic ).getSession( false ) );
  }

  @Test
  public void otherMethodsServletsAndAddressesStillGetTheirSession() throws Exception {
    // a POST, anything a servlet answers (sign-in, CSRF tokens, the API, plugin content), the login page, folders,
    // addresses with no file, and webcontext.js (written per session)
    assertNotNull( filtered( fileRequest( "POST", "/ping/alive.gif", MappingMatch.DEFAULT ) ).getSession( false ) );
    assertNotNull( filtered( fileRequest( "GET", "/api/csrf/token", MappingMatch.PATH ) ).getSession( false ) );
    assertNotNull( filtered( fileRequest( "GET", "/Login", MappingMatch.DEFAULT ) ).getSession( false ) );
    assertNotNull( filtered( fileRequest( "GET", "/js/", MappingMatch.DEFAULT ) ).getSession( false ) );
    assertNotNull( filtered( fileRequest( "GET", "/webcontext.js", MappingMatch.DEFAULT ) ).getSession( false ) );
    assertNotNull( filtered( fileRequest( "GET", "/js/../ping/alive.gif", MappingMatch.DEFAULT ) ).getSession( false ) );
  }
}
