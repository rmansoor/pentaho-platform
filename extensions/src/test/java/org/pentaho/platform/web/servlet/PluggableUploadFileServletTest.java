/*!
 *
 * This program is free software; you can redistribute it and/or modify it under the
 * terms of the GNU Lesser General Public License, version 2.1 as published by the Free Software
 * Foundation.
 *
 * You should have received a copy of the GNU Lesser General Public License along with this
 * program; if not, you can obtain a copy at http://www.gnu.org/licenses/old-licenses/lgpl-2.1.html
 * or from the Free Software Foundation, Inc.,
 * 51 Franklin Street, Fifth Floor, Boston, MA 02110-1301 USA.
 *
 * This program is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY;
 * without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.
 * See the GNU Lesser General Public License for more details.
 *
 *
 * Copyright (c) 2002-2021 Hitachi Vantara. All rights reserved.
 *
 */

package org.pentaho.platform.web.servlet;

import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.mockito.MockedStatic;
import org.mockito.Mockito;
import org.pentaho.platform.api.engine.IPluginManager;
import org.pentaho.platform.api.engine.IApplicationContext;
import org.pentaho.platform.engine.core.system.PentahoSystem;

import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.nullable;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.when;
import static org.junit.Assert.assertTrue;


public class PluggableUploadFileServletTest {

  PluggableUploadFileServlet pluggableUploadFileServlet;
  HttpServletRequest httpServletRequest;
  HttpServletResponse httpServletResponse;

  @Before
  public void setUp() throws Exception {
    pluggableUploadFileServlet = spy( new PluggableUploadFileServlet() );
    httpServletRequest = mock( HttpServletRequest.class );
    httpServletResponse = mock( HttpServletResponse.class );
  }

  @Test
  public void testXSSUsingPathInfo() throws Exception {
    when( httpServletRequest.getPathInfo() ).thenReturn( "<script>alert('XSS')</script>" );
    IPluginManager pluginManager = mock( IPluginManager.class );
    when( pluginManager.isBeanRegistered( nullable( String.class ) ) ).thenReturn( false );
    PentahoSystem.registerObject( pluginManager );
    try ( StringWriter stringWriter = new StringWriter();
          PrintWriter printWriter = new PrintWriter( stringWriter ) ) {
      when( httpServletResponse.getWriter() ).thenReturn( printWriter );
      pluggableUploadFileServlet.doPost( httpServletRequest, httpServletResponse );
      assertTrue( stringWriter.toString().contains( "&lt;script&gt;alert(&#39;XSS&#39;)&lt;/script&gt;" ) );
    }
  }

  private static final String BOUNDARY = "----uploadTestBoundary";

  @Rule
  public TemporaryFolder tmp = new TemporaryFolder();

  private static byte[] multipartBody( String fieldName, String fileName, byte[] content ) throws IOException {
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    out.write( ( "--" + BOUNDARY + "\r\n"
      + "Content-Disposition: form-data; name=\"note\"\r\n\r\nhello\r\n"
      + "--" + BOUNDARY + "\r\n"
      + "Content-Disposition: form-data; name=\"" + fieldName + "\"; filename=\"" + fileName + "\"\r\n"
      + "Content-Type: application/octet-stream\r\n\r\n" ).getBytes( StandardCharsets.UTF_8 ) );
    out.write( content );
    out.write( ( "\r\n--" + BOUNDARY + "--\r\n" ).getBytes( StandardCharsets.UTF_8 ) );
    return out.toByteArray();
  }

  private HttpServletRequest multipartRequest( byte[] body ) throws IOException {
    ByteArrayInputStream in = new ByteArrayInputStream( body );
    ServletInputStream sis = new ServletInputStream() {
      @Override public int read() {
        return in.read();
      }

      @Override public int read( byte[] b, int off, int len ) {
        return in.read( b, off, len );
      }

      @Override public boolean isFinished() {
        return in.available() == 0;
      }

      @Override public boolean isReady() {
        return true;
      }

      @Override public void setReadListener( ReadListener readListener ) {
        throw new UnsupportedOperationException();
      }
    };
    HttpServletRequest request = mock( HttpServletRequest.class );
    when( request.getMethod() ).thenReturn( "POST" );
    when( request.getPathInfo() ).thenReturn( "/testuploader" );
    when( request.getContentType() ).thenReturn( "multipart/form-data; boundary=" + BOUNDARY );
    when( request.getContentLength() ).thenReturn( body.length );
    when( request.getContentLengthLong() ).thenReturn( (long) body.length );
    when( request.getCharacterEncoding() ).thenReturn( "UTF-8" );
    when( request.getInputStream() ).thenReturn( sis );
    return request;
  }

