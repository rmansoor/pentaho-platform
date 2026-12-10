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

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.junit.Test;

import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

public class ClassicConsoleRedirectServletTest {

  private static HttpServletRequest request( Map<String, String> params ) {
    HttpServletRequest request = mock( HttpServletRequest.class );
    when( request.getContextPath() ).thenReturn( "/pentaho" );
    params.forEach( ( k, v ) -> when( request.getParameter( k ) ).thenReturn( v ) );
    return request;
  }

  private static String target( Map<String, String> params ) {
    return ClassicConsoleRedirectServlet.target( request( params ), "/pentaho" );
  }

  @Test
  public void plainHomeGoesToConsoleHome() throws Exception {
    HttpServletResponse response = mock( HttpServletResponse.class );
    new ClassicConsoleRedirectServlet().doGet( request( Map.of() ), response );
    verify( response ).sendRedirect( "/pentaho/console/home" );
    verify( response ).setHeader( "Cache-Control", "no-store" );
  }

  @Test
  public void startupUrlDeepLinkOpensInTheContentPage() {
    assertEquals( "/console/content?url=%2Fpentaho%2Fapi%2Frepos%2F%3Apublic%3Asales.prpt%2Fviewer&title=Sales%20report",
      target( Map.of( "startup-url", "api/repos/:public:sales.prpt/viewer", "name", "Sales report" ) ) );
    assertEquals( "/console/content?url=%2Fpentaho%2Fcontent%2Fx%3Fa%3D1",
      target( Map.of( "startup-url", "/pentaho/content/x?a=1" ) ) );
  }

  @Test
  public void startupUrlsOutsideTheAppLandOnHome() {
    for ( String url : new String[] { "https://evil.example/x", "//evil.example/x", "\\\\evil", "javascript:alert(1)",
      "/other-app/x", "../../etc", "/pentaho/console/home", "Home", "/pentaho/Home?startup-url=x" } ) {
      assertEquals( url, "/console/home", target( Map.of( "startup-url", url ) ) );
    }
  }

  @Test
  public void perspectivesMapToConsoleAreas() {
    assertEquals( "/console/files", target( Map.of( "startupPerspective", "browser.perspective" ) ) );
    assertEquals( "/console/schedules", target( Map.of( "showOnlyPerspective", "schedules.perspective" ) ) );
    assertEquals( "/console/admin", target( Map.of( "startupPerspective", "admin.perspective" ) ) );
    assertEquals( "/console/home", target( Map.of( "startupPerspective", "opened.perspective" ) ) );
    assertEquals( "/console/home", target( Map.of( "startupPerspective", "some.plugin.perspective" ) ) );
  }

  @Test
  public void insideAppRejectsControlCharacters() {
    assertNull( ClassicConsoleRedirectServlet.insideApp( "api/x\r\nSet-Cookie: a=b", "/pentaho" ) );
    assertEquals( "/pentaho/api/x", ClassicConsoleRedirectServlet.insideApp( "api/x", "/pentaho" ) );
  }
}
