/*! ******************************************************************************
 *
 * Pentaho
 *
 * Copyright (C) 2024 - 2026 by Pentaho Canada Inc. : http://www.pentaho.com
 *
 * Use of this software is governed by the Business Source License included
 * in the LICENSE.TXT file.
 *
 * Change Date: 2030-06-15
 ******************************************************************************/



package org.pentaho.platform.web.servlet;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.mockito.InOrder;
import org.mockito.MockedStatic;
import org.mockito.junit.MockitoJUnitRunner;
import org.pentaho.platform.api.engine.ICacheManager;
import org.pentaho.platform.api.engine.IPluginManager;
import org.pentaho.platform.web.http.MessageFormatUtils;

import jakarta.servlet.ServletOutputStream;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.nullable;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.when;
import static org.pentaho.platform.web.servlet.GenericServlet.CACHE_FILE;

@RunWith( MockitoJUnitRunner.class )
public class GenericServletTest {
  private GenericServlet genericServlet;
  private HttpServletRequest request;
  private IPluginManager pluginManager;
  private ICacheManager cacheManager;

  @Before
  public void setUp() {
    genericServlet = spy( new GenericServlet() );
    request = mock( HttpServletRequest.class );
    pluginManager = mock( IPluginManager.class );
    cacheManager = mock( ICacheManager.class );

    doReturn( pluginManager ).when( genericServlet ).getPluginManager( request );
    doReturn( cacheManager ).when( genericServlet ).getCacheManager();
  }

  /**
   * Created by dstepanov on 01/06/17.
   */
  @Test
  public void testDoGet() throws Exception {
    when( request.getPathInfo() ).thenReturn( "/somePath" );

    HttpServletResponse response = mock( HttpServletResponse.class );
    ServletOutputStream servletOutputStream = mock( ServletOutputStream.class );
    when( response.getOutputStream() ).thenReturn( servletOutputStream );
    doNothing().when( servletOutputStream ).write( byte[].class.cast( any() ) );

    doReturn( null ).when( genericServlet ).getPluginManager( request );

    InOrder orderInvocation = inOrder( request );
    genericServlet.doGet( request, response );
    orderInvocation.verify( request ).getServletPath();
    orderInvocation.verify( request ).getPathInfo();
    orderInvocation.verify( request ).getParameterMap();
    orderInvocation.verify( request ).getParameter( nullable( String.class ) );
    orderInvocation.verify( request ).getInputStream();
  }

  /**
   * CWBA-1514: the "unknown content plugin" page is HTML and the server sends nosniff, so it must say so; without a
   * Content-Type browsers show the markup as plain text.
   */
  @Test
  public void testUnknownContentGeneratorIsHtml() throws Exception {
    when( request.getPathInfo() ).thenReturn( "/no-such-plugin/x" );
    when( request.getHeaderNames() ).thenReturn( java.util.Collections.emptyEnumeration() );
    HttpServletResponse response = mock( HttpServletResponse.class );
    ByteArrayOutputStream body = new ByteArrayOutputStream();
    when( response.getOutputStream() ).thenReturn( new ServletOutputStream() {
      @Override public boolean isReady() { return true; }
      @Override public void setWriteListener( jakarta.servlet.WriteListener l ) { }
      @Override public void write( int b ) { body.write( b ); }
    } );
    doReturn( null ).when( pluginManager ).getBean( "no-such-plugin" );

    genericServlet.doGet( request, response );

    InOrder order = inOrder( response );
    order.verify( response ).setContentType( "text/html; charset=UTF-8" );
    order.verify( response ).getOutputStream();
    assertTrue( body.toString( java.nio.charset.StandardCharsets.UTF_8 ).contains( "no-such-plugin" ) );
  }

  private ByteArrayOutputStream captureBody( HttpServletResponse response ) throws Exception {
    ByteArrayOutputStream body = new ByteArrayOutputStream();
    when( response.getOutputStream() ).thenReturn( new ServletOutputStream() {
      @Override public boolean isReady() { return true; }
      @Override public void setWriteListener( jakarta.servlet.WriteListener l ) { }
      @Override public void write( int b ) { body.write( b ); }
    } );
    return body;
  }

