/* Copyright (c) 2026 CrossWalk Data. All rights reserved. */

package org.pentaho.platform.web.http.security;

import org.apache.commons.logging.Log;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.pentaho.di.core.KettleClientEnvironment;
import org.pentaho.platform.api.engine.IConfiguration;
import org.pentaho.platform.api.engine.ISystemConfig;
import org.pentaho.platform.engine.security.SignInGuard;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.authentication.event.AuthenticationFailureBadCredentialsEvent;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.authentication.AuthenticationFailureHandler;
import org.springframework.security.web.authentication.WebAuthenticationDetails;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.Locale;
import java.util.Optional;
import java.util.Properties;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** CWBA-948: the sign-in guard on every password sign-in path, the 429 answer and the sign-in page's lock message. */
public class SignInLocksTest {

  private static final String ADDRESS = "192.168.0.25";
  private static final Instant NOW = Instant.parse( "2026-12-26T14:00:00Z" );

  private SignInGuard guard;
  private AuthenticationManager manager;
  private Log savedAudit;

  @Before
  public void setUp() throws Exception {
    KettleClientEnvironment.init();
    guard = new SignInGuard();
    manager = mock( AuthenticationManager.class );
    when( manager.authenticate( any() ) ).thenAnswer( i -> {
      Authentication a = i.getArgument( 0 );
      return new UsernamePasswordAuthenticationToken( a.getName(), null, AuthorityUtils.NO_AUTHORITIES );
    } );
    savedAudit = SignInLocks.AUDIT;
    SecurityContextHolder.clearContext();
  }

  @After
  public void tearDown() {
    SignInLocks.AUDIT = savedAudit;
    SecurityContextHolder.clearContext();
  }

  private void fail( String key, int times ) {
    for ( int i = 0; i < times; i++ ) {
      guard.loginFailed( key );
    }
  }

  // Basic auth

  private PentahoBasicProcessingFilter basicFilter() {
    PentahoBasicProcessingFilter f = new PentahoBasicProcessingFilter( manager, mock( AuthenticationEntryPoint.class ) );
    f.setLoginAttemptService( guard );
    return f;
  }

  private MockHttpServletRequest basic( String name ) {
    MockHttpServletRequest r = new MockHttpServletRequest( "GET", "/pentaho/api/repo/files/children" );
    r.setRemoteAddr( ADDRESS );
    r.addHeader( "Authorization", "Basic " + Base64.getEncoder()
      .encodeToString( ( name + ":secret" ).getBytes( StandardCharsets.UTF_8 ) ) );
    return r;
  }

  @Test
  public void basicAuthIsRefusedWith429WhileTheAccountIsLocked() throws Exception {
    fail( SignInGuard.accountKey( "kim" ), 5 );
    MockHttpServletResponse res = new MockHttpServletResponse();
    MockFilterChain chain = new MockFilterChain();
    basicFilter().doFilter( basic( "kim" ), res, chain );

    assertEquals( 429, res.getStatus() );
    long retry = Long.parseLong( res.getHeader( "Retry-After" ) );
    assertTrue( "first account lock is a minute: " + retry, retry > 0 && retry <= 60 );
    assertFalse( "the body doesn't say what is locked", res.getContentAsString().contains( "account" ) );
    verify( manager, never() ).authenticate( any() );
    assertNull( "the chain stops", chain.getRequest() );
  }

  @Test
  public void basicAuthIsRefusedWhileTheAddressIsLocked() throws Exception {
    fail( SignInGuard.addressKey( ADDRESS ), 20 );
    MockHttpServletRequest req = basic( "ana" );
    req.addHeader( "X-Forwarded-For", "198.51.100.9" );
    MockHttpServletResponse res = new MockHttpServletResponse();
    basicFilter().doFilter( req, res, new MockFilterChain() );
    assertEquals( 429, res.getStatus() );
    verify( manager, never() ).authenticate( any() );
  }

