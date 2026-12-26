/* Copyright (c) 2026 CrossWalk Data. All rights reserved. */

package org.pentaho.platform.web.http.request;

import jakarta.servlet.http.HttpServletRequest;
import org.junit.Test;
import org.springframework.mock.web.MockHttpServletRequest;

import java.io.BufferedReader;
import java.nio.charset.StandardCharsets;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;

public class MultiReadHttpServletRequestWrapperTest {

  private static MockHttpServletRequest formPost( String body ) {
    MockHttpServletRequest request = new MockHttpServletRequest( "POST", "/x" );
    request.setContentType( "application/x-www-form-urlencoded" );
    request.setCharacterEncoding( "UTF-8" );
    request.setContent( body.getBytes( StandardCharsets.UTF_8 ) );
    return request;
  }

  @Test
  public void testBodyCanBeReadTwice() throws Exception {
    MockHttpServletRequest request = new MockHttpServletRequest( "POST", "/x" );
    request.setContentType( "text/plain" );
    request.setContent( "hello".getBytes( StandardCharsets.UTF_8 ) );

    HttpServletRequest wrapper = MultiReadHttpServletRequestWrapper.wrap( request );

    assertArrayEquals( "hello".getBytes( StandardCharsets.UTF_8 ), wrapper.getInputStream().readAllBytes() );
    assertArrayEquals( "hello".getBytes( StandardCharsets.UTF_8 ), wrapper.getInputStream().readAllBytes() );

    BufferedReader reader = wrapper.getReader();
    assertEquals( "hello", reader.readLine() );
    assertEquals( "hello", wrapper.getReader().readLine() );
  }

  @Test
  public void testStreamReportsFinished() throws Exception {
    MockHttpServletRequest request = new MockHttpServletRequest( "POST", "/x" );
    request.setContent( "ab".getBytes( StandardCharsets.UTF_8 ) );

    jakarta.servlet.ServletInputStream in = MultiReadHttpServletRequestWrapper.wrap( request ).getInputStream();
    assertEquals( false, in.isFinished() );
    in.readAllBytes();
    assertEquals( true, in.isFinished() );
  }

  @Test
  public void testParametersAvailableAfterBodyRead() throws Exception {
    HttpServletRequest wrapper = MultiReadHttpServletRequestWrapper.wrap( formPost( "a=1&b=two+words" ) );

    wrapper.getInputStream().readAllBytes();

    assertEquals( "1", wrapper.getParameter( "a" ) );
    assertEquals( "two words", wrapper.getParameter( "b" ) );
    assertEquals( "a=1&b=two+words", new String( wrapper.getInputStream().readAllBytes(), StandardCharsets.UTF_8 ) );
  }

  @Test
  public void testParametersReadBeforeBodyKeepBodyAvailable() throws Exception {
    HttpServletRequest wrapper = MultiReadHttpServletRequestWrapper.wrap( formPost( "a=1" ) );

    assertEquals( "1", wrapper.getParameter( "a" ) );
    assertEquals( "a=1", new String( wrapper.getInputStream().readAllBytes(), StandardCharsets.UTF_8 ) );
  }

  @Test
  public void testUrlEncodedBodyAndQueryParameters() {
    MockHttpServletRequest request = formPost( "a=%C3%A9&a=2&c=%26" );
    request.setQueryString( "q=x%20y&a=0" );

    HttpServletRequest wrapper = MultiReadHttpServletRequestWrapper.wrap( request );

    assertEquals( "x y", wrapper.getParameter( "q" ) );
    assertArrayEquals( new String[] { "0", "\u00e9", "2" }, wrapper.getParameterValues( "a" ) );
    assertEquals( "&", wrapper.getParameter( "c" ) );
    assertNull( wrapper.getParameter( "missing" ) );
    assertEquals( 3, wrapper.getParameterMap().size() );
  }

  @Test
  public void testNonFormRequestDelegatesParameters() {
    MockHttpServletRequest request = new MockHttpServletRequest( "GET", "/x" );
    request.setParameter( "p", "v" );

    assertEquals( "v", MultiReadHttpServletRequestWrapper.wrap( request ).getParameter( "p" ) );
  }

  @Test
  public void testWrapIsIdempotent() {
    HttpServletRequest wrapper = MultiReadHttpServletRequestWrapper.wrap( new MockHttpServletRequest() );
    assertSame( wrapper, MultiReadHttpServletRequestWrapper.wrap( wrapper ) );
  }

  @Test
  @SuppressWarnings( "deprecation" )
  public void testLegacyClassStillReplaysBody() throws Exception {
    MockHttpServletRequest request = new MockHttpServletRequest( "POST", "/x" );
    request.setContent( "abc".getBytes( StandardCharsets.UTF_8 ) );

    HttpServletRequest legacy = new MultiReadHttpServletRequest( request );
    assertEquals( 3, legacy.getInputStream().readAllBytes().length );
    assertEquals( 3, legacy.getInputStream().readAllBytes().length );
  }
}
