/* Copyright (c) 2026 CrossWalk Data. All rights reserved. */
package org.pentaho.platform.web.http.security;

import org.junit.After;
import org.junit.BeforeClass;
import org.junit.Before;
import org.junit.Test;
import org.pentaho.di.core.KettleClientEnvironment;
import org.pentaho.di.core.encryption.Encr;
import org.pentaho.platform.api.engine.IConfiguration;
import org.pentaho.platform.api.engine.ISystemConfig;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.authentication.WebAuthenticationDetails;

import jakarta.servlet.FilterChain;
import jakarta.servlet.http.HttpServletRequest;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Properties;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Pins S3: {@link RequestParameterAuthenticationFilter} and {@link RequestParameterFilterEntryPoint}.
 */
public class RequestParameterAuthenticationPinTest {

  private AuthenticationManager manager;
  private IConfiguration configuration;
  private Properties properties;
  private RequestParameterAuthenticationFilter filter;

  private final AtomicReference<HttpServletRequest> forwarded = new AtomicReference<>();
  private final AtomicReference<Authentication> seen = new AtomicReference<>();
  private int chainCalls;
  private final FilterChain chain = ( req, res ) -> {
    chainCalls++;
    forwarded.set( (HttpServletRequest) req );
    seen.set( SecurityContextHolder.getContext().getAuthentication() );
  };

  @BeforeClass
  public static void initEncoder() throws Exception {
    KettleClientEnvironment.init();
  }

  @Before
  public void setUp() throws Exception {
    SecurityContextHolder.clearContext();
    manager = mock( AuthenticationManager.class );
    when( manager.authenticate( any() ) ).thenAnswer( inv -> {
      Authentication a = inv.getArgument( 0 );
      if ( "joe".equals( a.getName() ) && "secret".equals( a.getCredentials() ) ) {
        return new UsernamePasswordAuthenticationToken( "joe", "secret",
          AuthorityUtils.createAuthorityList( "Authenticated" ) );
      }
      throw new BadCredentialsException( "Bad credentials" );
    } );

    properties = new Properties();
    properties.setProperty( "requestParameterAuthenticationEnabled", "true" );
    configuration = mock( IConfiguration.class );
    when( configuration.getProperties() ).thenReturn( properties );
    ISystemConfig systemConfig = mock( ISystemConfig.class );
    when( systemConfig.getConfiguration( "security" ) ).thenReturn( configuration );

    filter = new RequestParameterAuthenticationFilter();
    filter.setSystemConfig( systemConfig );
    filter.setAuthenticationManager( manager );
    filter.setAuthenticationEntryPoint( new RequestParameterFilterEntryPoint() );
    filter.afterPropertiesSet();
  }

  @After
  public void tearDown() {
    SecurityContextHolder.clearContext();
  }

  private static MockHttpServletRequest request( String user, String password ) {
    MockHttpServletRequest request = new MockHttpServletRequest( "GET", "/api/repos/x" );
    if ( user != null ) {
      request.setParameter( "userid", user );
    }
    if ( password != null ) {
      request.setParameter( "password", password );
    }
    return request;
  }

  @Test
  public void defaultParameterNamesAreUseridAndPassword() {
    assertEquals( "userid", filter.getUserNameParameter() );
    assertEquals( "password", filter.getPasswordParameter() );
    assertFalse( filter.isIgnoreFailure() );
  }

  @Test
  public void validParametersAuthenticateWhenEnabled() throws Exception {
    MockHttpServletResponse response = new MockHttpServletResponse();
    filter.doFilter( request( "joe", "secret" ), response, chain );

    assertEquals( 1, chainCalls );
    assertNotNull( seen.get() );
    assertEquals( "joe", seen.get().getName() );
    assertEquals( 200, response.getStatus() );
  }

  @Test
  public void passwordMayBeSentInTheEncryptedForm() throws Exception {
    filter.doFilter( request( "joe", Encr.encryptPasswordIfNotUsingVariables( "secret" ) ),
      new MockHttpServletResponse(), chain );
    assertEquals( "joe", seen.get().getName() );
  }

  @Test
  public void authenticationRequestCarriesWebDetails() throws Exception {
    filter.doFilter( request( "joe", "secret" ), new MockHttpServletResponse(), chain );
    org.mockito.ArgumentCaptor<Authentication> captor = org.mockito.ArgumentCaptor.forClass( Authentication.class );
    verify( manager ).authenticate( captor.capture() );
    assertTrue( captor.getValue().getDetails() instanceof WebAuthenticationDetails );
    assertEquals( "joe", captor.getValue().getPrincipal() );
  }

  @Test
  public void parametersAreIgnoredWhenDisabled() throws Exception {
    properties.setProperty( "requestParameterAuthenticationEnabled", "false" );
    MockHttpServletRequest request = request( "joe", "secret" );

    filter.doFilter( request, new MockHttpServletResponse(), chain );

    assertEquals( 1, chainCalls );
    assertSame( "the request is passed on untouched", request, forwarded.get() );
    assertNull( seen.get() );
    verify( manager, never() ).authenticate( any() );
  }

  @Test
  public void parametersAreIgnoredWhenPropertyIsMissing() throws Exception {
    properties.remove( "requestParameterAuthenticationEnabled" );
    filter.doFilter( request( "joe", "secret" ), new MockHttpServletResponse(), chain );
    assertNull( seen.get() );
    verify( manager, never() ).authenticate( any() );
  }

  @Test
  public void enabledFlagIsReadOnceAndKept() throws Exception {
    filter.doFilter( request( "joe", "secret" ), new MockHttpServletResponse(), chain );
    SecurityContextHolder.clearContext();
    properties.setProperty( "requestParameterAuthenticationEnabled", "false" );

    filter.doFilter( request( "joe", "secret" ), new MockHttpServletResponse(), chain );

    verify( manager, times( 2 ) ).authenticate( any() );
  }

