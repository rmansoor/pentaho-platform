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

import static org.junit.Assert.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.pentaho.platform.api.engine.IAuthorizationPolicy;
import org.pentaho.platform.engine.core.system.PentahoSystem;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.context.SecurityContextHolder;

public class KettleAccessFilterTest {

  private static final String EXECUTE = "org.pentaho.repository.execute";
  private static final String ADMINISTER = "org.pentaho.security.administerSecurity";
  private static final String CHROME = "Mozilla/5.0 (Macintosh) AppleWebKit/537.36 Chrome/143.0 Safari/537.36";
  private static final String PDI = "Apache-HttpClient/4.5.14 (Java/21.0.9)";
  private static final String[] SHOW = { null, "/", "/status", "/status/", "/transStatus/", "/jobStatus", "/transImage", "/jobImage/" };
  private static final String[] CHANGE = { "/addTrans", "/addTrans/", "/startTrans", "/addJob/", "/startJob", "/addExport", "/runJob", "/executeTrans/",
    "/registerTrans", "/stopCarte", "/removeTrans", "/sql/", "/listServices", "/fromSomePlugin", "/STATUS", "/status//", "/addTrans/status/x",
    "/status\n", "/status\r", "/status\t", "/status\0", "/status\u2028", "/addTrans\r\n", "\n/status" };

  private static String servletPath;
  private final IAuthorizationPolicy policy = mock( IAuthorizationPolicy.class );

  @Before
  public void setUp() {
    servletPath = "/kettle";
    PentahoSystem.registerObject( policy, IAuthorizationPolicy.class );
  }

  @After
  public void tearDown() {
    SecurityContextHolder.clearContext();
    PentahoSystem.clearObjectFactory();
  }

  private void signIn( String... actions ) {
    SecurityContextHolder.getContext().setAuthentication(
      new UsernamePasswordAuthenticationToken( "somebody", "", AuthorityUtils.createAuthorityList( "Authenticated" ) ) );
    for ( String action : actions ) {
      when( policy.isAllowed( action ) ).thenReturn( true );
    }
  }

  private static int call( String method, String path, String... headers ) throws Exception {
    MockHttpServletRequest request = new MockHttpServletRequest( method, "/pentaho" + servletPath + ( path == null ? "" : path ) );
    request.setServletPath( servletPath );
    request.setPathInfo( path );
    for ( int i = 0; i < headers.length; i += 2 ) {
      request.addHeader( headers[ i ], headers[ i + 1 ] );
    }
    MockHttpServletResponse response = new MockHttpServletResponse();
    MockFilterChain chain = new MockFilterChain();
    new KettleAccessFilter().doFilter( request, response, chain );
    assertEquals( "reaches Carte only with a 200: " + path, response.getStatus() == 200, chain.getRequest() != null );
    return response.getStatus();
  }

  private static void all( int status, String[] paths, String... headers ) throws Exception {
    for ( String path : paths ) {
      for ( String method : new String[] { "GET", "POST", "HEAD" } ) {
        assertEquals( method + " " + path, status, call( method, path, headers ) );
      }
    }
  }

  @Test
  public void signedOut() throws Exception {
    all( 401, SHOW );
    all( 401, CHANGE );
    SecurityContextHolder.getContext().setAuthentication(
      new AnonymousAuthenticationToken( "key", "anonymousUser", AuthorityUtils.createAuthorityList( "Anonymous" ) ) );
    when( policy.isAllowed( ADMINISTER ) ).thenReturn( true );
    all( 401, SHOW, "User-Agent", CHROME );
  }

  @Test
  public void ordinaryUser() throws Exception {
    signIn();
    all( 403, SHOW );
    all( 403, CHANGE );
  }

  @Test
  public void executePermissionIsNotEnough() throws Exception {
    signIn( EXECUTE );
    all( 403, SHOW );
    all( 403, CHANGE );
  }

  @Test
  public void administratorWithPdi() throws Exception {
    signIn( ADMINISTER );
    all( 200, SHOW, "User-Agent", PDI );
    all( 200, CHANGE, "User-Agent", PDI );
    all( 200, CHANGE );
  }

  @Test
  public void administratorInBrowserOnlySees() throws Exception {
    signIn( ADMINISTER );
    all( 200, SHOW, "User-Agent", CHROME );
    all( 403, CHANGE, "User-Agent", CHROME );
    all( 403, CHANGE, "Sec-Fetch-Dest", "image", "Sec-Fetch-Site", "cross-site" );
    all( 403, CHANGE, "Sec-Fetch-Dest", "empty", "Sec-Fetch-Site", "same-origin" );
  }

  /** Carte mapped to another address, or to several: the filter looks only at what Carte itself looks at. */
  @Test
  public void anotherAddressForCarteChangesNothing() throws Exception {
    for ( String address : new String[] { "/etl", "/a/b", "/KETTLE", "" } ) {
      servletPath = address;
      SecurityContextHolder.clearContext();
      all( 401, CHANGE );
      signIn( EXECUTE );
      all( 403, SHOW );
      all( 403, CHANGE );
    }
    signIn( ADMINISTER );
    all( 200, CHANGE, "User-Agent", PDI );
    all( 200, SHOW, "User-Agent", CHROME );
    all( 403, CHANGE, "User-Agent", CHROME );
  }

  @Test
  public void aMissingPermissionServiceRefuses() throws Exception {
    signIn( ADMINISTER );
    PentahoSystem.clearObjectFactory();
    all( 403, SHOW );
    all( 403, CHANGE );
  }

  @Test
  public void aFailingPermissionServiceRefuses() throws Exception {
    signIn();
    when( policy.isAllowed( ADMINISTER ) ).thenThrow( new IllegalStateException( "no repository" ) );
    all( 403, SHOW );
    all( 403, CHANGE );
  }
}
