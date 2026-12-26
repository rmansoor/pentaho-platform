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

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.Part;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;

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

  @Rule
  public TemporaryFolder tmp = new TemporaryFolder();

  /** A form field part: it has no submitted file name. */
  private static Part fieldPart( String name, String value ) throws IOException {
    byte[] bytes = value.getBytes( StandardCharsets.UTF_8 );
    Part part = mock( Part.class );
    when( part.getName() ).thenReturn( name );
    when( part.getSubmittedFileName() ).thenReturn( null );
    when( part.getSize() ).thenReturn( (long) bytes.length );
    when( part.getInputStream() ).thenAnswer( inv -> new ByteArrayInputStream( bytes ) );
    return part;
  }

  private static Part filePart( String name, String fileName, byte[] content ) throws IOException {
    Part part = mock( Part.class );
    when( part.getName() ).thenReturn( name );
    when( part.getSubmittedFileName() ).thenReturn( fileName );
    when( part.getContentType() ).thenReturn( "application/octet-stream" );
    when( part.getSize() ).thenReturn( (long) content.length );
    when( part.getInputStream() ).thenAnswer( inv -> new ByteArrayInputStream( content ) );
    return part;
  }

  private HttpServletRequest multipartRequest( Part... parts ) throws Exception {
    HttpServletRequest request = mock( HttpServletRequest.class );
    when( request.getMethod() ).thenReturn( "POST" );
    when( request.getPathInfo() ).thenReturn( "/testuploader" );
    when( request.getContentType() ).thenReturn( "multipart/form-data; boundary=x" );
    when( request.getParts() ).thenReturn( Arrays.asList( parts ) );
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
    byte[] content = new byte[ 20000 ];
    for ( int i = 0; i < content.length; i++ ) {
      content[ i ] = (byte) ( i * 31 );
    }
    File root = tmp.newFolder();
    IUploadFileServletPlugin plugin = plugin( 1024L * 1024L );
    Part file = filePart( "file", "data.bin", content );

    String text = post( multipartRequest( fieldPart( "note", "hello" ), file ), plugin, root );

    assertEquals( "", text );
    org.mockito.ArgumentCaptor<String> path = org.mockito.ArgumentCaptor.forClass( String.class );
    verify( plugin ).onSuccess( path.capture(), eq( httpServletResponse ) );
    File stored = new File( path.getValue() );
    assertEquals( new File( root, "uploads" ).getCanonicalFile(), stored.getParentFile().getCanonicalFile() );
    assertTrue( stored.getName().endsWith( ".dat" ) );
    assertArrayEquals( content, Files.readAllBytes( stored.toPath() ) );
    verify( file ).delete();
  }

  @Test
  public void testOversizeFileGivesUnknownErrorWithSizeMessage() throws Exception {
    IUploadFileServletPlugin plugin = plugin( 10L );
    Part file = filePart( "file", "big.bin", new byte[ 100 ] );

    String text = post( multipartRequest( fieldPart( "note", "hello" ), file ), plugin, tmp.newFolder() );

    assertTrue( text, text.contains( "An error occurred while uploading the file" ) );
    assertTrue( text, text.contains( "The field file exceeds its maximum permitted size of 10 bytes." ) );
    verify( plugin, Mockito.never() ).onSuccess( any(), any() );
    verify( file ).delete();
  }

  @Test
  public void testRequestOverContainerMaximumGivesSameSizeError() throws Exception {
    IUploadFileServletPlugin plugin = plugin( 10L );
    HttpServletRequest request = multipartRequest();
    when( request.getParts() ).thenThrow( new IllegalStateException( "request exceeds the configured maximum" ) );

    String text = post( request, plugin, tmp.newFolder() );

    assertTrue( text, text.contains( "An error occurred while uploading the file" ) );
    assertTrue( text, text.contains( "exceeds its maximum permitted size of 10 bytes." ) );
    verify( plugin, Mockito.never() ).onSuccess( any(), any() );
  }

  @Test
  public void testNoFilePartGivesNoFileError() throws Exception {
    IUploadFileServletPlugin plugin = plugin( 1000L );

    String text = post( multipartRequest( fieldPart( "note", "hello" ) ), plugin, tmp.newFolder() );

    assertTrue( text, text.contains( "No file to upload" ) );
  }
}