  @Test
  public void customParameterNamesAreHonoured() throws Exception {
    filter.setUserNameParameter( "u" );
    filter.setPasswordParameter( "p" );
    MockHttpServletRequest request = new MockHttpServletRequest( "GET", "/api/repos/x" );
    request.setParameter( "u", "joe" );
    request.setParameter( "p", "secret" );

    filter.doFilter( request, new MockHttpServletResponse(), chain );

    assertEquals( "joe", seen.get().getName() );
  }

  @Test
  public void bothParametersAreRequired() throws Exception {
    filter.doFilter( request( "joe", null ), new MockHttpServletResponse(), chain );
    filter.doFilter( request( null, "secret" ), new MockHttpServletResponse(), chain );

    assertEquals( 2, chainCalls );
    assertNull( seen.get() );
    verify( manager, never() ).authenticate( any() );
  }

  @Test
  public void alreadyAuthenticatedSameUserIsNotAuthenticatedAgain() throws Exception {
    SecurityContextHolder.getContext().setAuthentication(
      new UsernamePasswordAuthenticationToken( "joe", "secret", AuthorityUtils.createAuthorityList( "Authenticated" ) ) );

    filter.doFilter( request( "joe", "secret" ), new MockHttpServletResponse(), chain );

    verify( manager, never() ).authenticate( any() );
    assertEquals( 1, chainCalls );
    assertEquals( "joe", seen.get().getName() );
  }

  @Test
  public void failureCallsEntryPointWith401AndStopsTheChain() throws Exception {
    MockHttpServletResponse response = new MockHttpServletResponse();

    filter.doFilter( request( "joe", "wrong" ), response, chain );

    assertEquals( 0, chainCalls );
    assertEquals( 401, response.getStatus() );
    assertEquals( "Bad credentials", response.getErrorMessage() );
    assertEquals( "", response.getContentAsString() );
    assertNull( response.getHeader( "WWW-Authenticate" ) );
    assertNull( SecurityContextHolder.getContext().getAuthentication() );
  }

  @Test
  public void failureWithIgnoreFailureContinuesTheChainUnauthenticated() throws Exception {
    filter.setIgnoreFailure( true );
    MockHttpServletResponse response = new MockHttpServletResponse();

    filter.doFilter( request( "joe", "wrong" ), response, chain );

    assertEquals( 1, chainCalls );
    assertEquals( 200, response.getStatus() );
    assertNull( seen.get() );
  }

  @Test
  public void entryPointSendsUnauthorizedWithTheExceptionMessage() throws Exception {
    MockHttpServletResponse response = new MockHttpServletResponse();
    new RequestParameterFilterEntryPoint().commence( new MockHttpServletRequest(), response,
      new BadCredentialsException( "Nope" ) );
    assertEquals( 401, response.getStatus() );
    assertEquals( "Nope", response.getErrorMessage() );
  }

  @Test
  public void downstreamGetsAWrapperWhoseBodyCanStillBeReadAfterParametersWereRead() throws Exception {
    byte[] body = "--b\r\nContent-Disposition: form-data; name=\"f\"\r\n\r\nvalue\r\n--b--\r\n"
      .getBytes( StandardCharsets.UTF_8 );
    MockHttpServletRequest request = new MockHttpServletRequest( "POST", "/api/repos/import" );
    request.setContentType( "multipart/form-data; boundary=b" );
    request.setContent( body );
    request.setParameter( "userid", "joe" );
    request.setParameter( "password", "secret" );

    AtomicReference<byte[]> firstRead = new AtomicReference<>();
    AtomicReference<byte[]> secondRead = new AtomicReference<>();
    FilterChain reading = ( req, res ) -> {
      forwarded.set( (HttpServletRequest) req );
      firstRead.set( readAll( req.getInputStream() ) );
      secondRead.set( readAll( req.getInputStream() ) );
    };

    filter.doFilter( request, new MockHttpServletResponse(), reading );

    assertNotSame( "the filter hands on a wrapper", request, forwarded.get() );
    assertEquals( "joe", forwarded.get().getParameter( "userid" ) );
    assertTrue( java.util.Arrays.equals( body, firstRead.get() ) );
    assertTrue( "the body can be read a second time", java.util.Arrays.equals( body, secondRead.get() ) );
  }

  @Test
  public void formEncodedBodyIsStillReadableDownstream() throws Exception {
    byte[] body = "userid=joe&password=secret&a=b".getBytes( StandardCharsets.UTF_8 );
    MockHttpServletRequest request = new MockHttpServletRequest( "POST", "/api/repos/x" );
    request.setContentType( "application/x-www-form-urlencoded" );
    request.setContent( body );
    request.setParameter( "userid", "joe" );
    request.setParameter( "password", "secret" );
    // A servlet container has already parsed the form body into parameters. Downstream, the wrapper serves the body
    // rebuilt from those parameters, so the body parameters must be present as parameters too.
    request.setParameter( "a", "b" );
    AtomicReference<byte[]> read = new AtomicReference<>();

    filter.doFilter( request, new MockHttpServletResponse(), ( req, res ) -> read.set( readAll( req.getInputStream() ) ) );

    assertEquals( "userid=joe&password=secret&a=b", new String( read.get(), StandardCharsets.UTF_8 ) );
  }

  private static byte[] readAll( InputStream in ) throws java.io.IOException {
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    byte[] buf = new byte[256];
    int n;
    while ( ( n = in.read( buf ) ) > 0 ) {
      out.write( buf, 0, n );
    }
    return out.toByteArray();
  }
}
