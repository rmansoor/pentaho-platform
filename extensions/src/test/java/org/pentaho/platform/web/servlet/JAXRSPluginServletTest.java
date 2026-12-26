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

import org.junit.Test;
import org.mockito.ArgumentCaptor;
import org.junit.runner.RunWith;
import org.mockito.junit.MockitoJUnitRunner;

import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import static org.mockito.Mockito.any;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@RunWith( MockitoJUnitRunner.class )
public class JAXRSPluginServletTest {

  private void validateSendErrorForStatus( JAXRSPluginServlet servlet, int httpStatusCode, boolean shouldCallSendError )
      throws ServletException, IOException {
    HttpServletRequest request = mock( HttpServletRequest.class );
    HttpServletResponse response = mock( HttpServletResponse.class );

    when( request.getPathInfo() ).thenReturn( "/url" );
    when( response.getStatus() ).thenReturn( httpStatusCode );

    doNothing().when( servlet ).callParentServiceMethod( any( HttpServletRequest.class ), any( HttpServletResponse.class ) );


    servlet.service( request, response );

    if ( shouldCallSendError ) {
      verify( response, times( 1 ) ).sendError( httpStatusCode );
    } else {
      verify( response, never() ).sendError( httpStatusCode );
    }
  }

  private void validateSendErrorWhenResponseIsCommitted( JAXRSPluginServlet servlet, boolean isCommitted )
      throws ServletException, IOException {
    HttpServletRequest request = mock( HttpServletRequest.class );
    HttpServletResponse response = mock( HttpServletResponse.class );

    when( request.getPathInfo() ).thenReturn( "/url" );
    when( response.getStatus() ).thenReturn( HttpServletResponse.SC_INTERNAL_SERVER_ERROR );
    when( response.isCommitted() ).thenReturn( isCommitted );

    doNothing().when( servlet ).callParentServiceMethod( any( HttpServletRequest.class ), any( HttpServletResponse.class ) );

    servlet.service( request, response );

    if ( isCommitted ) {
      verify( response, never() ).sendError( HttpServletResponse.SC_INTERNAL_SERVER_ERROR );
    } else {
      verify( response, times( 1 ) ).sendError( HttpServletResponse.SC_INTERNAL_SERVER_ERROR );
    }
  }

  @Test
  public void service_whenResponseHasHttpErrorStatusCodeThenSendErrorIsCalled_test()
      throws ServletException, IOException {
    JAXRSPluginServlet servlet = spy( new JAXRSPluginServlet() );

    for ( int errorStatusCode = HttpServletResponse.SC_BAD_REQUEST;
          errorStatusCode < JAXRSPluginServlet.OVER_KNOWN_ERROR_RANGE;
          ++errorStatusCode ) {
      validateSendErrorForStatus( servlet, errorStatusCode, true );
    }
  }

  @Test
  public void service_whenResponseHasHttpNonErrorStatusCodeThenSendErrorIsNotCalled_test()
      throws ServletException, IOException {
    JAXRSPluginServlet servlet = spy( new JAXRSPluginServlet() );

    validateSendErrorForStatus( servlet, HttpServletResponse.SC_OK, false );
    validateSendErrorForStatus( servlet, JAXRSPluginServlet.UNDER_KNOWN_ERROR_RANGE, false );
    validateSendErrorForStatus( servlet, JAXRSPluginServlet.OVER_KNOWN_ERROR_RANGE, false );
  }

  @Test
  public void service_whenResponseWasAlreadyCommittedThenSendErrorIsNotCalled_test()
      throws ServletException, IOException {

    JAXRSPluginServlet servlet = spy( new JAXRSPluginServlet() );

    validateSendErrorWhenResponseIsCommitted( servlet, true );
  }

  @Test
  public void service_whenResponseIsNotYetCommittedThenSendErrorIsCalled_test()
      throws ServletException, IOException {

    JAXRSPluginServlet servlet = spy( new JAXRSPluginServlet() );

    validateSendErrorWhenResponseIsCommitted( servlet, false );
  }

  @Test
  public void service_wadlPathIsRewrittenRelativeToTheServletAndOriginalUrlIsKept_test()
      throws ServletException, IOException {
    JAXRSPluginServlet servlet = spy( new JAXRSPluginServlet() );
    HttpServletRequest request = mock( HttpServletRequest.class );
    HttpServletResponse response = mock( HttpServletResponse.class );
    when( request.getPathInfo() ).thenReturn( "/application.wadl/xsd0.xsd" );
    when( request.getRequestURL() ).thenReturn( new StringBuffer( "http://h:8080/pentaho/plugin/reporting/api/application.wadl/xsd0.xsd" ) );
    final String[] seenOnThread = new String[ 1 ];
    org.mockito.Mockito.doAnswer( invocation -> {
      seenOnThread[ 0 ] = (String) JAXRSPluginServlet.requestThread.get();
      return null;
    } ).when( servlet ).callParentServiceMethod( any( HttpServletRequest.class ), any( HttpServletResponse.class ) );

    servlet.service( request, response );

    ArgumentCaptor<HttpServletRequest> captor = ArgumentCaptor.forClass( HttpServletRequest.class );
    verify( servlet ).callParentServiceMethod( captor.capture(), any( HttpServletResponse.class ) );
    HttpServletRequest rewritten = captor.getValue();
    assertEquals( "application.wadl/xsd0.xsd", rewritten.getPathInfo() );
    assertEquals( "http://h:8080/pentaho/plugin/reporting/api/application.wadl/xsd0.xsd", rewritten.getRequestURL().toString() );
    assertEquals( "http://h:8080/pentaho/plugin/reporting/api/application.wadl/xsd0.xsd", seenOnThread[ 0 ] );
  }

  @Test
  public void service_nonWadlRequestIsNotRewritten_test() throws ServletException, IOException {
    JAXRSPluginServlet servlet = spy( new JAXRSPluginServlet() );
    HttpServletRequest request = mock( HttpServletRequest.class );
    HttpServletResponse response = mock( HttpServletResponse.class );
    when( request.getPathInfo() ).thenReturn( "/other/path" );
    doNothing().when( servlet ).callParentServiceMethod( any( HttpServletRequest.class ), any( HttpServletResponse.class ) );

    servlet.service( request, response );

    ArgumentCaptor<HttpServletRequest> captor = ArgumentCaptor.forClass( HttpServletRequest.class );
    verify( servlet ).callParentServiceMethod( captor.capture(), any( HttpServletResponse.class ) );
    assertEquals( request, captor.getValue() );
  }

}
