/*
 * This program is free software; you can redistribute it and/or modify it under the terms of the GNU General Public
 * License, version 2 as published by the Free Software Foundation.
 *
 * You should have received a copy of the GNU General Public License along with this program; if not, you can obtain
 * a copy at http://www.gnu.org/licenses/gpl-2.0.html or from the Free Software Foundation, Inc.,  51 Franklin
 * Street, Fifth Floor, Boston, MA 02110-1301 USA.
 *
 * This program is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied
 * warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.
 * See the GNU General Public License for more details.
 *
 * Copyright 2006 - 2021 Hitachi Vantara.  All rights reserved.
 *
 */

package org.pentaho.platform.web.servlet;

import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.mockito.ArgumentCaptor;
import org.pentaho.platform.api.engine.ISystemSettings;
import org.pentaho.platform.engine.core.system.PentahoSystem;

import java.io.IOException;
import java.util.Collections;
import java.util.Enumeration;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

public class JAXRSServletTest {

  private JAXRSServlet servlet;

  @Before
  public void setUp() throws Exception {
    servlet = spy( new JAXRSServlet() );
    doNothing().when( servlet ).callParentServiceMethod( any( HttpServletRequest.class ),
      any( HttpServletResponse.class ) );
  }

  @After
  public void tearDown() {
    PentahoSystem.setSystemSettingsService( null );
  }

  private HttpServletRequest forwardedRequest( HttpServletRequest request, HttpServletResponse response )
    throws ServletException, IOException {
    servlet.service( request, response );
    ArgumentCaptor<HttpServletRequest> captor = ArgumentCaptor.forClass( HttpServletRequest.class );
    verify( servlet ).callParentServiceMethod( captor.capture(), any( HttpServletResponse.class ) );
    return captor.getValue();
  }

  @Test
  public void mimeTypeParameterOverridesAcceptOnGet() throws Exception {
    HttpServletRequest request = mock( HttpServletRequest.class );
    when( request.getMethod() ).thenReturn( JAXRSServlet.GET );
    when( request.getParameter( JAXRSServlet.MIME_TYPE ) ).thenReturn( "application/xml" );
    when( request.getHeader( "Accept" ) ).thenReturn( "text/html" );
    when( request.getHeaders( "Accept" ) ).thenReturn( Collections.enumeration( Collections.singleton( "text/html" ) ) );
    when( request.getHeaderNames() ).thenReturn( Collections.enumeration( Collections.singleton( "Accept" ) ) );

    HttpServletRequest forwarded = forwardedRequest( request, mock( HttpServletResponse.class ) );

    assertEquals( "application/xml", forwarded.getHeader( "Accept" ) );
    Enumeration<String> accepts = forwarded.getHeaders( "accept" );
    assertEquals( "application/xml", accepts.nextElement() );
    assertFalse( accepts.hasMoreElements() );
  }

  @Test
  public void mimeTypeParameterAddsAcceptHeaderWhenRequestHasNone() throws Exception {
    HttpServletRequest request = mock( HttpServletRequest.class );
    when( request.getMethod() ).thenReturn( JAXRSServlet.GET );
    when( request.getParameter( JAXRSServlet.MIME_TYPE ) ).thenReturn( "application/json" );
    when( request.getHeaderNames() ).thenReturn( Collections.enumeration( Collections.singleton( "Host" ) ) );

    HttpServletRequest forwarded = forwardedRequest( request, mock( HttpServletResponse.class ) );

    assertTrue( Collections.list( forwarded.getHeaderNames() ).contains( "Accept" ) );
    assertEquals( "application/json", forwarded.getHeaders( "Accept" ).nextElement() );
  }

  @Test
  public void acceptIsUntouchedWithoutMimeTypeParameter() throws Exception {
    HttpServletRequest request = mock( HttpServletRequest.class );
    when( request.getMethod() ).thenReturn( JAXRSServlet.GET );
    when( request.getParameter( JAXRSServlet.MIME_TYPE ) ).thenReturn( null );

    assertSame( request, forwardedRequest( request, mock( HttpServletResponse.class ) ) );
  }

