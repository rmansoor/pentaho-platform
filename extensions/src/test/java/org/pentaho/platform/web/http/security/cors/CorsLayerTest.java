/* Copyright (c) 2026 CrossWalk Data. All rights reserved. */

package org.pentaho.platform.web.http.security.cors;

import org.junit.Test;
import org.pentaho.platform.web.http.security.matcher.AllRequestMatcher;
import org.pentaho.platform.web.http.security.matcher.RegexRequestMatcher;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.http.HttpHeaders;

import java.util.Arrays;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class CorsLayerTest {

  private static final String ORIGIN = "http://other.example.com";

  private static CorsRequestSetConfigurationBean root( boolean enabled, boolean isAbstract ) {
    CorsRequestSetConfigurationBean root = new CorsRequestSetConfigurationBean();
    root.setName( AggregatedCorsConfiguration.ROOT_NAME );
    root.setRequestMatcher( new AllRequestMatcher() );
    root.setEnabled( enabled );
    root.setAbstract( isAbstract );
    root.setAllowedOrigins( ORIGIN );
    root.setAllowedMethods( "GET,HEAD,POST" );
    root.setAllowCredentials( true );
    root.setAllowedHeaders( "CONTENT-TYPE,X-CSRF-TOKEN" );
    root.setExposedHeaders( "" );
    return root;
  }

  private static CorsRequestSetFilter filter( CorsRequestSetConfiguration... sets ) {
    AggregatedCorsConfiguration aggregate = new AggregatedCorsConfiguration();
    aggregate.setRequestSetConfigurations( Arrays.asList( sets ) );
    return new CorsRequestSetFilter( aggregate );
  }

  private static MockHttpServletRequest get( String path ) {
    MockHttpServletRequest request = new MockHttpServletRequest( "GET", path );
    request.setServerName( "server.example.com" );
    request.addHeader( HttpHeaders.ORIGIN, ORIGIN );
    return request;
  }

  private static MockHttpServletRequest preflight( String path, String method, String headers ) {
    MockHttpServletRequest request = new MockHttpServletRequest( "OPTIONS", path );
    request.setServerName( "server.example.com" );
    request.addHeader( HttpHeaders.ORIGIN, ORIGIN );
    request.addHeader( HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, method );
    if ( headers != null ) {
      request.addHeader( HttpHeaders.ACCESS_CONTROL_REQUEST_HEADERS, headers );
    }
    return request;
  }

  private static MockHttpServletResponse run( CorsRequestSetFilter filter, MockHttpServletRequest request )
    throws Exception {
    MockHttpServletResponse response = new MockHttpServletResponse();
    filter.doFilter( request, response, new MockFilterChain() );
    return response;
  }

  @Test
  public void testCorsOffAddsNoHeaders() throws Exception {
    MockHttpServletResponse response = run( filter( root( false, false ) ), get( "/api/x" ) );

    assertEquals( 200, response.getStatus() );
    assertNull( response.getHeader( HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN ) );
    assertNull( response.getHeader( HttpHeaders.ACCESS_CONTROL_ALLOW_CREDENTIALS ) );
  }

  @Test
  public void testCorsOffRejectsPreflight() throws Exception {
    MockHttpServletResponse response =
      run( filter( root( false, false ) ), preflight( "/api/x", "GET", null ) );

    assertEquals( 403, response.getStatus() );
    assertNull( response.getHeader( HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN ) );
  }

  @Test
  public void testCorsOnPreflightAndActualRequest() throws Exception {
    CorsRequestSetFilter filter = filter( root( true, false ) );

    MockHttpServletResponse preflight = run( filter, preflight( "/api/x", "POST", "content-type" ) );
    assertEquals( 200, preflight.getStatus() );
    assertEquals( ORIGIN, preflight.getHeader( HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN ) );
    assertEquals( "GET,HEAD,POST", preflight.getHeader( HttpHeaders.ACCESS_CONTROL_ALLOW_METHODS ) );
    assertEquals( "content-type", preflight.getHeader( HttpHeaders.ACCESS_CONTROL_ALLOW_HEADERS ) );
    assertEquals( "true", preflight.getHeader( HttpHeaders.ACCESS_CONTROL_ALLOW_CREDENTIALS ) );

    MockHttpServletResponse actual = run( filter, get( "/api/x" ) );
    assertEquals( 200, actual.getStatus() );
    assertEquals( ORIGIN, actual.getHeader( HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN ) );
    assertEquals( "true", actual.getHeader( HttpHeaders.ACCESS_CONTROL_ALLOW_CREDENTIALS ) );
  }

  @Test
  public void testOriginNotAllowedIsRejected() throws Exception {
    MockHttpServletRequest request = get( "/api/x" );
    request.removeHeader( HttpHeaders.ORIGIN );
    request.addHeader( HttpHeaders.ORIGIN, "http://evil.example.com" );

    MockHttpServletResponse response = run( filter( root( true, false ) ), request );

    assertEquals( 403, response.getStatus() );
    assertNull( response.getHeader( HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN ) );
  }

  @Test
  public void testAbstractRootOnlyAllowsPathsOfChildSets() throws Exception {
    CorsRequestSetConfigurationBean child = new CorsRequestSetConfigurationBean();
    child.setName( "child" );
    child.setRequestMatcher( new RegexRequestMatcher( "^/api/child\\b.*", "" ) );
    child.setAllowedMethods( "GET" );
    child.setExposedHeaders( "X-A" );

    CorsRequestSetFilter filter = filter( root( true, true ), child );

    MockHttpServletResponse outside = run( filter, get( "/api/other" ) );
    assertNull( outside.getHeader( HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN ) );

    MockHttpServletResponse inside = run( filter, get( "/api/child/x" ) );
    // Origin, credentials come from the root; exposed headers from the child.
    assertEquals( ORIGIN, inside.getHeader( HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN ) );
    assertEquals( "true", inside.getHeader( HttpHeaders.ACCESS_CONTROL_ALLOW_CREDENTIALS ) );
    assertEquals( "X-A", inside.getHeader( HttpHeaders.ACCESS_CONTROL_EXPOSE_HEADERS ) );

    // Methods are the child's, headers are inherited.
    MockHttpServletResponse preflight = run( filter, preflight( "/api/child/x", "GET", "x-csrf-token" ) );
    assertEquals( "GET", preflight.getHeader( HttpHeaders.ACCESS_CONTROL_ALLOW_METHODS ) );
    assertEquals( "x-csrf-token", preflight.getHeader( HttpHeaders.ACCESS_CONTROL_ALLOW_HEADERS ) );

    MockHttpServletResponse notAllowedMethod = run( filter, preflight( "/api/child/x", "POST", null ) );
    assertEquals( 403, notAllowedMethod.getStatus() );
  }

  @Test
  public void testDisabledRootDisablesInheritingChildren() throws Exception {
    CorsRequestSetConfigurationBean child = new CorsRequestSetConfigurationBean();
    child.setName( "child" );
    child.setRequestMatcher( new AllRequestMatcher() );

    MockHttpServletResponse response = run( filter( root( false, true ), child ), get( "/api/x" ) );
    assertNull( response.getHeader( HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN ) );
  }

  @Test
  public void testAggregateEnabledFollowsRoot() {
    AggregatedCorsConfiguration on = new AggregatedCorsConfiguration();
    on.setRequestSetConfigurations( Arrays.asList( root( true, true ) ) );
    AggregatedCorsConfiguration off = new AggregatedCorsConfiguration();
    off.setRequestSetConfigurations( Arrays.asList( root( false, true ) ) );

    assertTrue( on.isEnabled() );
    assertTrue( !off.isEnabled() );
    assertNotNull( on.getRequestSetConfigurations() );
  }
}
