/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package org.pentaho.platform.web.http.api.resources;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.ws.rs.core.Response;
import org.junit.Test;
import org.mockito.MockedStatic;
import org.pentaho.platform.api.engine.IApplicationContext;
import org.pentaho.platform.api.engine.IPluginManager;
import org.pentaho.platform.api.engine.IPluginResourceLoader;
import org.pentaho.platform.engine.core.system.PentahoSystem;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;

/** CWBA-1230: /api/plugins/{id}/files/... is revalidated by ETag, so an upgrade's new JS is served. */
public class PluginResourceFileCachingTest {

  private Response get( String ifNoneMatch, String js, String path, List<String> perspectives ) throws Exception {
    IPluginManager plugins = mock( IPluginManager.class );
    when( plugins.getPluginRESTPerspectivesForId( "my-plugin" ) ).thenReturn( perspectives );
    when( plugins.getPluginSetting( eq( "my-plugin" ), anyString(), any() ) ).thenReturn( "false" );
    when( plugins.getRegisteredPlugins() ).thenReturn( List.of( "my-plugin" ) );
    when( plugins.isPublic( "my-plugin", path ) ).thenReturn( true );
    IPluginResourceLoader loader = mock( IPluginResourceLoader.class );
    when( loader.getResourceAsStream( (ClassLoader) any(), eq( path ) ) )
      .thenReturn( new ByteArrayInputStream( js.getBytes( StandardCharsets.UTF_8 ) ) );
    IApplicationContext context = mock( IApplicationContext.class );
    when( context.getSolutionRootPath() ).thenReturn( "solution" );
    try ( MockedStatic<PentahoSystem> system = mockStatic( PentahoSystem.class ) ) {
      system.when( PentahoSystem::getApplicationContext ).thenReturn( context );
      system.when( () -> PentahoSystem.get( IPluginManager.class ) ).thenReturn( plugins );
      system.when( () -> PentahoSystem.get( IPluginResourceLoader.class ) ).thenReturn( loader );
      PluginResource resource = new PluginResource( mock( HttpServletResponse.class ) );
      HttpServletRequest request = mock( HttpServletRequest.class );
      when( request.getHeader( "If-None-Match" ) ).thenReturn( ifNoneMatch );
      resource.httpServletRequest = request;
      return resource.readFile( "my-plugin", path );
    }
  }

  private static String tag( Response r ) {
    return (String) r.getHeaders().getFirst( "ETag" );
  }

  @Test
  public void anUpgradedPluginsNewJsIsServedToABrowserThatHadTheOld() throws Exception {
    Response first = get( null, "console.log('1.0.0')", "app.js", List.of() );
    assertEquals( 200, first.getStatus() );
    assertEquals( "no-cache", first.getHeaders().getFirst( "Cache-Control" ) );
    assertArrayEquals( "console.log('1.0.0')".getBytes( StandardCharsets.UTF_8 ), (byte[]) first.getEntity() );

    Response again = get( tag( first ), "console.log('1.0.0')", "app.js", List.of() );
    assertEquals( 304, again.getStatus() );
    assertEquals( tag( first ), tag( again ) );
    assertNull( again.getEntity() );

    Response upgraded = get( tag( first ), "console.log('1.1.0')", "app.js", List.of() );
    assertEquals( 200, upgraded.getStatus() );
    assertNotEquals( tag( first ), tag( upgraded ) );
    assertArrayEquals( "console.log('1.1.0')".getBytes( StandardCharsets.UTF_8 ), (byte[]) upgraded.getEntity() );
  }

  @Test
  public void aRestPerspectiveIsStreamedAsBeforeWithoutATag() throws Exception {
    Response viewer = get( null, "<html/>", "viewer", List.of( "viewer" ) );
    assertEquals( 200, viewer.getStatus() );
    assertNull( tag( viewer ) );
    assertNull( viewer.getHeaders().getFirst( "Cache-Control" ) );
  }
}
