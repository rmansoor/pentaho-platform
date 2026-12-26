/* Copyright (c) 2026 CrossWalk Data. All rights reserved. */

package org.pentaho.platform.web.http.security.matcher;

import org.junit.Test;
import org.springframework.mock.web.MockHttpServletRequest;

import java.util.Arrays;
import java.util.Collections;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class RequestMatchersTest {

  private static MockHttpServletRequest request( String method, String contextPath, String path ) {
    MockHttpServletRequest request = new MockHttpServletRequest( method, contextPath + path );
    request.setContextPath( contextPath );
    return request;
  }

  @Test
  public void testRegexMatchesFromStartOfPathWithoutContextPath() {
    RegexRequestMatcher matcher = new RegexRequestMatcher( "^/api/csrf/token\\b.*", "" );

    assertTrue( matcher.test( request( "GET", "/pentaho", "/api/csrf/token" ) ) );
    assertTrue( matcher.test( request( "GET", "/pentaho", "/api/csrf/token/more" ) ) );
    assertFalse( matcher.test( request( "GET", "/pentaho", "/x/api/csrf/token" ) ) );
    assertFalse( matcher.test( request( "GET", "/pentaho", "/api/csrf/tokens" ) ) );
  }

  @Test
  public void testRegexWithoutAnchorStillMatchesFromPosition0() {
    RegexRequestMatcher matcher = new RegexRequestMatcher( "/api", "" );

    assertTrue( matcher.test( request( "GET", "", "/api/x" ) ) );
    assertFalse( matcher.test( request( "GET", "", "/x/api" ) ) );
  }

  @Test
  public void testRegexRequiresContextPathToBeStripped() {
    RegexRequestMatcher matcher = new RegexRequestMatcher( "^/api\\b.*", "" );

    assertFalse( matcher.test( request( "GET", "/pentaho", "/pentaho/api" ) ) );
    assertTrue( matcher.test( request( "GET", "/pentaho", "/api" ) ) );
  }

  @Test
  public void testRegexMethodFiltering() {
    RegexRequestMatcher matcher = new RegexRequestMatcher( "^/api.*", "GET, POST\nput" );

    assertEquals( 3, matcher.getMethods().size() );
    assertTrue( matcher.test( request( "GET", "", "/api" ) ) );
    assertTrue( matcher.test( request( "POST", "", "/api" ) ) );
    assertTrue( matcher.test( request( "PUT", "", "/api" ) ) );
    assertFalse( matcher.test( request( "DELETE", "", "/api" ) ) );
    assertFalse( matcher.test( request( "GET", "", "/other" ) ) );
  }

  @Test
  public void testRegexSpaceSeparatedMethods() {
    RegexRequestMatcher matcher = new RegexRequestMatcher( "^/api.*", "GET POST" );

    assertTrue( matcher.test( request( "POST", "", "/api" ) ) );
    assertFalse( matcher.test( request( "PATCH", "", "/api" ) ) );
  }

  @Test
  public void testRegexEmptyMethodsMatchAnyMethod() {
    assertTrue( new RegexRequestMatcher( "^/api.*", "" ).test( request( "DELETE", "", "/api" ) ) );
    assertTrue( new RegexRequestMatcher( "^/api.*", (String) null ).test( request( "PATCH", "", "/api" ) ) );
    assertTrue( new RegexRequestMatcher( "^/api.*", Collections.<String>emptyList() )
      .test( request( "PATCH", "", "/api" ) ) );
  }

  @Test
  public void testRegexCaseInsensitive() {
    RegexRequestMatcher sensitive = new RegexRequestMatcher( "^/Api.*", Collections.<String>emptyList(), false );
    RegexRequestMatcher insensitive = new RegexRequestMatcher( "^/Api.*", Collections.<String>emptyList(), true );

    assertFalse( sensitive.test( request( "GET", "", "/api" ) ) );
    assertTrue( insensitive.test( request( "GET", "", "/api" ) ) );
  }

  @Test
  public void testOrAndAll() {
    HttpRequestMatcher or = new OrRequestMatcher( Arrays.asList(
      new RegexRequestMatcher( "^/a.*", "GET" ),
      new RegexRequestMatcher( "^/b.*", "" ) ) );

    assertTrue( or.test( request( "GET", "", "/a" ) ) );
    assertTrue( or.test( request( "POST", "", "/b" ) ) );
    assertFalse( or.test( request( "POST", "", "/a" ) ) );
    assertFalse( new OrRequestMatcher( Collections.emptyList() ).test( request( "GET", "", "/a" ) ) );

    assertTrue( new AllRequestMatcher().test( request( "TRACE", "", "/anything" ) ) );
  }

  @Test
  public void testMatchesDelegatesToTest() {
    assertTrue( new AllRequestMatcher().matches( request( "GET", "", "/" ) ) );
    assertFalse( new RegexRequestMatcher( "^/z", "" ).matches( request( "GET", "", "/" ) ) );
  }
}