  /**
   * CWBA-1514: an unknown plugin id makes getBean throw ("No class registered for id ..."); the failure page written by
   * the catch branch must be text/html too, escaped, and written as UTF-8.
   */
  @Test
  public void testContentGeneratorFailureIsHtml() throws Exception {
    when( request.getPathInfo() ).thenReturn( "/no-such-plugin/x" );
    when( request.getHeaderNames() ).thenReturn( java.util.Collections.emptyEnumeration() );
    HttpServletResponse response = mock( HttpServletResponse.class );
    ByteArrayOutputStream body = captureBody( response );
    doThrow( new IllegalStateException( "No class registered for id <b>no-such-plugin</b> \u00e9" ) )
      .when( pluginManager ).getBean( "no-such-plugin" );

    genericServlet.doGet( request, response );

    InOrder order = inOrder( response );
    order.verify( response ).setContentType( "text/html; charset=UTF-8" );
    order.verify( response ).getOutputStream();
    String page = body.toString( java.nio.charset.StandardCharsets.UTF_8 );
    assertTrue( page, page.contains( "no-such-plugin" ) );
    assertFalse( page, page.contains( "<b>" ) );
    assertFalse( page, page.contains( "!GenericServlet" ) );
    assertTrue( page, page.contains( "\u00e9" ) || page.contains( "&#233;" ) || page.contains( "&eacute;" ) );
  }

  /** CWBA-1514 with the message formatter present (as on a server): its page is sent as text/html, UTF-8. */
  @Test
  public void testFormatterFailurePageIsHtml() throws Exception {
    when( request.getPathInfo() ).thenReturn( "/no-such-plugin/x" );
    when( request.getHeaderNames() ).thenReturn( java.util.Collections.emptyEnumeration() );
    HttpServletResponse response = mock( HttpServletResponse.class );
    ByteArrayOutputStream body = captureBody( response );
    doThrow( new IllegalStateException( "No class registered for id no-such-plugin" ) )
      .when( pluginManager ).getBean( "no-such-plugin" );
    try ( MockedStatic<MessageFormatUtils> formatter = mockStatic( MessageFormatUtils.class ) ) {
      formatter.when( () -> MessageFormatUtils.formatFailureMessage( eq( "text/html" ), any(), any( StringBuffer.class ),
        any() ) ).thenAnswer( a -> {
          ( (StringBuffer) a.getArgument( 2 ) ).append( "<html><head><title>Error</title></head><body>Failed "
            + "\u00e9</body></html>" );
          return null;
        } );

      genericServlet.doGet( request, response );
    }

    InOrder order = inOrder( response );
    order.verify( response ).setContentType( "text/html; charset=UTF-8" );
    order.verify( response ).getOutputStream();
    assertTrue( body.toString( java.nio.charset.StandardCharsets.UTF_8 ).contains( "<title>Error</title>" ) );
    assertTrue( body.toString( java.nio.charset.StandardCharsets.UTF_8 ).contains( "Failed \u00e9" ) );
  }

  /** A content generator that already committed its response keeps its own type when it then fails. */
  @Test
  public void testCommittedResponseKeepsItsType() throws Exception {
    when( request.getPathInfo() ).thenReturn( "/no-such-plugin/x" );
    when( request.getHeaderNames() ).thenReturn( java.util.Collections.emptyEnumeration() );
    HttpServletResponse response = mock( HttpServletResponse.class );
    captureBody( response );
    when( response.isCommitted() ).thenReturn( true );
    doThrow( new IllegalStateException( "boom" ) ).when( pluginManager ).getBean( "no-such-plugin" );

    genericServlet.doGet( request, response );

    verify( response, never() ).setContentType( any() );
  }

  @Test
  public void testMissingPluginManagerIsHtml() throws Exception {
    when( request.getPathInfo() ).thenReturn( "/somePath" );
    HttpServletResponse response = mock( HttpServletResponse.class );
    when( response.getOutputStream() ).thenReturn( mock( ServletOutputStream.class ) );
    doReturn( null ).when( genericServlet ).getPluginManager( request );

    genericServlet.doGet( request, response );

    InOrder order = inOrder( response );
    order.verify( response ).setContentType( "text/html; charset=UTF-8" );
    order.verify( response ).getOutputStream();
  }

  // region isStaticResource( request ) tests
  @Test
  @SuppressWarnings( {"deprecation"} )
  public void testIsStaticResource_True() {
    when( request.getServletPath() ).thenReturn( "/content" );
    when( request.getPathInfo() ).thenReturn( "/my-plugin/resource.js" );
    when( pluginManager.getServicePlugin( "/my-plugin/resource.js" ) ).thenReturn( "my-plugin" );
    when( pluginManager.isStaticResource( "/my-plugin/resource.js" ) ).thenReturn( true );
    when( pluginManager.getStaticResource( "/my-plugin/resource.js" ) ).thenReturn( mock( InputStream.class ) );

    boolean result = genericServlet.isStaticResource( request );
    assertTrue( result );
  }