  @Test
  public void basicAuthSignsInWhenNotLockedAndClearsTheAccountCountOnly() throws Exception {
    fail( SignInGuard.accountKey( "kim" ), 4 );
    fail( SignInGuard.addressKey( ADDRESS ), 19 );
    MockHttpServletResponse res = new MockHttpServletResponse();
    MockFilterChain chain = new MockFilterChain();
    basicFilter().doFilter( basic( "kim" ), res, chain );

    assertEquals( 200, res.getStatus() );
    assertNotNull( chain.getRequest() );
    assertEquals( "account count cleared", Integer.valueOf( 0 ),
      guard.getAllAttempts().getOrDefault( SignInGuard.accountKey( "kim" ), 0 ) );
    guard.loginFailed( SignInGuard.addressKey( ADDRESS ) );
    assertTrue( "the address kept its count", guard.isBlocked( SignInGuard.addressKey( ADDRESS ) ) );
  }

  @Test
  public void aSessionAlreadySignedInAsThatUserIsNotRefused() throws Exception {
    SecurityContextHolder.getContext().setAuthentication(
      new UsernamePasswordAuthenticationToken( "kim", null, AuthorityUtils.NO_AUTHORITIES ) );
    fail( SignInGuard.accountKey( "kim" ), 5 );
    MockHttpServletResponse res = new MockHttpServletResponse();
    MockFilterChain chain = new MockFilterChain();
    basicFilter().doFilter( basic( "kim" ), res, chain );
    assertEquals( 200, res.getStatus() );
    assertNotNull( chain.getRequest() );
  }

  @Test
  public void withoutAGuardBasicAuthBehavesAsBefore() throws Exception {
    fail( SignInGuard.accountKey( "kim" ), 5 );
    PentahoBasicProcessingFilter f = new PentahoBasicProcessingFilter( manager, mock( AuthenticationEntryPoint.class ) );
    MockHttpServletResponse res = new MockHttpServletResponse();
    f.doFilter( basic( "kim" ), res, new MockFilterChain() );
    assertEquals( 200, res.getStatus() );
    verify( manager ).authenticate( any() );
  }

  // password in the address

  private RequestParameterAuthenticationFilter parameterFilter( boolean ignoreFailure ) {
    RequestParameterAuthenticationFilter f = new RequestParameterAuthenticationFilter();
    f.setAuthenticationManager( manager );
    f.setAuthenticationEntryPoint( mock( AuthenticationEntryPoint.class ) );
    f.setIgnoreFailure( ignoreFailure );
    f.setLoginAttemptService( guard );
    Properties properties = new Properties();
    properties.setProperty( "requestParameterAuthenticationEnabled", "true" );
    IConfiguration config = mock( IConfiguration.class );
    ISystemConfig systemConfig = mock( ISystemConfig.class );
    try {
      doReturn( properties ).when( config ).getProperties();
    } catch ( Exception e ) {
      throw new IllegalStateException( e );
    }
    doReturn( config ).when( systemConfig ).getConfiguration( "security" );
    f.setSystemConfig( systemConfig );
    return f;
  }

  private MockHttpServletRequest parameters( String name ) {
    MockHttpServletRequest r = new MockHttpServletRequest( "GET", "/pentaho/kettle/status" );
    r.setRemoteAddr( ADDRESS );
    r.addParameter( "userid", name );
    r.addParameter( "password", "secret" );
    return r;
  }

  @Test
  public void aPasswordInTheAddressIsRefusedWith429WhileLocked() throws Exception {
    fail( SignInGuard.accountKey( "kim" ), 5 );
    MockHttpServletResponse res = new MockHttpServletResponse();
    MockFilterChain chain = new MockFilterChain();
    parameterFilter( false ).doFilter( parameters( "kim" ), res, chain );
    assertEquals( 429, res.getStatus() );
    assertNotNull( res.getHeader( "Retry-After" ) );
    verify( manager, never() ).authenticate( any() );
    assertNull( chain.getRequest() );
  }

