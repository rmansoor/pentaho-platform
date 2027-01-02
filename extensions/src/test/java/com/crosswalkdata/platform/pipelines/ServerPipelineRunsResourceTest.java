/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.platform.pipelines;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import jakarta.ws.rs.Path;
import jakarta.ws.rs.core.Response;
import org.junit.Test;

/** CWBA-885: /api/helix/pipelines is core's resource over the Pipelines runtime plugin; the old /helix/pdi is gone. */
public class ServerPipelineRunsResourceTest {

  @Test
  public void theResourceIsAtHelixPipelinesAndNotAtHelixPdi() {
    Path path = ServerPipelineRunsResource.class.getAnnotation( Path.class );
    assertNotNull( path );
    assertEquals( "/helix/pipelines", path.value() );
  }

  @Test
  public void withoutThePluginEveryCallAnswers404EngineNotInstalled() throws Exception {
    ServerPipelineRunsResource resource = new ServerPipelineRunsResource( () -> null );
    for ( Response r : new Response[] { resource.getStates(), resource.control( "trans", "a", "stop", "helix-console" ),
      resource.getDetails( "j1" ) } ) {
      assertEquals( 404, r.getStatus() );
      String body = (String) r.getEntity();
      assertTrue( body, body.contains( "\"code\":\"engine-not-installed\"" ) && body.contains( "\"engine\":\"pipelines\"" ) );
      assertTrue( r.getHeaderString( "Cache-Control" ), r.getHeaderString( "Cache-Control" ).contains( "no-store" ) );
    }
  }

  @Test
  public void withThePluginEveryCallIsHandedOverAsItCame() throws Exception {
    PipelinesRuntime runtime = mock( PipelinesRuntime.class );
    Response states = Response.ok( "s" ).build();
    Response control = Response.ok( "c" ).build();
    Response details = Response.ok( "d" ).build();
    when( runtime.runStates() ).thenReturn( states );
    when( runtime.controlRun( "job", "j1", "remove", "helix-console" ) ).thenReturn( control );
    when( runtime.jobDetails( "j1" ) ).thenReturn( details );
    ServerPipelineRunsResource resource = new ServerPipelineRunsResource( () -> runtime );
    assertSame( states, resource.getStates() );
    assertSame( control, resource.control( "job", "j1", "remove", "helix-console" ) );
    assertSame( details, resource.getDetails( "j1" ) );
  }
}
