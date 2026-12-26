/* Copyright (c) 2026 CrossWalk Data. All rights reserved. */
package org.pentaho.platform.web.http.security;

import org.junit.After;
import org.junit.AfterClass;
import org.junit.BeforeClass;
import org.junit.Test;
import org.springframework.context.support.GenericApplicationContext;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.DefaultSecurityFilterChain;
import org.springframework.security.web.FilterChainProxy;
import org.springframework.security.web.util.matcher.AnyRequestMatcher;

import jakarta.servlet.Filter;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * Pins S6: anonymous handling and the URL access rules of the real {@code filterInvocationInterceptor} (form-login
 * flavour, entry point redirects to the login page) and {@code filterInvocationInterceptorForWS} (web-service flavour,
 * entry point answers a Basic challenge). The interceptors are matched with the {@code ciRegex} request matcher and
 * {@code use-expressions="false"}.
 */
public class UrlAccessRulesPinTest {

  private static GenericApplicationContext ctx;

  @BeforeClass
  public static void load() {
    ctx = SecurityChainTestContext.load();
  }

  @AfterClass
  public static void close() {
    ctx.close();
  }

  @After
  public void clear() {
    SecurityContextHolder.clearContext();
  }

  /** Outcome of one request. */
  private static final class Outcome {
    int status;
    String redirect;
    String challenge;
    String error;
    boolean reached;
  }

  private static org.springframework.security.core.Authentication seen;

  private static Outcome run( boolean webService, String method, String path, String query, String... authorities ) {
    Filter entry = ctx.getBean( webService ? "exceptionTranslationFilterForWS" : "exceptionTranslationFilter",
      Filter.class );
    Filter interceptor = ctx.getBean(
      webService ? "filterInvocationInterceptorForWS" : "filterInvocationInterceptor", Filter.class );
    Filter anonymous = ctx.getBean( "anonymousProcessingFilter", Filter.class );
    FilterChainProxy proxy = new FilterChainProxy(
      new DefaultSecurityFilterChain( AnyRequestMatcher.INSTANCE, anonymous, entry, interceptor ) );

    SecurityContextHolder.clearContext();
    seen = null;
    if ( authorities.length > 0 ) {
      SecurityContextHolder.getContext().setAuthentication(
        new UsernamePasswordAuthenticationToken( "joe", "x", AuthorityUtils.createAuthorityList( authorities ) ) );
    }
    MockHttpServletRequest request = new MockHttpServletRequest( method, path );
    request.setServletPath( path );
    request.setQueryString( query );
    MockHttpServletResponse response = new MockHttpServletResponse();
    MockFilterChain terminal = new MockFilterChain( new jakarta.servlet.http.HttpServlet() {
        @Override public void service( jakarta.servlet.ServletRequest req, jakarta.servlet.ServletResponse res ) {
        }
      },
      ( req, res, chain ) -> {
        seen = SecurityContextHolder.getContext().getAuthentication();
        chain.doFilter( req, res );
      } );
    try {
      proxy.doFilter( request, response, terminal );
    } catch ( Exception e ) {
      throw new AssertionError( e );
    }
    Outcome o = new Outcome();
    o.status = response.getStatus();
    o.redirect = response.getRedirectedUrl();
    o.challenge = response.getHeader( "WWW-Authenticate" );
    o.error = response.getErrorMessage();
    o.reached = terminal.getRequest() != null;
    return o;
  }

  private static void assertPasses( Outcome o ) {
    assertTrue( "request should reach the servlet", o.reached );
    assertEquals( 200, o.status );
  }

  private static void assertLoginRedirect( Outcome o ) {
    assertTrue( "request must not reach the servlet", !o.reached );
    assertEquals( 302, o.status );
    assertEquals( "http://localhost/Login", o.redirect );
  }

  private static void assertForbidden( Outcome o ) {
    assertTrue( "request must not reach the servlet", !o.reached );
    assertEquals( 403, o.status );
    assertNull( o.redirect );
  }

  // ---- Anonymous,Authenticated

  @Test
  public void anonymousRequestToAnonymousUrlPasses() {
    assertPasses( run( false, "GET", "/login", null ) );
    assertPasses( run( false, "GET", "/public/index.html", null ) );
    assertPasses( run( false, "GET", "/j_spring_security_check", null ) );
    assertPasses( run( false, "GET", "/webcontext.js", "context=mantle" ) );
  }

