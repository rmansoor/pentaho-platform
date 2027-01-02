/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.platform.pipelines;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import jakarta.servlet.ServletConfig;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.junit.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

/** CWBA-885: /kettle/* goes to the Pipelines runtime plugin's Carte, and answers 404 without the plugin. */
public class CarteProxyServletTest {

  @Test
  public void withoutThePluginTheAnswerIs404EngineNotInstalled() throws Exception {
    MockHttpServletResponse response = new MockHttpServletResponse();
    new CarteProxyServlet( () -> null ).service( new MockHttpServletRequest( "GET", "/kettle/status" ), response );
    assertEquals( 404, response.getStatus() );
    assertEquals( "application/json", response.getContentType() );
    assertEquals( "no-store", response.getHeader( "Cache-Control" ) );
    String body = response.getContentAsString();
    assertTrue( body, body.contains( "\"code\":\"engine-not-installed\"" ) && body.contains( "\"engine\":\"pipelines\"" )
      && body.contains( "This needs the Pipelines plugin" ) );
  }

  @Test
  public void withThePluginTheRequestIsPassedOnUnchanged() throws Exception {
    PipelinesRuntime runtime = mock( PipelinesRuntime.class );
    CarteProxyServlet servlet = new CarteProxyServlet( () -> runtime );
    ServletConfig config = mock( ServletConfig.class );
    servlet.init( config );
    HttpServletRequest request = new MockHttpServletRequest( "POST", "/kettle/addJob" );
    HttpServletResponse response = new MockHttpServletResponse();
    servlet.service( request, response );
    verify( runtime ).carte( request, response, config );
  }
}
