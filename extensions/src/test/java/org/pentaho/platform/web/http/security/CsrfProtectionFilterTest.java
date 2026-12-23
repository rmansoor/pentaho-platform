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

import jakarta.servlet.FilterChain;
import org.junit.Before;
import org.junit.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.security.web.csrf.CsrfFilter;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/** CWBA-746: state-changing requests signed in by the session cookie need the session's token. */
public class CsrfProtectionFilterTest {

  private CsrfProtectionFilter filter;
  private MockHttpSession session;

  @Before
  public void setUp() {
    filter = new CsrfProtectionFilter();
    filter.setExemptPaths( "^/j_spring_security_check" );
    session = new MockHttpSession();
  }

  private MockHttpServletRequest request( String method, String path ) {
    MockHttpServletRequest r = new MockHttpServletRequest( method, "/pentaho" + path );
    r.setContextPath( "/pentaho" );
    r.setSession( session );
    r.setRequestedSessionId( session.getId() );
    r.setRequestedSessionIdFromCookie( true );
    return r;
  }

  /** The token as /api/csrf/token hands it out: from the request attribute this filter sets. */
  private String token() throws Exception {
    MockHttpServletRequest r = request( "GET", "/api/csrf/token" );
    filter.doFilter( r, new MockHttpServletResponse(), new MockFilterChain() );
    CsrfToken t = (CsrfToken) r.getAttribute( CsrfToken.class.getName() );
    assertNotNull( "the token endpoint's chain gets a token", t );
    assertEquals( "X-CSRF-TOKEN", t.getHeaderName() );
    return t.getToken();
  }

  private MockHttpServletResponse run( MockHttpServletRequest r, MockFilterChain chain ) throws Exception {
    MockHttpServletResponse res = new MockHttpServletResponse();
    filter.doFilter( r, res, chain );
    return res;
  }

  @Test
  public void aCookieSignedWriteWithoutTheTokenIsRefusedAndMarked() throws Exception {
    MockFilterChain chain = new MockFilterChain();
    MockHttpServletResponse res = run( request( "POST", "/api/repo/files/x" ), chain );
    assertEquals( 403, res.getStatus() );
    assertEquals( "true", res.getHeader( CsrfProtectionFilter.REJECTED_HEADER ) );
    assertNull( "nothing behind the filter ran", chain.getRequest() );
  }

  @Test
  public void everyStateChangingMethodIsChecked() throws Exception {
    for ( String m : new String[] { "POST", "PUT", "PATCH", "DELETE", "post" } ) {
      assertTrue( m, filter.requiresToken( request( m, "/plugin/any/api/thing" ) ) );
    }
    for ( String m : new String[] { "GET", "HEAD", "OPTIONS", "TRACE" } ) {
      assertFalse( m, filter.requiresToken( request( m, "/plugin/any/api/thing" ) ) );
    }
  }

  @Test
  public void theSessionTokenLetsItThroughInTheHeaderOrAsAParameter() throws Exception {
    String token = token();
    MockHttpServletRequest header = request( "PUT", "/api/repo/files/x" );
    header.addHeader( "X-CSRF-TOKEN", token );
    MockFilterChain chain = new MockFilterChain();
    assertEquals( 200, run( header, chain ).getStatus() );
    assertNotNull( chain.getRequest() );

    MockHttpServletRequest form = request( "POST", "/api/repo/files/x" );
    form.addParameter( "_csrf", token() );
    MockFilterChain formChain = new MockFilterChain();
    run( form, formChain );
    assertNotNull( formChain.getRequest() );
  }

  @Test
  public void aWrongTokenIsRefused() throws Exception {
    token();
    MockHttpServletRequest r = request( "DELETE", "/api/repo/files/x" );
    r.addHeader( "X-CSRF-TOKEN", "not-the-token" );
    assertEquals( 403, run( r, new MockFilterChain() ).getStatus() );
  }

  @Test
  public void headerAuthenticationIsNotChecked() {
    MockHttpServletRequest basic = request( "POST", "/webservices/x" );
    basic.addHeader( "Authorization", "Basic YWRtaW46eA==" );
    assertFalse( filter.requiresToken( basic ) );
    MockHttpServletRequest bearer = request( "POST", "/api/x" );
    bearer.addHeader( "Authorization", "Bearer abc" );
    assertFalse( filter.requiresToken( bearer ) );
  }

  @Test
  public void requestsWithoutASessionCookieAreNotChecked() {
    MockHttpServletRequest none = new MockHttpServletRequest( "POST", "/pentaho/api/x" );
    none.setContextPath( "/pentaho" );
    assertFalse( filter.requiresToken( none ) );
    MockHttpServletRequest inUrl = request( "POST", "/api/x" );
    inUrl.setRequestedSessionIdFromCookie( false );
    inUrl.setRequestedSessionIdFromURL( true );
    assertFalse( filter.requiresToken( inUrl ) );
  }

  @Test
  public void exemptPathsMatchFromTheStartWithoutTheContextPath() {
    assertFalse( filter.requiresToken( request( "POST", "/j_spring_security_check" ) ) );
    assertTrue( filter.requiresToken( request( "POST", "/plugin/x/j_spring_security_check" ) ) );
    filter.setExemptPaths( "^/plugin/cda/api/doQuery, [invalid" );
    assertFalse( filter.requiresToken( request( "POST", "/plugin/cda/api/doQuery" ) ) );
    assertTrue( "the old list is replaced", filter.requiresToken( request( "POST", "/j_spring_security_check" ) ) );
  }

