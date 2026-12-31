/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package org.pentaho.platform.web.http.security;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.io.File;
import java.util.Map;

import org.junit.Before;
import org.junit.Test;
import org.springframework.beans.factory.xml.XmlBeanDefinitionReader;
import org.springframework.context.support.GenericApplicationContext;
import org.springframework.core.io.FileSystemResource;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.InsufficientAuthenticationException;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.savedrequest.RequestCache;

/**
 * CWBA-1388: after Sign out, an identity provider on another site (Okta, Entra ID, ...) sends the browser back to
 * /pentaho/index.jsp. The browser marks that navigation cross-site; it must reach the sign-in page, not a 401. Uses the
 * shipped applicationContext-spring-security.xml, so the test checks what a server gets.
 */
public class SignOutReturnTest {

  private static final File SYSTEM = new File( "../assemblies/pentaho-solutions/src/main/resources/pentaho-solutions/system" );

  private AuthenticationEntryPoint entryPoint;
  private RequestCache cache;

  @Before
  public void setUp() {
    GenericApplicationContext context = new GenericApplicationContext();
    new XmlBeanDefinitionReader( context ).loadBeanDefinitions(
      new FileSystemResource( new File( SYSTEM, "applicationContext-spring-security.xml" ) ) );
    entryPoint = (AuthenticationEntryPoint) context.getBeanFactory().getBean( "userNavigationAwareAuthenticationEntryPoint" );
    cache = (RequestCache) context.getBeanFactory().getBean( "httpSessionRequestCache" );
  }

  private static MockHttpServletRequest browser( String method, String path, Map<String, String> secFetch ) {
    String query = null;
    int q = path.indexOf( '?' );
    if ( q >= 0 ) {
      query = path.substring( q + 1 );
      path = path.substring( 0, q );
    }
    MockHttpServletRequest r = new MockHttpServletRequest( method, "/pentaho" + path );
    r.setContextPath( "/pentaho" );
    int slash = path.indexOf( '/', 1 );
    r.setServletPath( slash < 0 ? path : path.substring( 0, slash ) );
    r.setPathInfo( slash < 0 ? null : path.substring( slash ) );
    r.setQueryString( query );
    r.addHeader( "User-Agent", "Mozilla/5.0 (Macintosh) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/140.0 Safari/537.36" );
    r.addHeader( "Accept", "text/html,application/xhtml+xml" );
    secFetch.forEach( ( k, v ) -> r.addHeader( "sec-fetch-" + k, v ) );
    return r;
  }

  private static Map<String, String> navigation( String site ) {
    return Map.of( "dest", "document", "mode", "navigate", "site", site );
  }

  /** What a signed-out request gets: "login" (a redirect to /Login) or the status. */
  private String outcome( MockHttpServletRequest request ) throws Exception {
    MockHttpServletResponse response = new MockHttpServletResponse();
    entryPoint.commence( request, response, new InsufficientAuthenticationException( "signed out" ) );
    String to = response.getRedirectedUrl();
    return to != null && to.endsWith( "/Login" ) ? "login" : String.valueOf( response.getStatus() );
  }

  @Test
  public void theHomePageOpenedFromAnotherSiteGoesToTheSignInPage() throws Exception {
    for ( String site : new String[] { "cross-site", "same-site", "same-origin", "none" } ) {
      assertEquals( site, "login", outcome( browser( "GET", "/index.jsp", navigation( site ) ) ) );
    }
  }

  @Test
  public void otherRequestsFromAnotherSiteStillGet401() throws Exception {
    assertEquals( "frame", "401", outcome( browser( "GET", "/index.jsp", Map.of( "dest", "iframe", "mode", "navigate", "site", "cross-site" ) ) ) );
    assertEquals( "fetch", "401", outcome( browser( "GET", "/index.jsp", Map.of( "dest", "empty", "mode", "cors", "site", "cross-site" ) ) ) );
    assertEquals( "POST", "401", outcome( browser( "POST", "/index.jsp", navigation( "cross-site" ) ) ) );
    assertEquals( "query", "401", outcome( browser( "GET", "/index.jsp?x=1", navigation( "cross-site" ) ) ) );
    for ( String path : new String[] { "/Home", "/index.jsp/x", "/api/repos/x/content", "/plugin/x/api/y", "/xindex.jsp", "/Index.jsp" } ) {
      assertEquals( path, "401", outcome( browser( "GET", path, navigation( "cross-site" ) ) ) );
    }
  }

  @Test
  public void sameSiteNavigationIsUnchanged() throws Exception {
    assertEquals( "login", outcome( browser( "GET", "/Home", navigation( "same-origin" ) ) ) );
    assertEquals( "login", outcome( browser( "GET", "/Home", Map.of() ) ) ); // no sec-fetch headers: the Accept fallback
  }

  @Test
  public void aRequestFromAnotherSiteIsNeverSavedForAfterSignIn() {
    MockHttpServletRequest fromOkta = browser( "GET", "/index.jsp", navigation( "cross-site" ) );
    cache.saveRequest( fromOkta, new MockHttpServletResponse() );
    assertNull( cache.getRequest( fromOkta, new MockHttpServletResponse() ) );

    MockHttpServletRequest own = browser( "GET", "/Home", navigation( "same-origin" ) );
    cache.saveRequest( own, new MockHttpServletResponse() );
    assertTrue( cache.getRequest( own, new MockHttpServletResponse() ).getRedirectUrl().contains( "/pentaho/Home" ) ); // Spring adds ?continue
  }
}
