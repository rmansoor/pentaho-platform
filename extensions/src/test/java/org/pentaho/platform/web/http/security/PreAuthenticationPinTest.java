/* Copyright (c) 2026 CrossWalk Data. All rights reserved. */
package org.pentaho.platform.web.http.security;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.web.authentication.preauth.PreAuthenticatedAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;

import jakarta.servlet.FilterChain;
import java.security.Principal;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

/**
 * Pins S4: {@link UsernameSubstringPreAuthenticatedProcessingFilter} takes the name of the container-authenticated
 * user principal (not a header or a request attribute) and optionally cuts the user name out of it with the first
 * capture group of a regular expression.
 */
public class PreAuthenticationPinTest {

  private UsernameSubstringPreAuthenticatedProcessingFilter filter;

  @Before
  public void setUp() {
    SecurityContextHolder.clearContext();
    filter = new UsernameSubstringPreAuthenticatedProcessingFilter();
  }

  @After
  public void tearDown() {
    SecurityContextHolder.clearContext();
  }

  private static MockHttpServletRequest requestFor( String principalName ) {
    MockHttpServletRequest request = new MockHttpServletRequest( "GET", "/Home" );
    if ( principalName != null ) {
      request.setUserPrincipal( (Principal) () -> principalName );
    }
    return request;
  }

  @Test
  public void withoutRegexThePrincipalNameIsUsedAsIs() {
    assertEquals( "DOM\\joe", filter.getPreAuthenticatedPrincipal( requestFor( "DOM\\joe" ) ) );
  }

  @Test
  public void firstCaptureGroupBecomesTheUserName() {
    filter.setRegex( ".+\\\\(.+)" );
    assertEquals( "joe", filter.getPreAuthenticatedPrincipal( requestFor( "DOM\\joe" ) ) );
  }

  @Test
  public void aPrincipalThatDoesNotMatchIsKept() {
    filter.setRegex( ".+\\\\(.+)" );
    assertEquals( "joe", filter.getPreAuthenticatedPrincipal( requestFor( "joe" ) ) );
  }

  @Test
  public void patternIsUsedWithFindSoItNeedNotMatchTheWholeName() {
    filter.setRegex( "^(\\w+)@" );
    assertEquals( "joe", filter.getPreAuthenticatedPrincipal( requestFor( "joe@example.org" ) ) );
  }

  @Test
  public void blankOrNullRegexDisablesExtraction() {
    filter.setRegex( ".+\\\\(.+)" );
    filter.setRegex( "  " );
    assertEquals( "DOM\\joe", filter.getPreAuthenticatedPrincipal( requestFor( "DOM\\joe" ) ) );
    filter.setRegex( ".+\\\\(.+)" );
    filter.setRegex( null );
    assertEquals( "DOM\\joe", filter.getPreAuthenticatedPrincipal( requestFor( "DOM\\joe" ) ) );
  }

  @Test
  public void noPrincipalGivesNoUser() {
    filter.setRegex( ".+\\\\(.+)" );
    MockHttpServletRequest request = requestFor( null );
    assertNull( filter.getPreAuthenticatedPrincipal( request ) );
    assertNull( request.getAttribute( UsernameSubstringPreAuthenticatedProcessingFilter.PENTAHO_ORIG_USER_PRINCIPAL ) );
  }

  @Test
  public void headersAreNotConsulted() {
    MockHttpServletRequest request = requestFor( null );
    request.addHeader( "REMOTE_USER", "joe" );
    request.addHeader( "Authorization", "Negotiate abc" );
    request.setRemoteUser( "joe" );
    assertNull( filter.getPreAuthenticatedPrincipal( request ) );
  }

  @Test
  public void originalPrincipalIsKeptInARequestAttribute() {
    filter.setRegex( ".+\\\\(.+)" );
    MockHttpServletRequest request = requestFor( "DOM\\joe" );
    filter.getPreAuthenticatedPrincipal( request );
    assertEquals( "DOM\\joe",
      request.getAttribute( UsernameSubstringPreAuthenticatedProcessingFilter.PENTAHO_ORIG_USER_PRINCIPAL ) );
    assertEquals( "PENTAHO_ORIG_USER_PRINCIPAL",
      UsernameSubstringPreAuthenticatedProcessingFilter.PENTAHO_ORIG_USER_PRINCIPAL );
  }

  @Test
  public void filterAuthenticatesTheExtractedNameWithPreAuthenticatedToken() throws Exception {
    AtomicReference<Authentication> submitted = new AtomicReference<>();
    AuthenticationManager manager = a -> {
      submitted.set( a );
      return a;
    };
    filter.setAuthenticationManager( manager );
    filter.setRegex( ".+\\\\(.+)" );
    filter.afterPropertiesSet();
    AtomicReference<Authentication> seen = new AtomicReference<>();
    FilterChain chain = ( req, res ) -> seen.set( SecurityContextHolder.getContext().getAuthentication() );

    filter.doFilter( requestFor( "DOM\\joe" ), new MockHttpServletResponse(), chain );

    assertEquals( PreAuthenticatedAuthenticationToken.class, submitted.get().getClass() );
    assertEquals( "joe", submitted.get().getPrincipal() );
    assertEquals( "N/A", submitted.get().getCredentials() );
    assertEquals( "joe", seen.get().getName() );
  }

  @Test
  public void filterWithoutPrincipalDoesNotAuthenticate() throws Exception {
    AtomicReference<Authentication> submitted = new AtomicReference<>();
    filter.setAuthenticationManager( a -> {
      submitted.set( a );
      return a;
    } );
    filter.afterPropertiesSet();
    AtomicReference<Authentication> seen = new AtomicReference<>();

    filter.doFilter( requestFor( null ), new MockHttpServletResponse(),
      ( req, res ) -> seen.set( SecurityContextHolder.getContext().getAuthentication() ) );

    assertNull( submitted.get() );
    assertNull( seen.get() );
  }
}