  @Test
  public void aPluginsExemptionHoldsOnlyWhileThePluginIsRegistered() {
    java.util.Set<String> registered = new java.util.HashSet<>();
    filter.setPluginRegistered( registered::contains );
    filter.setExemptPaths( "^/j_spring_security_check, cda:^/plugin/cda/api/doQuery, x:[invalid" );
    assertTrue( "cda isn't installed", filter.requiresToken( request( "POST", "/plugin/cda/api/doQuery" ) ) );
    registered.add( "cda" );
    assertFalse( filter.requiresToken( request( "POST", "/plugin/cda/api/doQuery" ) ) );
    assertTrue( filter.requiresToken( request( "POST", "/plugin/cda/api/clearCache" ) ) );
    assertFalse( filter.requiresToken( request( "POST", "/j_spring_security_check" ) ) );
  }

  @Test
  public void withoutAPluginManagerNoPluginsExemptionHolds() {
    filter.setExemptPaths( "cda:^/plugin/cda/api/doQuery" );
    assertTrue( filter.requiresToken( request( "POST", "/plugin/cda/api/doQuery" ) ) );
  }

  @Test
  public void theShippedListExemptsOnlyTheLegacyReads() throws Exception {
    java.util.Properties props = new java.util.Properties();
    try ( java.io.InputStream in = new java.io.FileInputStream(
      "../assemblies/pentaho-solutions/src/main/resources/pentaho-solutions/system/system.properties" ) ) {
      props.load( in );
    }
    assertEquals( "true", props.getProperty( "csrf-enforce" ) );
    // the CDF, CDE and CDA reads are exempt only while the legacy dashboards packages are installed (CWBA-773)
    filter.setPluginRegistered( java.util.Set.of( "pentaho-cdf", "pentaho-cdf-dd", "cda" )::contains );
    filter.setExemptPaths( props.getProperty( "csrf-exempt-paths" ) );
    String prpt = "/api/repos/%3Apublic%3AReports%3AInventory%20List.prpt";
    for ( String read : new String[] { "/j_spring_security_check", prpt + "/parameter",
      "/api/repos/%3Apublic%3Ax.xaction/generatedContent", "/api/repos/pentaho-cdf/tmp/.cache/public/messages.properties",
      "/api/repos/pentaho-cdf-dd/tmp/.cache/lang/messages.properties", "/plugin/cda/api/doQuery",
      "/plugin/pentaho-cdf/api/getResource", prpt + "/reportjob", "/plugin/reporting/api/jobs/reserveId",
      "/plugin/reporting/api/jobs/e605-55ed/content" } ) {
      assertFalse( read, filter.requiresToken( request( "POST", read ) ) );
    }
    for ( String write : new String[] { prpt + "/parameterx", "/api/repo/files/import", "/api/repos/%3Ax/content",
      "/plugin/pentaho-cdf-dd/api/syncronizer/syncronizeDashboard", "/plugin/cda/api/clearCache",
      "/api/user-settings/x", "/api/repos/pentaho-cdfx/y", "/plugin/reporting/api/jobs/abc/schedule" } ) {
      assertTrue( write, filter.requiresToken( request( "POST", write ) ) );
    }
    filter.setPluginRegistered( id -> false );
    for ( String legacy : new String[] { "/api/repos/pentaho-cdf/tmp/.cache/public/messages.properties",
      "/api/repos/pentaho-cdf-dd/tmp/.cache/lang/messages.properties", "/plugin/cda/api/doQuery",
      "/plugin/pentaho-cdf/api/getResource" } ) {
      assertTrue( "without the legacy dashboards: " + legacy, filter.requiresToken( request( "POST", legacy ) ) );
    }
    assertFalse( filter.requiresToken( request( "POST", prpt + "/parameter" ) ) );
  }

  @Test
  public void offMeansNothingIsCheckedButTheTokenIsStillHandedOut() throws Exception {
    filter.setEnforce( false );
    assertFalse( filter.requiresToken( request( "POST", "/api/x" ) ) );
    MockFilterChain chain = new MockFilterChain();
    assertEquals( 200, run( request( "POST", "/api/x" ), chain ).getStatus() );
    assertNotNull( chain.getRequest() );
    assertNotNull( token() );
  }

  @Test
  public void itRunsEvenAfterAnotherCsrfFilterOnTheSameRequest() throws Exception {
    // The optional plugin's gate wraps a Spring CsrfFilter that checks only its own list; ours must still check.
    MockHttpServletRequest r = request( "POST", "/api/repo/files/x" );
    CsrfFilter plugin = new CsrfFilter( new org.springframework.security.web.csrf.HttpSessionCsrfTokenRepository() );
    plugin.setRequireCsrfProtectionMatcher( req -> false );
    MockHttpServletResponse res = new MockHttpServletResponse();
    FilterChain then = ( req, resp ) -> filter.doFilter( req, resp, new MockFilterChain() );
    plugin.doFilter( r, res, then );
    assertEquals( 403, res.getStatus() );
  }
}