  private IUploadFileServletPlugin plugin( long maxFileSize ) {
    IUploadFileServletPlugin plugin = mock( IUploadFileServletPlugin.class );
    when( plugin.getTargetFolder() ).thenReturn( "uploads" );
    when( plugin.getMaxFileSize() ).thenReturn( maxFileSize );
    when( plugin.getMaxFolderSize() ).thenReturn( 1024L * 1024L );
    when( plugin.getFileExtension() ).thenReturn( ".dat" );
    return plugin;
  }

  private String post( HttpServletRequest request, IUploadFileServletPlugin plugin, File solutionRoot )
    throws Exception {
    IPluginManager pluginManager = mock( IPluginManager.class );
    when( pluginManager.isBeanRegistered( "testuploader" ) ).thenReturn( true );
    when( pluginManager.getBean( "testuploader" ) ).thenReturn( plugin );
    IApplicationContext appContext = mock( IApplicationContext.class );
    when( appContext.getSolutionPath( anyString() ) ).thenAnswer(
      inv -> new File( solutionRoot, (String) inv.getArgument( 0 ) ).getPath() );
    try ( MockedStatic<PentahoSystem> system = Mockito.mockStatic( PentahoSystem.class );
          StringWriter stringWriter = new StringWriter();
          PrintWriter printWriter = new PrintWriter( stringWriter ) ) {
      system.when( () -> PentahoSystem.get( IPluginManager.class ) ).thenReturn( pluginManager );
      system.when( PentahoSystem::getApplicationContext ).thenReturn( appContext );
      when( httpServletResponse.getWriter() ).thenReturn( printWriter );
      pluggableUploadFileServlet.doPost( request, httpServletResponse );
      printWriter.flush();
      return stringWriter.toString();
    }
  }

  @Test
  public void testUploadedFileReachesPluginWithItsBytes() throws Exception {
    byte[] content = new byte[ 20000 ]; // larger than the in-memory threshold, so it goes through a temp file
    for ( int i = 0; i < content.length; i++ ) {
      content[ i ] = (byte) ( i * 31 );
    }
    File root = tmp.newFolder();
    IUploadFileServletPlugin plugin = plugin( 1024L * 1024L );

    String text = post( multipartRequest( multipartBody( "file", "data.bin", content ) ), plugin, root );

    assertEquals( "", text );
    org.mockito.ArgumentCaptor<String> path = org.mockito.ArgumentCaptor.forClass( String.class );
    verify( plugin ).onSuccess( path.capture(), eq( httpServletResponse ) );
    File stored = new File( path.getValue() );
    assertEquals( new File( root, "uploads" ).getCanonicalFile(), stored.getParentFile().getCanonicalFile() );
    assertTrue( stored.getName().endsWith( ".dat" ) );
    assertArrayEquals( content, Files.readAllBytes( stored.toPath() ) );
  }

  @Test
  public void testOversizeFileGivesUnknownErrorWithSizeMessage() throws Exception {
    IUploadFileServletPlugin plugin = plugin( 10L );

    String text = post( multipartRequest( multipartBody( "file", "big.bin", new byte[ 100 ] ) ), plugin,
      tmp.newFolder() );

    assertTrue( text, text.contains( "An error occurred while uploading the file" ) );
    assertTrue( text, text.contains( "exceeds its maximum permitted size of 10" ) );
    verify( plugin, Mockito.never() ).onSuccess( any(), any() );
  }

  @Test
  public void testNoFilePartGivesNoFileError() throws Exception {
    String body = "--" + BOUNDARY + "\r\nContent-Disposition: form-data; name=\"note\"\r\n\r\nhello\r\n--"
      + BOUNDARY + "--\r\n";
    IUploadFileServletPlugin plugin = plugin( 1000L );

    String text = post( multipartRequest( body.getBytes( StandardCharsets.UTF_8 ) ), plugin, tmp.newFolder() );

    assertTrue( text, text.contains( "No file to upload" ) );
  }
}
