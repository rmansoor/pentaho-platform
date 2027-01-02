/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.platform.pipelines;

import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.function.Supplier;

/**
 * The server's own Carte, {@code /kettle/*} (CWBA-885). Carte is part of the Kettle engine, which is in the Pipelines
 * runtime plugin, so this servlet in the web application only passes the request on to it. The access rules on
 * {@code /kettle/*} are unchanged: the security chain and the Kettle Access Filter run before this servlet, as they did
 * before Carte itself. Without the plugin the answer is 404 {@code engine-not-installed}.
 */
public class CarteProxyServlet extends HttpServlet {

  private static final long serialVersionUID = 1L;

  static final String NOT_INSTALLED = "{\"code\":\"engine-not-installed\",\"engine\":\"pipelines\",\"part\":\"runtime\","
    + "\"message\":\"This needs the Pipelines plugin\"}";

  private final transient Supplier<PipelinesRuntime> runtime;

  public CarteProxyServlet() {
    this( PipelinesRuntime::get );
  }

  CarteProxyServlet( Supplier<PipelinesRuntime> runtime ) {
    this.runtime = runtime;
  }

  @Override
  protected void service( HttpServletRequest request, HttpServletResponse response )
    throws ServletException, IOException {
    PipelinesRuntime r = runtime.get();
    if ( r == null ) {
      byte[] body = NOT_INSTALLED.getBytes( StandardCharsets.UTF_8 );
      response.setStatus( HttpServletResponse.SC_NOT_FOUND );
      response.setContentType( "application/json" );
      response.setHeader( "Cache-Control", "no-store" );
      response.setContentLength( body.length );
      response.getOutputStream().write( body );
      return;
    }
    r.carte( request, response, getServletConfig() );
  }
}