  @Test
  @SuppressWarnings( { "deprecation" } )
  public void testIsStaticResource_True_ReadFromCache() {
    when( request.getServletPath() ).thenReturn( "/content" );
    when( request.getPathInfo() ).thenReturn( "/my-plugin/resource.js" );
    when( pluginManager.getServicePlugin( "/my-plugin/resource.js" ) ).thenReturn( "my-plugin" );
    when( pluginManager.isStaticResource( "/my-plugin/resource.js" ) ).thenReturn( true );

    when( pluginManager.getPluginSetting( eq( "my-plugin" ), eq( "settings/cache" ), any() ) )
      .thenReturn( "true" );
    when( cacheManager.getFromRegionCache( CACHE_FILE, "/my-plugin/resource.js" ) ).thenReturn(
      mock( ByteArrayOutputStream.class ) );

    boolean result = genericServlet.isStaticResource( request );
    assertTrue( result );
  }


  @Test
  public void testIsStaticResource_False_NotSameServletPath() {
    when( request.getServletPath() ).thenReturn( "/other" );
    when( request.getPathInfo() ).thenReturn( "/my-plugin/resource.js" );

    boolean result = genericServlet.isStaticResource( request );
    assertFalse( result );
  }

  @Test
  public void testIsStaticResource_False_NullPathInfo() {
    when( request.getPathInfo() ).thenReturn( null );

    boolean result = genericServlet.isStaticResource( request );
    assertFalse( result );
  }

  @Test
  public void testIsStaticResource_False_EmptyPathInfo() {
    when( request.getPathInfo() ).thenReturn( "" );

    boolean result = genericServlet.isStaticResource( request );
    assertFalse( result );
  }

  @Test
  public void testIsStaticResource_False_RootPathInfo() {
    when( request.getServletPath() ).thenReturn( "/content" );
    when( request.getPathInfo() ).thenReturn( "/" );

    boolean result = genericServlet.isStaticResource( request );
    assertFalse( result );
  }

  @Test
  public void testIsStaticResource_False_NoPluginManager() {
    doReturn( null ).when( genericServlet ).getPluginManager( request );
    when( request.getServletPath() ).thenReturn( "/content" );
    when( request.getPathInfo() ).thenReturn( "/my-plugin/resource.js" );

    boolean result = genericServlet.isStaticResource( request );
    assertFalse( result );
  }

  @Test
  @SuppressWarnings( {"deprecation"} )
  public void testIsStaticResource_False_NoAssociatedPlugin() {
    when( request.getServletPath() ).thenReturn( "/content" );
    when( request.getPathInfo() ).thenReturn( "/my-plugin/resource.js" );
    when( pluginManager.getServicePlugin( "/my-plugin/resource.js" ) ).thenReturn( null );

    boolean result = genericServlet.isStaticResource( request );
    assertFalse( result );
  }

  @Test
  @SuppressWarnings( {"deprecation"} )
  public void testIsStaticResource_False_NotAStaticResourceUrl() {
    when( request.getServletPath() ).thenReturn( "/content" );
    when( request.getPathInfo() ).thenReturn( "/my-plugin/resource.js" );
    when( pluginManager.getServicePlugin( "/my-plugin/resource.js" ) ).thenReturn( "my-plugin" );
    when( pluginManager.isStaticResource( "/my-plugin/resource.js" ) ).thenReturn( false );

    boolean result = genericServlet.isStaticResource( request );
    assertFalse( result );
  }

  @Test
  @SuppressWarnings( { "deprecation" } )
  public void testIsStaticResource_False_NotAnExistingStaticResource() {
    when( request.getServletPath() ).thenReturn( "/content" );
    when( request.getPathInfo() ).thenReturn( "/my-plugin/resource.js" );
    when( pluginManager.getServicePlugin( "/my-plugin/resource.js" ) ).thenReturn( "my-plugin" );
    when( pluginManager.isStaticResource( "/my-plugin/resource.js" ) ).thenReturn( true );
    when( pluginManager.getStaticResource( "/my-plugin/resource.js" ) ).thenReturn( null );

    boolean result = genericServlet.isStaticResource( request );
    assertFalse( result );
  }

  @Test
  @SuppressWarnings( { "deprecation" } )
  public void testIsStaticResource_False_NotAnExistingStaticResourceAndCacheEnabled() {
    when( request.getServletPath() ).thenReturn( "/content" );
    when( request.getPathInfo() ).thenReturn( "/my-plugin/resource.js" );
    when( pluginManager.getServicePlugin( "/my-plugin/resource.js" ) ).thenReturn( "my-plugin" );
    when( pluginManager.isStaticResource( "/my-plugin/resource.js" ) ).thenReturn( true );

    when( pluginManager.getPluginSetting( eq( "my-plugin" ), eq( "settings/cache" ), any() ) )
      .thenReturn( "true" );
    when( cacheManager.getFromRegionCache( CACHE_FILE, "/my-plugin/resource.js" ) ).thenReturn( null );

    when( pluginManager.getStaticResource( "/my-plugin/resource.js" ) ).thenReturn( null );

    boolean result = genericServlet.isStaticResource( request );
    assertFalse( result );
  }

  // endregion
}
