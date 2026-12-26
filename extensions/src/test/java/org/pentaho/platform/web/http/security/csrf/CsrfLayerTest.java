/* Copyright (c) 2026 CrossWalk Data. All rights reserved. */

package org.pentaho.platform.web.http.security.csrf;

import jakarta.servlet.http.HttpServletResponse;
import jakarta.ws.rs.core.Response;
import org.junit.Before;
import org.junit.Test;
import org.pentaho.platform.web.http.security.matcher.OrRequestMatcher;
import org.pentaho.platform.web.http.security.matcher.RegexRequestMatcher;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.mock.web.MockMultipartHttpServletRequest;

import java.util.Arrays;
import java.util.Collections;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class CsrfLayerTest {

  private static final String PROTECTED_URL = "http://localhost:8080/pentaho/api/repo/files/import";
  private static final String UNPROTECTED_URL = "http://localhost:8080/pentaho/api/repo/files/tree";

  private AggregatedCsrfConfiguration configuration;
  private CsrfGateFilter gate;
  private CsrfTokenResource resource;

  @Before
  public void setUp() {
    configuration = new AggregatedCsrfConfiguration();
    configuration.setEnabled( true );
    configuration.setRequestSetConfigurations( Collections.singletonList( set( new OrRequestMatcher( Arrays.asList(
      new RegexRequestMatcher( "^/api/repo/files/import\\b.*", "POST" ),
      new RegexRequestMatcher( "^/api/system/refresh/metadata\\b.*", "GET" ) ) ) ) ) );
    gate = new CsrfGateFilter( configuration );
    resource = new CsrfTokenResource( configuration );
  }

  private static CsrfRequestSetConfiguration set( org.pentaho.platform.web.http.security.matcher.HttpRequestMatcher m ) {
    return new CsrfRequestSetConfigurationBean( m );
  }

  static MockHttpServletRequest request( String method, String path, MockHttpSession session ) {
    MockHttpServletRequest request = new MockHttpServletRequest( method, "/pentaho" + path );
    request.setContextPath( "/pentaho" );
    request.setServerName( "localhost" );
    request.setServerPort( 8080 );
    if ( session != null ) {
      request.setSession( session );
    }
    return request;
  }

  /** Runs the gate; returns the response. */
  private MockHttpServletResponse run( MockHttpServletRequest request ) throws Exception {
    MockHttpServletResponse response = new MockHttpServletResponse();
    gate.doFilter( request, response, new MockFilterChain() );
    return response;
  }

  private boolean passed( MockHttpServletResponse response ) {
    return response.getStatus() == 200;
  }

  /** Gets the token the way a client does, in the given session. */
  private Response fetchToken( String url, MockHttpSession session ) {
    return resource.getToken( url, request( "GET", "/api/csrf/token", session ), new MockHttpServletResponse() );
  }

  @Test
  public void testProtectionOffLetsProtectedPostPassAndGivesNoToken() throws Exception {
    configuration.setEnabled( false );

    assertTrue( passed( run( request( "POST", "/api/repo/files/import", null ) ) ) );

    Response response = fetchToken( PROTECTED_URL, new MockHttpSession() );
    assertEquals( 204, response.getStatus() );
    assertNull( response.getHeaderString( "X-CSRF-TOKEN" ) );
  }

  @Test
  public void testProtectedPostWithoutTokenIsRefused() throws Exception {
    MockHttpServletResponse response = run( request( "POST", "/api/repo/files/import", new MockHttpSession() ) );
    assertEquals( 403, response.getStatus() );
    assertEquals( CsrfGateFilter.REFUSAL_BODY, response.getContentAsString() );
    assertEquals( "no-store", response.getHeader( "Cache-Control" ) );
  }

  @Test
  public void testProtectedPostWithoutTokenIsRefusedWhateverFormTheRawPathTakes() throws Exception {
    configuration.setRequestSetConfigurations( Collections.singletonList( set(
      new RegexRequestMatcher( "^/api/theme/set\\b.*", "POST" ) ) ) );
    gate = new CsrfGateFilter( configuration );

    for ( String raw : new String[] { "/api/theme;x=1/set", "//api/theme/set", "/api/./theme/set", "/api/%74heme/set" } ) {
      // as the container dispatches it: raw request URI, normalized servlet path
      MockHttpServletRequest dispatched = request( "POST", raw, new MockHttpSession() );
      dispatched.setServletPath( "/api" );
      dispatched.setPathInfo( "/theme/set" );
      assertEquals( raw, 403, run( dispatched ).getStatus() );

      // without servlet mapping information, the raw path is normalized before matching
      assertEquals( raw, 403, run( request( "POST", raw, new MockHttpSession() ) ).getStatus() );
    }
  }

  @Test
  public void testProtectedPostWithoutSessionIsRefused() throws Exception {
    assertEquals( 403, run( request( "POST", "/api/repo/files/import", null ) ).getStatus() );
  }

  @Test
  public void testProtectedPostWithWrongTokenIsRefused() throws Exception {
    MockHttpSession session = new MockHttpSession();
    assertEquals( 200, fetchToken( PROTECTED_URL, session ).getStatus() );

    MockHttpServletRequest request = request( "POST", "/api/repo/files/import", session );
    request.addHeader( "X-CSRF-TOKEN", "not-the-token" );
    assertEquals( 403, run( request ).getStatus() );
  }

  @Test
  public void testTokenDifferingOnlyInItsLastCharacterIsRefused() throws Exception {
    MockHttpSession session = new MockHttpSession();
    String token = fetchToken( PROTECTED_URL, session ).getHeaderString( "X-CSRF-TOKEN" );
    String almost = token.substring( 0, token.length() - 1 ) + ( token.endsWith( "a" ) ? "b" : "a" );

    MockHttpServletRequest request = request( "POST", "/api/repo/files/import", session );
    request.addHeader( "X-CSRF-TOKEN", almost );
    assertEquals( 403, run( request ).getStatus() );
  }

  @Test
  public void testTokensAreComparedWholly() {
    assertTrue( CsrfGateFilter.equalsConstantTime( "abc", "abc" ) );
    assertFalse( CsrfGateFilter.equalsConstantTime( "abc", "abd" ) );
    assertFalse( CsrfGateFilter.equalsConstantTime( "abc", "ab" ) );
    assertFalse( CsrfGateFilter.equalsConstantTime( "abc", null ) );
    assertFalse( CsrfGateFilter.equalsConstantTime( null, "abc" ) );
  }

  @Test
  public void testTokenInHeaderPasses() throws Exception {
    MockHttpSession session = new MockHttpSession();
    Response token = fetchToken( PROTECTED_URL, session );

    MockHttpServletRequest request = request( "POST", "/api/repo/files/import", session );
    request.addHeader( token.getHeaderString( "X-CSRF-HEADER" ), token.getHeaderString( "X-CSRF-TOKEN" ) );
    assertTrue( passed( run( request ) ) );
  }

  @Test
  public void testTokenInFormParameterPasses() throws Exception {
    MockHttpSession session = new MockHttpSession();
    Response token = fetchToken( PROTECTED_URL, session );

    MockHttpServletRequest request = request( "POST", "/api/repo/files/import", session );
    request.setContentType( "application/x-www-form-urlencoded" );
    request.addParameter( token.getHeaderString( "X-CSRF-PARAM" ), token.getHeaderString( "X-CSRF-TOKEN" ) );
    assertTrue( passed( run( request ) ) );
  }

  @Test
  public void testTokenInMultipartParameterPasses() throws Exception {
    MockHttpSession session = new MockHttpSession();
    Response token = fetchToken( PROTECTED_URL, session );

    MockMultipartHttpServletRequest request = new MockMultipartHttpServletRequest();
    request.setMethod( "POST" );
    request.setContextPath( "/pentaho" );
    request.setRequestURI( "/pentaho/api/repo/files/import" );
    request.setSession( session );
    request.setContentType( "multipart/form-data; boundary=x" );
    request.addParameter( token.getHeaderString( "X-CSRF-PARAM" ), token.getHeaderString( "X-CSRF-TOKEN" ) );
    assertTrue( passed( run( request ) ) );
  }

  @Test
  public void testUnprotectedPathOrMethodPassesWithoutToken() throws Exception {
    assertTrue( passed( run( request( "POST", "/api/repo/files/tree", null ) ) ) );
    assertTrue( passed( run( request( "GET", "/api/repo/files/import", null ) ) ) );
    assertTrue( passed( run( request( "POST", "/api/system/refresh/metadata", null ) ) ) );
  }

  @Test
  public void testProtectedGetNeedsToken() throws Exception {
    assertEquals( 403, run( request( "GET", "/api/system/refresh/metadata", null ) ).getStatus() );
  }

  @Test
  public void testEndpointJudgesTheProbedUrlNotItsOwnServletPath() {
    // the token request as the container dispatches it: its own servlet path is the token endpoint
    MockHttpServletRequest tokenRequest = request( "GET", "/api/csrf/token", new MockHttpSession() );
    tokenRequest.setServletPath( "/api" );
    tokenRequest.setPathInfo( "/csrf/token" );

    Response response = resource.getToken( PROTECTED_URL, tokenRequest, new MockHttpServletResponse() );
    assertEquals( 200, response.getStatus() );
    assertNotNull( response.getHeaderString( "X-CSRF-TOKEN" ) );

    assertEquals( 204, resource.getToken( UNPROTECTED_URL, tokenRequest, new MockHttpServletResponse() ).getStatus() );
  }

  @Test
  public void testEndpointGivesTokenForProtectedUrl() {
    MockHttpSession session = new MockHttpSession();
    Response response = fetchToken( PROTECTED_URL, session );

    assertEquals( 200, response.getStatus() );
    assertEquals( "X-CSRF-TOKEN", response.getHeaderString( "X-CSRF-HEADER" ) );
    assertEquals( "_csrf", response.getHeaderString( "X-CSRF-PARAM" ) );
    assertNotNull( response.getHeaderString( "X-CSRF-TOKEN" ) );
    assertEquals( "no-store", response.getHeaderString( "Cache-Control" ) );

    // the same session gets the same token
    assertEquals( response.getHeaderString( "X-CSRF-TOKEN" ),
      fetchToken( PROTECTED_URL, session ).getHeaderString( "X-CSRF-TOKEN" ) );
  }

  @Test
  public void testEndpointCreatesTheSession() {
    MockHttpServletRequest request = request( "GET", "/api/csrf/token", null );
    Response response = resource.getToken( PROTECTED_URL, request, new MockHttpServletResponse() );
    assertEquals( 200, response.getStatus() );
    assertNotNull( request.getSession( false ) );
  }

  @Test
  public void testEndpointGivesNoTokenForOtherUrls() {
    for ( String url : new String[] {
      UNPROTECTED_URL,
      "http://other.example.com:8080/pentaho/api/repo/files/import",
      "http://localhost:9090/pentaho/api/repo/files/import",
      "https://localhost:8080/pentaho/api/repo/files/import",
      "http://localhost:8080/other/api/repo/files/import" } ) {

      Response response = fetchToken( url, new MockHttpSession() );
      assertEquals( url, 204, response.getStatus() );
      assertNull( url, response.getHeaderString( "X-CSRF-TOKEN" ) );
      assertEquals( "no-store", response.getHeaderString( "Cache-Control" ) );
    }
  }

  @Test
  public void testEndpointGivesBadRequestWithoutUrl() {
    assertEquals( 400, fetchToken( null, new MockHttpSession() ).getStatus() );
    assertEquals( 400, fetchToken( " ", new MockHttpSession() ).getStatus() );
    assertEquals( 400, fetchToken( "/api/repo/files/import", new MockHttpSession() ).getStatus() );
  }

  @Test
  public void testPluginRequestSetIsHonoured() throws Exception {
    configuration.setRequestSetConfigurations( Arrays.asList(
      configuration.getRequestSetConfigurations().get( 0 ),
      set( new RegexRequestMatcher( "^/plugin/demo/save\\b.*", "POST" ) ) ) );

    assertEquals( 403, run( request( "POST", "/plugin/demo/save", new MockHttpSession() ) ).getStatus() );
    assertEquals( 200, fetchToken( "http://localhost:8080/pentaho/plugin/demo/save", new MockHttpSession() )
      .getStatus() );
  }

  @Test
  public void testDisabledRequestSetProtectsNothing() throws Exception {
    CsrfRequestSetConfigurationBean disabled = new CsrfRequestSetConfigurationBean(
      new RegexRequestMatcher( "^/plugin/demo/save\\b.*", "POST" ) );
    disabled.setEnabled( false );
    configuration.setRequestSetConfigurations( Collections.singletonList( disabled ) );

    assertTrue( passed( run( request( "POST", "/plugin/demo/save", null ) ) ) );
    assertEquals( 204, fetchToken( "http://localhost:8080/pentaho/plugin/demo/save", null ).getStatus() );
  }

  @Test
  public void testIsProtectedIsFalseWithNoSets() {
    configuration.setRequestSetConfigurations( null );
    assertFalse( configuration.isProtected( request( "POST", "/api/repo/files/import", null ) ) );
  }

  @Test
  public void testRefusalStatusIsForbidden() throws Exception {
    assertEquals( HttpServletResponse.SC_FORBIDDEN,
      run( request( "POST", "/api/repo/files/import", new MockHttpSession() ) ).getStatus() );
  }
}
