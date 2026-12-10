/*! ******************************************************************************
 *
 * Pentaho
 *
 * Copyright (C) 2026 by Pentaho Canada Inc. : http://www.pentaho.com
 *
 * Use of this software is governed by the Business Source License included
 * in the LICENSE.TXT file.
 *
 * Change Date: 2030-06-15
 ******************************************************************************/

package org.pentaho.platform.web.servlet;

import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import java.io.IOException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Map;

/**
 * [helix] The classic (GWT) user console is retired (CWBA-1, CWBA-57). Its entry points ({@code /Home},
 * {@code /DebugHome}, {@code /mantle/Mantle.jsp}) now send the browser to the matching Helix console route.
 *
 * <ul>
 *   <li>{@code ?startup-url=…&name=…} (a GWT deep link that opened a URL in a tab) goes to
 *   {@code console/content?url=…&title=…}, the console page that shows plugin content in a frame. Only addresses
 *   inside this web application are kept; anything else lands on Home.</li>
 *   <li>{@code ?startupPerspective=…} or {@code ?showOnlyPerspective=…} goes to the matching area: the file browser
 *   to Files, schedules to Schedules, administration to Administration, anything else to Home.</li>
 *   <li>Everything else goes to Home.</li>
 * </ul>
 *
 * The redirect never points outside this web application, so it can't be used as an open redirect.
 */
public class ClassicConsoleRedirectServlet extends HttpServlet {

  private static final long serialVersionUID = 1L;

  static final String HOME = "/console/home";

  /** GWT perspective ids and the console areas that replace them. */
  static final Map<String, String> PERSPECTIVES = Map.of(
    "home.perspective", HOME,
    "opened.perspective", HOME,
    "browser.perspective", "/console/files",
    "schedules.perspective", "/console/schedules",
    "admin.perspective", "/console/admin" );

  @Override
  protected void doGet( HttpServletRequest request, HttpServletResponse response ) throws IOException {
    String contextPath = request.getContextPath() == null ? "" : request.getContextPath();
    response.setHeader( "Cache-Control", "no-store" );
    response.sendRedirect( contextPath + target( request, contextPath ) );
  }

  @Override
  protected void doHead( HttpServletRequest request, HttpServletResponse response ) throws IOException {
    doGet( request, response );
  }

  @Override
  protected void doPost( HttpServletRequest request, HttpServletResponse response ) throws IOException {
    doGet( request, response );
  }

  /** The console route, relative to the context path, for this classic request. */
  static String target( HttpServletRequest request, String contextPath ) {
    String startupUrl = request.getParameter( "startup-url" );
    if ( startupUrl != null && !startupUrl.isBlank() ) {
      String url = insideApp( startupUrl.trim(), contextPath );
      if ( url == null ) {
        return HOME;
      }
      String name = request.getParameter( "name" );
      return "/console/content?url=" + encode( url )
        + ( name != null && !name.isBlank() ? "&title=" + encode( name.trim() ) : "" );
    }
    String perspective = request.getParameter( "startupPerspective" );
    if ( perspective == null || perspective.isBlank() ) {
      perspective = request.getParameter( "showOnlyPerspective" );
    }
    if ( perspective != null ) {
      return PERSPECTIVES.getOrDefault( perspective.trim(), HOME );
    }
    return HOME;
  }

  /**
   * The startup URL as an absolute path inside this web application ({@code /pentaho/api/repos/…/viewer}), or null
   * when it points anywhere else. GWT deep links give it relative to the context ({@code api/repos/…}) or absolute.
   */
  static String insideApp( String url, String contextPath ) {
    if ( url.contains( "://" ) || url.startsWith( "//" ) || url.startsWith( "\\" ) || url.contains( ".." )
      || url.chars().anyMatch( c -> c < 0x20 ) || url.regionMatches( true, 0, "javascript:", 0, 11 ) ) {
      return null;
    }
    String path = url.startsWith( "/" ) ? url : contextPath + "/" + url;
    String prefix = contextPath + "/";
    if ( !path.startsWith( prefix ) || path.startsWith( prefix + "console/" ) || path.equals( prefix + "Home" )
      || path.startsWith( prefix + "Home?" ) ) {
      return null;
    }
    return path;
  }

  private static String encode( String value ) {
    return URLEncoder.encode( value, StandardCharsets.UTF_8 ).replace( "+", "%20" );
  }
}
