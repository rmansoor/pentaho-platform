/* Copyright (c) 2026 CrossWalk Data. All rights reserved. */
package org.pentaho.platform.web.http.security;

import org.junit.After;
import org.junit.AfterClass;
import org.junit.Before;
import org.junit.BeforeClass;
import org.junit.Test;
import org.pentaho.platform.api.engine.ILogoutListener;
import org.pentaho.platform.api.engine.IPentahoSession;
import org.pentaho.platform.engine.core.system.PentahoSessionHolder;
import org.pentaho.platform.engine.core.system.PentahoSystem;
import org.pentaho.platform.engine.core.system.StandaloneSession;
import org.springframework.context.support.GenericApplicationContext;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.authentication.logout.LogoutFilter;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;

import jakarta.servlet.http.Cookie;
import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

/**
 * Pins S5: the {@code logoutFilter} bean of the security context file (filter URL {@code /Logout}, redirect to
 * {@code /index.jsp}, handlers {@link PentahoLogoutHandler} then the Spring context logout handler).
 */
public class LogoutPinTest {

  private static GenericApplicationContext ctx;
  private LogoutFilter filter;
  private final List<IPentahoSession> loggedOut = new ArrayList<>();
  private ILogoutListener listener;
  private IPentahoSession platformSession;
  private MockHttpSession httpSession;

  @BeforeClass
  public static void load() {
    ctx = SecurityChainTestContext.load();
  }

  @AfterClass
  public static void close() {
    ctx.close();
  }

  @Before
  public void setUp() {
    filter = ctx.getBean( "logoutFilter", LogoutFilter.class );
    listener = loggedOut::add;
    PentahoSystem.addLogoutListener( listener );
    platformSession = new StandaloneSession( "joe" );
    PentahoSessionHolder.setSession( platformSession );
    SecurityContextHolder.getContext().setAuthentication(
      new UsernamePasswordAuthenticationToken( "joe", "x", AuthorityUtils.createAuthorityList( "Authenticated" ) ) );
    httpSession = new MockHttpSession();
    httpSession.setAttribute( HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY,
      SecurityContextHolder.getContext() );
  }

  @After
  public void tearDown() {
    PentahoSystem.remove( listener );
    PentahoSessionHolder.removeSession();
    SecurityContextHolder.clearContext();
  }

  private MockHttpServletRequest request( String method, String path, String contextPath ) {
    MockHttpServletRequest request = new MockHttpServletRequest( method, contextPath + path );
    request.setContextPath( contextPath );
    request.setServletPath( path );
    request.setSession( httpSession );
    request.setCookies( new Cookie( "JSESSIONID", httpSession.getId() ), new Cookie( "other", "1" ) );
    return request;
  }

  @Test
  public void logoutRedirectsToIndexJspAndStopsTheChain() throws Exception {
    MockHttpServletResponse response = new MockHttpServletResponse();
    MockFilterChain chain = new MockFilterChain();

    filter.doFilter( request( "GET", "/Logout", "" ), response, chain );

    assertEquals( 302, response.getStatus() );
    assertEquals( "/index.jsp", response.getRedirectedUrl() );
    assertNull( chain.getRequest() );
  }

  @Test
  public void redirectIncludesTheContextPath() throws Exception {
    MockHttpServletResponse response = new MockHttpServletResponse();
    filter.doFilter( request( "GET", "/Logout", "/pentaho" ), response, new MockFilterChain() );
    assertEquals( "/pentaho/index.jsp", response.getRedirectedUrl() );
  }

  @Test
  public void postToLogoutAlsoLogsOut() throws Exception {
    MockHttpServletResponse response = new MockHttpServletResponse();
    filter.doFilter( request( "POST", "/Logout", "" ), response, new MockFilterChain() );
    assertEquals( "/index.jsp", response.getRedirectedUrl() );
    assertTrue( httpSession.isInvalid() );
  }

  @Test
  public void logoutInvalidatesHttpSessionAndClearsSecurityContext() throws Exception {
    filter.doFilter( request( "GET", "/Logout", "" ), new MockHttpServletResponse(), new MockFilterChain() );

    assertTrue( httpSession.isInvalid() );
    assertNull( SecurityContextHolder.getContext().getAuthentication() );
  }

  @Test
  public void logoutNotifiesPlatformLogoutListenersWithThePlatformSessionAndRemovesIt() throws Exception {
    filter.doFilter( request( "GET", "/Logout", "" ), new MockHttpServletResponse(), new MockFilterChain() );

    assertEquals( 1, loggedOut.size() );
    assertSame( platformSession, loggedOut.get( 0 ) );
    assertFalse( "the platform session no longer is the one for this thread",
      PentahoSessionHolder.getSession() == platformSession );
  }

  @Test
  public void logoutSetsNoCookiesAndLeavesTheRequestCookiesAlone() throws Exception {
    MockHttpServletResponse response = new MockHttpServletResponse();
    filter.doFilter( request( "GET", "/Logout", "" ), response, new MockFilterChain() );
    assertEquals( 0, response.getCookies().length );
  }

  @Test
  public void otherUrlsAreNotLogouts() throws Exception {
    MockHttpServletResponse response = new MockHttpServletResponse();
    MockFilterChain chain = new MockFilterChain();

    filter.doFilter( request( "GET", "/Home", "" ), response, chain );

    assertNotNull( chain.getRequest() );
    assertFalse( httpSession.isInvalid() );
    assertEquals( 0, loggedOut.size() );
    assertNotNull( SecurityContextHolder.getContext().getAuthentication() );
  }

  @Test
  public void logoutUrlMatchIsCaseSensitive() throws Exception {
    MockHttpServletResponse response = new MockHttpServletResponse();
    MockFilterChain chain = new MockFilterChain();

    filter.doFilter( request( "GET", "/logout", "" ), response, chain );

    assertNull( response.getRedirectedUrl() );
    assertNotNull( chain.getRequest() );
    assertFalse( httpSession.isInvalid() );
  }
}
