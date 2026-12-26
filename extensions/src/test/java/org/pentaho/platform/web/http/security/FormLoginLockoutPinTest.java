/* Copyright (c) 2026 CrossWalk Data. All rights reserved. */
package org.pentaho.platform.web.http.security;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.springframework.context.support.GenericApplicationContext;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.authentication.AuthenticationProvider;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.DefaultAuthenticationEventPublisher;
import org.springframework.security.authentication.DisabledException;
import org.springframework.security.authentication.ProviderManager;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.authentication.event.AuthenticationFailureBadCredentialsEvent;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.savedrequest.HttpSessionRequestCache;

import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * Pins S2: form login on {@code /j_spring_security_check} with the real beans of the security context file
 * ({@code authenticationProcessingFilter}, its success handler, failure handler, the lock-out service of 10 attempts
 * and the failure listener). Only the authentication manager is replaced, by one with a stub provider that publishes
 * its failures to the real listener.
 */
public class FormLoginLockoutPinTest {

  private static final String CHECK_URL = "/j_spring_security_check";

  private GenericApplicationContext ctx;
  private PreventBruteForceUsernamePasswordAuthenticationFilter filter;
  private final AtomicInteger providerCalls = new AtomicInteger();
  private volatile RuntimeException providerFailure;

  @Before
  public void setUp() {
    SecurityContextHolder.clearContext();
    ctx = SecurityChainTestContext.load();
    filter = ctx.getBean( "authenticationProcessingFilter", PreventBruteForceUsernamePasswordAuthenticationFilter.class );
    PreventBruteForceAuthenticationFailureListener listener =
      ctx.getBean( PreventBruteForceAuthenticationFailureListener.class );

    AuthenticationProvider provider = new AuthenticationProvider() {
      @Override public Authentication authenticate( Authentication a ) throws AuthenticationException {
        providerCalls.incrementAndGet();
        if ( providerFailure != null ) {
          throw providerFailure;
        }
        if ( "joe".equals( a.getName() ) && "secret".equals( a.getCredentials() ) ) {
          return new UsernamePasswordAuthenticationToken( "joe", "secret",
            AuthorityUtils.createAuthorityList( "Authenticated" ) );
        }
        throw new BadCredentialsException( "Bad credentials" );
      }

      @Override public boolean supports( Class<?> c ) {
        return UsernamePasswordAuthenticationToken.class.isAssignableFrom( c );
      }
    };
    ProviderManager manager = new ProviderManager( provider );
    manager.setAuthenticationEventPublisher( new DefaultAuthenticationEventPublisher( event -> {
      if ( event instanceof AuthenticationFailureBadCredentialsEvent ) {
        listener.onApplicationEvent( (AuthenticationFailureBadCredentialsEvent) event );
      }
    } ) );
    filter.setAuthenticationManager( manager );
  }

  @After
  public void tearDown() {
    SecurityContextHolder.clearContext();
    ctx.close();
  }

  private MockHttpServletRequest login( String user, String password, String remoteAddr ) {
    MockHttpServletRequest request = new MockHttpServletRequest( "POST", CHECK_URL );
    request.setServletPath( CHECK_URL );
    request.setRemoteAddr( remoteAddr );
    request.setParameter( "j_username", user );
    request.setParameter( "j_password", password );
    request.setSession( new MockHttpSession() );
    return request;
  }

  private MockHttpServletResponse submit( MockHttpServletRequest request ) throws Exception {
    MockHttpServletResponse response = new MockHttpServletResponse();
    filter.doFilter( request, response, new MockFilterChain() );
    return response;
  }

  private void fail( int times, String ip ) throws Exception {
    for ( int i = 0; i < times; i++ ) {
      submit( login( "joe", "wrong", ip ) );
    }
  }

  @Test
  public void successRedirectsToDefaultHomeTargetAndAuthenticates() throws Exception {
    MockHttpServletResponse response = submit( login( "joe", "secret", "10.0.0.1" ) );

    assertEquals( 302, response.getStatus() );
    assertEquals( "/Home", response.getRedirectedUrl() );
    assertEquals( "joe", SecurityContextHolder.getContext().getAuthentication().getName() );
  }

  @Test
  public void successRedirectsToSavedRequestWhenThereIsOne() throws Exception {
    MockHttpServletRequest original = new MockHttpServletRequest( "GET", "/pentaho/api/repos/dashboard" );
    original.setServletPath( "/api/repos/dashboard" );
    original.setContextPath( "/pentaho" );
    original.setQueryString( "x=1" );
    original.setSession( new MockHttpSession() );
    ctx.getBean( "requestCache", HttpSessionRequestCache.class ).saveRequest( original, new MockHttpServletResponse() );

    MockHttpServletRequest request = login( "joe", "secret", "10.0.0.1" );
    request.setSession( original.getSession() );
    MockHttpServletResponse response = submit( request );

    assertEquals( 302, response.getStatus() );
    assertEquals( "http://localhost/pentaho/api/repos/dashboard?x=1", response.getRedirectedUrl() );
  }

  @Test
  public void sessionIdChangesOnSuccessfulLogin() throws Exception {
    MockHttpServletRequest request = login( "joe", "secret", "10.0.0.1" );
    String before = request.getSession().getId();
    submit( request );
    assertNotEquals( before, request.getSession().getId() );
  }