  @Test
  public void withIgnoreFailureALockedSignInGoesOnUnauthenticated() throws Exception {
    fail( SignInGuard.accountKey( "kim" ), 5 );
    MockHttpServletResponse res = new MockHttpServletResponse();
    MockFilterChain chain = new MockFilterChain();
    parameterFilter( true ).doFilter( parameters( "kim" ), res, chain );
    assertEquals( 200, res.getStatus() );
    assertNotNull( chain.getRequest() );
    assertNull( SecurityContextHolder.getContext().getAuthentication() );
    verify( manager, never() ).authenticate( any() );
  }

  @Test
  public void aPasswordInTheAddressSignsInWhenNotLockedAndClearsTheAccount() throws Exception {
    fail( SignInGuard.accountKey( "kim" ), 4 );
    MockHttpServletResponse res = new MockHttpServletResponse();
    parameterFilter( false ).doFilter( parameters( "kim" ), res, new MockFilterChain() );
    assertEquals( 200, res.getStatus() );
    assertEquals( "kim", SecurityContextHolder.getContext().getAuthentication().getName() );
    assertEquals( Integer.valueOf( 0 ), guard.getAllAttempts().getOrDefault( SignInGuard.accountKey( "kim" ), 0 ) );
  }

  // the sign-in form

  private MockHttpServletRequest form( String name ) {
    MockHttpServletRequest r = new MockHttpServletRequest( "POST", "/pentaho/j_spring_security_check" );
    r.setRemoteAddr( ADDRESS );
    r.addParameter( "username", name );
    r.addParameter( "password", "wrong" );
    return r;
  }

  @Test
  public void aRefusalOnTheFormCarriesWhenTheLockEnds() {
    fail( SignInGuard.accountKey( "kim" ), 5 );
    PreventBruteForceUsernamePasswordAuthenticationFilter f =
      new PreventBruteForceUsernamePasswordAuthenticationFilter( guard );
    f.setAuthenticationManager( manager );
    try {
      f.attemptAuthentication( form( "kim" ), new MockHttpServletResponse() );
      throw new AssertionError( "expected a refusal" );
    } catch ( PreventBruteForceException e ) {
      assertEquals( guard.lockedUntil( "kim", ADDRESS ).get(), e.getLockedUntil() );
    }
  }

  @Test
  public void theFailureThatStartsALockAlreadyShowsTheLock() throws Exception {
    PreventBruteForceUsernamePasswordAuthenticationFilter f =
      new PreventBruteForceUsernamePasswordAuthenticationFilter( guard );
    AuthenticationFailureHandler handler = mock( AuthenticationFailureHandler.class );
    f.setAuthenticationFailureHandler( handler );
    fail( SignInGuard.accountKey( "kim" ), 5 ); // the listener has counted the failure by the time Spring calls back
    f.unsuccessfulAuthentication( form( "kim" ), new MockHttpServletResponse(), new BadCredentialsException( "no" ) );
    verify( handler ).onAuthenticationFailure( any(), any(),
      argThat( e -> e instanceof PreventBruteForceException
        && ( (PreventBruteForceException) e ).getLockedUntil() != null ) );
  }

  @Test
  public void anOrdinaryFailureStaysAnOrdinaryFailure() throws Exception {
    PreventBruteForceUsernamePasswordAuthenticationFilter f =
      new PreventBruteForceUsernamePasswordAuthenticationFilter( guard );
    AuthenticationFailureHandler handler = mock( AuthenticationFailureHandler.class );
    f.setAuthenticationFailureHandler( handler );
    AuthenticationException bad = new BadCredentialsException( "no" );
    f.unsuccessfulAuthentication( form( "kim" ), new MockHttpServletResponse(), bad );
    verify( handler ).onAuthenticationFailure( any(), any(), argThat( e -> e == bad ) );
  }

  // the audit line