  @Test
  public void acceptIsUntouchedOnNonGet() throws Exception {
    HttpServletRequest request = mock( HttpServletRequest.class );
    when( request.getMethod() ).thenReturn( "POST" );
    when( request.getParameter( JAXRSServlet.MIME_TYPE ) ).thenReturn( "application/xml" );

    assertSame( request, forwardedRequest( request, mock( HttpServletResponse.class ) ) );
  }

  private HttpServletResponse forwardedResponse( boolean emptyEntity ) throws Exception {
    ISystemSettings settings = mock( ISystemSettings.class );
    when( settings.getSystemSetting( "pentaho.xml", "set-empty-entity-rest-services", "true" ) )
      .thenReturn( String.valueOf( emptyEntity ) );
    PentahoSystem.setSystemSettingsService( settings );
    servlet.SendEmptyEntityForServicesFlag =
      Boolean.parseBoolean( PentahoSystem.getSystemSetting( "pentaho.xml", "set-empty-entity-rest-services", "true" ) );

    HttpServletRequest request = mock( HttpServletRequest.class );
    when( request.getMethod() ).thenReturn( "POST" );
    HttpServletResponse response = mock( HttpServletResponse.class );
    servlet.service( request, response );
    ArgumentCaptor<HttpServletResponse> captor = ArgumentCaptor.forClass( HttpServletResponse.class );
    verify( servlet ).callParentServiceMethod( any( HttpServletRequest.class ), captor.capture() );
    return captor.getValue();
  }

  @Test
  public void emptyEntitySettingFalseSendsErrorWithReasonPhrase() throws Exception {
    HttpServletResponse seenByJersey = forwardedResponse( false );
    HttpServletResponse container =
      (HttpServletResponse) ( (jakarta.servlet.http.HttpServletResponseWrapper) seenByJersey ).getResponse();

    seenByJersey.setStatus( 404 );
    verify( container ).sendError( 404, "Not Found" );
    verify( container, never() ).setStatus( anyInt() );
  }

  @Test
  public void emptyEntitySettingFalseSendsErrorWithoutReasonPhraseWhenUnknown() throws Exception {
    HttpServletResponse seenByJersey = forwardedResponse( false );
    HttpServletResponse container =
      (HttpServletResponse) ( (jakarta.servlet.http.HttpServletResponseWrapper) seenByJersey ).getResponse();

    seenByJersey.setStatus( 599 );
    verify( container ).sendError( 599 );
    verify( container, never() ).setStatus( anyInt() );
  }

  @Test
  public void emptyEntitySettingTrueSetsStatus() throws Exception {
    HttpServletResponse seenByJersey = forwardedResponse( true );
    HttpServletResponse container =
      (HttpServletResponse) ( (jakarta.servlet.http.HttpServletResponseWrapper) seenByJersey ).getResponse();

    seenByJersey.setStatus( 404 );
    seenByJersey.setStatus( 500 );
    verify( container ).setStatus( 404 );
    verify( container ).setStatus( 500 );
    verify( container, never() ).sendError( anyInt() );
    verify( container, never() ).sendError( anyInt(), anyString() );
  }

  @Test
  public void statusBelow400IsSetEvenWhenEmptyEntitySettingIsFalse() throws Exception {
    HttpServletResponse seenByJersey = forwardedResponse( false );
    HttpServletResponse container =
      (HttpServletResponse) ( (jakarta.servlet.http.HttpServletResponseWrapper) seenByJersey ).getResponse();

    seenByJersey.setStatus( 204 );
    verify( container ).setStatus( 204 );
  }

  @Test
  public void statusIsIgnoredAfterAnErrorWasSent() throws Exception {
    HttpServletResponse seenByJersey = forwardedResponse( true );
    HttpServletResponse container =
      (HttpServletResponse) ( (jakarta.servlet.http.HttpServletResponseWrapper) seenByJersey ).getResponse();

    seenByJersey.sendError( 403 );
    seenByJersey.setStatus( 403 );
    verify( container ).sendError( 403 );
    verify( container, never() ).setStatus( 403 );
  }
}