  @Test
  public void badCredentialsRedirectToLoginErrorOne() throws Exception {
    MockHttpServletResponse response = submit( login( "joe", "wrong", "10.0.0.1" ) );

    assertEquals( 302, response.getStatus() );
    assertEquals( "/Login?login_error=1", response.getRedirectedUrl() );
    assertNull( SecurityContextHolder.getContext().getAuthentication() );
    assertEquals( 1, providerCalls.get() );
  }

  @Test
  public void ipIsLockedAfterTenBadCredentialFailures() throws Exception {
    fail( 9, "10.0.0.1" );
    // Still allowed: the tenth attempt reaches the provider and succeeds.
    assertEquals( 9, providerCalls.get() );

    fail( 1, "10.0.0.1" );
    assertEquals( 10, providerCalls.get() );

    // The eleventh attempt is refused before the provider is asked, even with the right password.
    MockHttpServletResponse response = submit( login( "joe", "secret", "10.0.0.1" ) );
    assertEquals( 10, providerCalls.get() );
    assertEquals( 302, response.getStatus() );
    assertEquals( "/Login?login_error=1", response.getRedirectedUrl() );
    assertNull( SecurityContextHolder.getContext().getAuthentication() );
  }

  @Test
  public void lockedAttemptThrowsPreventBruteForceExceptionFromAttemptAuthentication() throws Exception {
    fail( 10, "10.0.0.1" );
    try {
      filter.attemptAuthentication( login( "joe", "secret", "10.0.0.1" ), new MockHttpServletResponse() );
      assertTrue( "expected PreventBruteForceException", false );
    } catch ( PreventBruteForceException e ) {
      assertEquals( "Authentication blocked to prevent brute force login", e.getMessage() );
    }
  }

  @Test
  public void successBeforeTheLimitResetsTheCounter() throws Exception {
    fail( 9, "10.0.0.1" );
    submit( login( "joe", "secret", "10.0.0.1" ) );
    SecurityContextHolder.clearContext();
    fail( 9, "10.0.0.1" );

    MockHttpServletResponse response = submit( login( "joe", "secret", "10.0.0.1" ) );
    assertEquals( "/Home", response.getRedirectedUrl() );
  }

  @Test
  public void lockOutIsPerClientAddress() throws Exception {
    fail( 10, "10.0.0.1" );
    MockHttpServletResponse other = submit( login( "joe", "secret", "10.0.0.2" ) );
    assertEquals( "/Home", other.getRedirectedUrl() );
  }

  @Test
  public void lockCheckUsesFirstXForwardedForButFailuresAreCountedByRemoteAddress() throws Exception {
    // Failures are counted under the TCP peer address (the failure listener reads the authentication details).
    for ( int i = 0; i < 10; i++ ) {
      MockHttpServletRequest request = login( "joe", "wrong", "10.9.9.9" );
      request.addHeader( "X-Forwarded-For", "203.0.113.5, 10.9.9.9" );
      submit( request );
    }
    int before = providerCalls.get();

    // The lock check keys on the first X-Forwarded-For entry, which has no failures recorded.
    MockHttpServletRequest forwarded = login( "joe", "secret", "10.9.9.9" );
    forwarded.addHeader( "X-Forwarded-For", "203.0.113.5, 10.9.9.9" );
    MockHttpServletResponse viaProxy = submit( forwarded );
    assertEquals( before + 1, providerCalls.get() );
    assertEquals( "/Home", viaProxy.getRedirectedUrl() );
    SecurityContextHolder.clearContext();

    // Without the header the peer address is the key, and it is locked.
    MockHttpServletResponse direct = submit( login( "joe", "secret", "10.9.9.9" ) );
    assertEquals( before + 1, providerCalls.get() );
    assertEquals( "/Login?login_error=1", direct.getRedirectedUrl() );
  }

  @Test
  public void onlyBadCredentialsCountAsFailedAttempts() throws Exception {
    providerFailure = new DisabledException( "User is disabled" );
    fail( 12, "10.0.0.1" );
    providerFailure = null;

    MockHttpServletResponse response = submit( login( "joe", "secret", "10.0.0.1" ) );
    assertEquals( "/Home", response.getRedirectedUrl() );
  }

  @Test
  public void getRequestToCheckUrlIsRejectedAsFailure() throws Exception {
    MockHttpServletRequest request = new MockHttpServletRequest( "GET", CHECK_URL );
    request.setServletPath( CHECK_URL );
    request.setParameter( "j_username", "joe" );
    request.setParameter( "j_password", "secret" );
    request.setSession( new MockHttpSession() );

    MockHttpServletResponse response = submit( request );

    assertEquals( "/Login?login_error=1", response.getRedirectedUrl() );
    assertEquals( 0, providerCalls.get() );
  }

  @Test
  public void otherUrlsPassThroughTheFilter() throws Exception {
    MockHttpServletRequest request = new MockHttpServletRequest( "POST", "/Home" );
    request.setServletPath( "/Home" );
    MockHttpServletResponse response = new MockHttpServletResponse();
    MockFilterChain chain = new MockFilterChain();

    filter.doFilter( request, response, chain );

    assertNotNull( chain.getRequest() );
    assertFalse( response.isCommitted() );
    assertEquals( 0, providerCalls.get() );
  }
}