  @Test
  public void eachNewLockWritesOneWarnLineAndNoPassword() {
    Log audit = mock( Log.class );
    when( audit.isWarnEnabled() ).thenReturn( true );
    SignInLocks.AUDIT = audit;
    PreventBruteForceAuthenticationFailureListener listener = new PreventBruteForceAuthenticationFailureListener( guard );
    MockHttpServletRequest req = form( "nobody-here" );
    UsernamePasswordAuthenticationToken attempt = new UsernamePasswordAuthenticationToken( "nobody-here", "hunter2" );
    attempt.setDetails( new WebAuthenticationDetails( req ) );
    AuthenticationFailureBadCredentialsEvent event =
      new AuthenticationFailureBadCredentialsEvent( attempt, new BadCredentialsException( "no" ) );

    for ( int i = 0; i < 4; i++ ) {
      listener.onApplicationEvent( event );
    }
    verify( audit, never() ).warn( any() );
    listener.onApplicationEvent( event );
    verify( audit, times( 1 ) ).warn( contains( "sign-in lock: account" ) );
    verify( audit, never() ).warn( contains( "hunter2" ) );
    verify( audit, never() ).warn( contains( "nobody-here" ) );
  }

  // helpers and the page

  @Test
  public void retryAfterRoundsUpAndIsAtLeastOneSecond() {
    assertEquals( 1, SignInLocks.retryAfterSeconds( NOW, NOW ) );
    assertEquals( 1, SignInLocks.retryAfterSeconds( NOW.plusMillis( 1 ), NOW ) );
    assertEquals( 61, SignInLocks.retryAfterSeconds( NOW.plusMillis( 60_001 ), NOW ) );
  }

  @Test
  public void thePageShowsOnlyALockTheServerRecordedAndOnlyWhileItLasts() {
    Clock clock = Clock.fixed( NOW, ZoneOffset.UTC );
    Instant until = NOW.plus( Duration.ofMinutes( 4 ) );
    assertEquals( Optional.of( until ),
      SignInLocks.lockShownOnPage( new PreventBruteForceException( "x", until ), clock ) );
    assertEquals( Optional.empty(),
      SignInLocks.lockShownOnPage( new PreventBruteForceException( "x", NOW.minusSeconds( 1 ) ), clock ) );
    assertEquals( Optional.empty(), SignInLocks.lockShownOnPage( new PreventBruteForceException( "x" ), clock ) );
    assertEquals( Optional.empty(), SignInLocks.lockShownOnPage( new BadCredentialsException( "x" ), clock ) );
    assertEquals( Optional.empty(), SignInLocks.lockShownOnPage( "2099-01-01T00:00:00Z", clock ) );
    assertEquals( Optional.empty(), SignInLocks.lockShownOnPage( null, clock ) );
  }

  @Test
  public void minutesAndTimeForThePage() {
    Clock clock = Clock.fixed( NOW, ZoneOffset.UTC );
    assertEquals( 1, SignInLocks.minutesLeft( NOW.plusSeconds( 5 ), clock ) );
    assertEquals( 4, SignInLocks.minutesLeft( NOW.plusSeconds( 3 * 60 + 1 ), clock ) );
    assertEquals( "14:32", SignInLocks.timeText( NOW.plusSeconds( 32 * 60 ), Locale.GERMANY, ZoneId.of( "UTC" ) ) );
    assertTrue( SignInLocks.timeText( NOW.plusSeconds( 32 * 60 ), Locale.US, ZoneId.of( "UTC" ) )
      .matches( "2:32[\\s\\u202f]?PM" ) );
  }

  @Test
  public void anotherLoginAttemptServiceStillBlocks() {
    org.pentaho.platform.api.security.ILoginAttemptService other =
      mock( org.pentaho.platform.api.security.ILoginAttemptService.class );
    when( other.isBlocked( SignInGuard.accountKey( "kim" ) ) ).thenReturn( true );
    Clock clock = Clock.fixed( NOW, ZoneOffset.UTC );
    assertEquals( Optional.of( NOW.plus( SignInLocks.UNKNOWN_END ) ),
      SignInLocks.lockedUntil( other, "kim", ADDRESS, clock ) );
    assertFalse( SignInLocks.lockedUntil( other, "ana", ADDRESS, clock ).isPresent() );
    assertFalse( SignInLocks.lockedUntil( null, "kim", ADDRESS, clock ).isPresent() );
  }
}