  @Test
  public void authenticatedUserPassesOnAnonymousUrl() {
    assertPasses( run( false, "GET", "/login", null, "Authenticated" ) );
  }

  @Test
  public void anonymousWebServiceDescriptorPasses() {
    assertPasses( run( true, "GET", "/webservices/userroleservice", "wsdl" ) );
  }

  @Test
  public void optionsAndHeadOnApiReposPassForAnonymous() {
    assertPasses( run( true, "OPTIONS", "/api/repos/foo", null ) );
    assertPasses( run( true, "HEAD", "/api/repos/foo", null ) );
    // The same path with another method needs authentication.
    assertEquals( 401, run( true, "GET", "/api/repos/foo", null ).status );
  }

  // ---- Authenticated

  @Test
  public void anonymousRequestToAuthenticatedUrlGetsLoginEntryPoint() {
    assertLoginRedirect( run( false, "GET", "/mantle/home", null ) );
    assertLoginRedirect( run( false, "GET", "/Home", null ) );
  }

  @Test
  public void anonymousRequestToAuthenticatedWebServiceUrlGetsBasicChallenge() {
    Outcome o = run( true, "GET", "/api/mantle/settings", null );
    assertTrue( !o.reached );
    assertEquals( 401, o.status );
    assertEquals( "Basic realm=\"Pentaho Realm\"", o.challenge );
    assertTrue( "error message is the failure reason", o.error != null && o.error.length() > 0 );
    Outcome ws = run( true, "GET", "/webservices/userroleservice", null );
    assertEquals( 401, ws.status );
    assertEquals( "Basic realm=\"Pentaho Realm\"", ws.challenge );
    assertEquals( 401, run( true, "GET", "/plugin/foo/api/bar", null ).status );
  }

  @Test
  public void authenticatedUserPassesOnAuthenticatedUrl() {
    assertPasses( run( false, "GET", "/mantle/home", null, "Authenticated" ) );
    assertPasses( run( true, "GET", "/api/mantle/settings", null, "Authenticated" ) );
  }

  // ---- Admin

  @Test
  public void nonAdminUserGets403OnAdminUrl() {
    assertForbidden( run( false, "GET", "/admin/settings", null, "Authenticated" ) );
    assertForbidden( run( false, "GET", "/scheduleradmin", null, "Authenticated" ) );
  }

  @Test
  public void adminUserPassesOnAdminUrl() {
    assertPasses( run( false, "GET", "/admin/settings", null, "Authenticated", "Admin" ) );
  }

  @Test
  public void roleNamesAreMatchedExactly() {
    // The role voter compares the whole authority name, so "Administrator" does not satisfy access="Admin".
    assertForbidden( run( false, "GET", "/admin/settings", null, "Authenticated", "Administrator" ) );
  }

  @Test
  public void anonymousRequestToAdminUrlGetsLoginEntryPoint() {
    assertLoginRedirect( run( false, "GET", "/admin/settings", null ) );
  }

  // ---- Nobody

  @Test
  public void nobodyUrlGets403EvenForAdmin() {
    assertForbidden( run( false, "GET", "/content/system/pentaho.xml", null, "Authenticated", "Admin" ) );
    assertForbidden( run( false, "GET", "/content/system/hibernate/x.cfg.xml", null, "Authenticated" ) );
  }

  @Test
  public void anonymousRequestToNobodyUrlIsForbiddenOrChallenged() {
    Outcome o = run( false, "GET", "/content/system/pentaho.xml", null );
    assertTrue( !o.reached );
    // Anonymous callers are sent to the entry point, never through.
    assertEquals( 302, o.status );
    assertEquals( "http://localhost/Login", o.redirect );
  }

  // ---- case-insensitive matching

  @Test
  public void matchingIsCaseInsensitive() {
    assertPasses( run( false, "GET", "/LOGIN", null ) );
    assertForbidden( run( false, "GET", "/ADMIN/Settings", null, "Authenticated" ) );
    assertForbidden( run( false, "GET", "/CONTENT/SYSTEM/PENTAHO.XML", null, "Authenticated", "Admin" ) );
    assertLoginRedirect( run( false, "GET", "/MANTLE/home", null ) );
  }

  @Test
  public void anonymousFilterAddsAnonymousUserWithAnonymousRole() {
    Outcome o = run( false, "GET", "/login", null );
    assertPasses( o );
    assertNotNull( seen );
    assertEquals( "anonymousUser", seen.getName() );
    assertEquals( "[Anonymous]", seen.getAuthorities().toString() );
  }
}
