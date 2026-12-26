/* Copyright (c) 2026 CrossWalk Data. All rights reserved. */
package org.pentaho.platform.web.http.security;

import org.junit.After;
import org.junit.AfterClass;
import org.junit.Before;
import org.junit.BeforeClass;
import org.junit.Test;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.support.GenericApplicationContext;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.authentication.AuthenticationProvider;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.ProviderManager;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.authentication.event.AuthenticationSuccessEvent;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.security.web.context.SecurityContextPersistenceFilter;

import jakarta.servlet.Filter;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.Cookie;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * Pins S1: HTTP Basic authentication with {@link PentahoBasicProcessingFilter} and the entry point declared in the
 * real security context file (realm "Pentaho Realm").
 */
public class BasicAuthenticationPinTest {

  private static GenericApplicationContext ctx;

  private AuthenticationEntryPoint entryPoint;
  private PentahoBasicProcessingFilter basicFilter;
  private final AtomicInteger providerCalls = new AtomicInteger();
  private final List<Object> events = new ArrayList<>();
  private Authentication seenByServlet;
  private boolean servletReached;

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
    SecurityContextHolder.clearContext();
    AuthenticationProvider provider = new AuthenticationProvider() {
      @Override public Authentication authenticate( Authentication authentication ) throws AuthenticationException {
        providerCalls.incrementAndGet();
        if ( "joe".equals( authentication.getName() ) && "secret".equals( authentication.getCredentials() ) ) {
          return new UsernamePasswordAuthenticationToken( "joe", "secret",
            AuthorityUtils.createAuthorityList( "Authenticated" ) );
        }
        throw new BadCredentialsException( "Bad credentials" );
      }

      @Override public boolean supports( Class<?> authentication ) {
        return UsernamePasswordAuthenticationToken.class.isAssignableFrom( authentication );
      }
    };
    entryPoint = ctx.getBean( "basicProcessingFilterEntryPoint", AuthenticationEntryPoint.class );
    basicFilter = new PentahoBasicProcessingFilter( new ProviderManager( provider ), entryPoint );
    basicFilter.setApplicationEventPublisher( new ApplicationEventPublisher() {
      @Override public void publishEvent( Object event ) {
        events.add( event );
      }
    } );
  }

  @After
  public void tearDown() {
    SecurityContextHolder.clearContext();
  }

  private static String basic( String user, String password ) {
    return "Basic " + Base64.getEncoder().encodeToString( ( user + ":" + password ).getBytes( StandardCharsets.UTF_8 ) );
  }

  private MockHttpServletResponse run( MockHttpServletRequest request ) throws IOException, ServletException {
    MockHttpServletResponse response = new MockHttpServletResponse();
    Filter capture = ( req, res, chain ) -> {
      servletReached = true;
      seenByServlet = SecurityContextHolder.getContext().getAuthentication();
      chain.doFilter( req, res );
    };
    // Context persistence in front of the filter, as in the chains of the security context file.
    SecurityContextPersistenceFilter persistence = new SecurityContextPersistenceFilter();
    MockFilterChain terminal = new MockFilterChain();
    org.springframework.security.web.FilterChainProxy proxy = new org.springframework.security.web.FilterChainProxy(
      new org.springframework.security.web.DefaultSecurityFilterChain(
        org.springframework.security.web.util.matcher.AnyRequestMatcher.INSTANCE,
        persistence, basicFilter, capture ) );
    proxy.doFilter( request, response, terminal );
    return response;
  }

  private static MockHttpServletRequest get( String authorization ) {
    MockHttpServletRequest request = new MockHttpServletRequest( "GET", "/api/mantle/settings" );
    request.setServletPath( "/api/mantle/settings" );
    request.setSession( new MockHttpSession() );
    if ( authorization != null ) {
      request.addHeader( "Authorization", authorization );
    }
    return request;
  }

  @Test
  public void validCredentialsAuthenticateAndStoreContextInSession() throws Exception {
    MockHttpServletRequest request = get( basic( "joe", "secret" ) );
    MockHttpServletResponse response = run( request );

    assertTrue( servletReached );
    assertEquals( 200, response.getStatus() );
    assertNotNull( seenByServlet );
    assertEquals( "joe", seenByServlet.getName() );
    assertTrue( seenByServlet.isAuthenticated() );

    SecurityContext stored = (SecurityContext) request.getSession()
      .getAttribute( HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY );
    assertNotNull( "security context is saved in the HTTP session", stored );
    assertEquals( "joe", stored.getAuthentication().getName() );
    assertEquals( "true", request.getSession().getAttribute( "BasicAuth" ) );
  }

  @Test
  public void successPublishesAuthenticationSuccessEvent() throws Exception {
    run( get( basic( "joe", "secret" ) ) );
    assertEquals( 1, events.size() );
    assertTrue( events.get( 0 ) instanceof AuthenticationSuccessEvent );
  }

  @Test
  public void badCredentialsGive401WithBasicChallengeForPentahoRealm() throws Exception {
    MockHttpServletResponse response = run( get( basic( "joe", "wrong" ) ) );

    assertFalse( servletReached );
    assertEquals( 401, response.getStatus() );
    assertEquals( "Basic realm=\"Pentaho Realm\"", response.getHeader( "WWW-Authenticate" ) );
    assertEquals( "Unauthorized", response.getErrorMessage() );
    assertEquals( "", response.getContentAsString() );
    assertTrue( events.isEmpty() );
  }

  @Test
  public void missingHeaderPassesThroughUnauthenticated() throws Exception {
    MockHttpServletResponse response = run( get( null ) );

    assertTrue( servletReached );
    assertNull( seenByServlet );
    assertEquals( 200, response.getStatus() );
    assertEquals( 0, providerCalls.get() );
  }

  @Test
  public void nonBasicSchemeIsIgnored() throws Exception {
    run( get( "Bearer abc" ) );
    assertTrue( servletReached );
    assertNull( seenByServlet );
    assertEquals( 0, providerCalls.get() );
  }

  @Test
  public void entryPointClearsSessionFlushedCookieBefore401() throws Exception {
    MockHttpServletRequest request = new MockHttpServletRequest( "GET", "/api/x" );
    request.setCookies( new Cookie( "session-flushed", "true" ) );
    MockHttpServletResponse response = new MockHttpServletResponse();

    entryPoint.commence( request, response, new BadCredentialsException( "nope" ) );

    assertEquals( 401, response.getStatus() );
    assertEquals( "Basic realm=\"Pentaho Realm\"", response.getHeader( "WWW-Authenticate" ) );
    Cookie cleared = response.getCookie( "session-flushed" );
    assertNotNull( cleared );
    assertEquals( 0, cleared.getMaxAge() );
    assertEquals( "", cleared.getPath() );
  }

  @Test
  public void entryPointWithoutCookieSetsNoCookie() throws Exception {
    MockHttpServletResponse response = new MockHttpServletResponse();
    entryPoint.commence( new MockHttpServletRequest( "GET", "/api/x" ), response,
      new BadCredentialsException( "nope" ) );
    assertEquals( 401, response.getStatus() );
    assertEquals( 0, response.getCookies().length );
  }

  @Test
  public void expiredSessionWithBasicHeaderForcesNewLoginEvenWithValidCredentials() throws Exception {
    MockHttpServletRequest request = get( basic( "joe", "secret" ) );
    request.setRequestedSessionId( "OLD" );
    request.setRequestedSessionIdValid( false );

    MockHttpServletResponse response = run( request );

    assertFalse( servletReached );
    assertEquals( 401, response.getStatus() );
    assertEquals( "Basic realm=\"Pentaho Realm\"", response.getHeader( "WWW-Authenticate" ) );
    assertEquals( 0, providerCalls.get() );
  }

  @Test
  public void expiredSessionWithoutBasicHeaderDropsSessionFlushedCookie() throws Exception {
    MockHttpServletRequest request = get( null );
    request.setRequestedSessionId( "OLD" );
    request.setRequestedSessionIdValid( false );
    request.setCookies( new Cookie( "JSESSIONID", "OLD" ) );

    MockHttpServletResponse response = run( request );

    assertTrue( servletReached );
    Cookie flushed = response.getCookie( "session-flushed" );
    assertNotNull( flushed );
    assertEquals( "true", flushed.getValue() );
    assertEquals( -1, flushed.getMaxAge() );
  }

  @Test
  public void sessionFlushedCookieForcesReauthenticationOnNextBasicRequest() throws Exception {
    MockHttpServletRequest request = get( basic( "joe", "secret" ) );
    request.setCookies( new Cookie( "session-flushed", "true" ) );

    MockHttpServletResponse response = run( request );

    assertFalse( servletReached );
    assertEquals( 401, response.getStatus() );
    assertEquals( 0, response.getCookie( "session-flushed" ).getMaxAge() );
  }
}
