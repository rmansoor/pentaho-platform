/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.platform.tray;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.sun.net.httpserver.HttpServer;
import jakarta.ws.rs.client.Entity;
import jakarta.ws.rs.core.Response;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Properties;
import java.util.concurrent.CopyOnWriteArrayList;
import org.glassfish.jersey.internal.inject.AbstractBinder;
import org.glassfish.jersey.process.internal.RequestScoped;
import org.glassfish.jersey.server.ResourceConfig;
import org.glassfish.jersey.servlet.ServletContainer;
import org.glassfish.jersey.test.DeploymentContext;
import org.glassfish.jersey.test.JerseyTest;
import org.glassfish.jersey.test.ServletDeploymentContext;
import org.glassfish.jersey.test.grizzly.GrizzlyWebTestContainerFactory;
import org.glassfish.jersey.test.spi.TestContainerFactory;
import org.junit.After;
import org.junit.Test;
import org.pentaho.platform.api.engine.IAuthorizationPolicy;
import org.springframework.context.support.GenericApplicationContext;

/** The proxy running inside Jersey: real routing, path matching and query parameters. */
public class TrayResourceRoutingTest extends JerseyTest {

  private static HttpServer tray;
  private static final List<String> seen = new CopyOnWriteArrayList<>();

  @Override
  protected TestContainerFactory getTestContainerFactory() {
    return new GrizzlyWebTestContainerFactory();
  }

  @Override
  protected DeploymentContext configureDeployment() {
    try {
      tray = HttpServer.create( new InetSocketAddress( "127.0.0.1", 0 ), 0 );
    } catch ( Exception e ) {
      throw new IllegalStateException( e );
    }
    tray.createContext( "/", ex -> {
      seen.add( ex.getRequestMethod() + " " + ex.getRequestURI() );
      byte[] out = "{\"ok\":true}".getBytes( StandardCharsets.UTF_8 );
      ex.sendResponseHeaders( 200, out.length );
      try ( OutputStream os = ex.getResponseBody() ) {
        os.write( out );
      }
      ex.close();
    } );
    tray.start();

    Properties p = new Properties();
    p.setProperty( "tray.enabled", "true" );
    p.setProperty( "tray.url", "http://127.0.0.1:" + tray.getAddress().getPort() );
    p.setProperty( "tray.adminToken", "admin-token" );
    TrayProxyConfig config = TrayProxyConfig.from( p, v -> v );
    IAuthorizationPolicy policy = mock( IAuthorizationPolicy.class );
    when( policy.isAllowed( TrayResource.PERMISSION ) ).thenReturn( true );
    GenericApplicationContext spring = new GenericApplicationContext();
    spring.refresh(); // jersey-spring is on the classpath; give it an empty context instead of applicationContext.xml
    ResourceConfig app = new ResourceConfig()
      .property( "contextConfig", spring )
      .register( TrayResource.class )
      .register( new AbstractBinder() {
        @Override
        protected void configure() {
          // Build each per-request resource with test dependencies; Jersey then injects its @Context fields.
          bindFactory( () -> new TrayResource( () -> config, () -> policy, () -> "admin",
            HttpClient.newHttpClient() ) ).to( TrayResource.class ).in( RequestScoped.class );
        }
      } );
    return ServletDeploymentContext.forServlet( new ServletContainer( app ) ).build();
  }

  @After
  public void stopTray() {
    tray.stop( 0 );
    seen.clear();
  }

  @Test
  public void routesEachEndpointToTray() {
    assertEquals( 200, target( "helix-tray/api/workers" ).queryParam( "state", "ONLINE" ).queryParam( "x", "1" ).request()
      .get().getStatus() );
    assertEquals( 200, target( "helix-tray/api/workers/w1/metrics" ).queryParam( "step", "1m" ).request().get().getStatus() );
    assertEquals( 200, target( "helix-tray/api/workers/w1/drain" ).request().post( Entity.text( "" ) ).getStatus() );
    assertEquals( 200, target( "helix-tray/api/workers/w1/clear-rest" ).request().post( Entity.text( "" ) ).getStatus() );
    assertEquals( 200, target( "helix-tray/api/workers/w1" ).request().delete().getStatus() );
    assertEquals( 200, target( "helix-tray/api/workers/w1/server-runs" ).request()
      .put( Entity.json( "{\"fingerprint\":\"43dc 98f0\"}" ) ).getStatus() );
    assertEquals( 200, target( "helix-tray/api/workers/w1/server-runs" ).request().delete().getStatus() );
    assertEquals( List.of( "GET /api/v1/workers?state=ONLINE", "GET /api/v1/workers/w1/metrics?step=1m",
      "POST /api/v1/workers/w1/drain", "POST /api/v1/workers/w1/clear-rest", "DELETE /api/v1/workers/w1?force=true",
      "PUT /api/v1/workers/w1/server-runs", "DELETE /api/v1/workers/w1/server-runs" ),
      seen );
  }

  @Test
  public void anEncodedDotDotIdNeverReachesTray() {
    Response r = target( "helix-tray/api/workers/%2e%2e%2factuator" ).request().get();
    assertTrue( "status " + r.getStatus(), r.getStatus() == 400 || r.getStatus() == 404 );
    assertTrue( seen.toString(), seen.isEmpty() );
  }

  @Test
  public void routesARunsLogAndDetailsToTrayAndRefusesAnEncodedPath() {
    assertEquals( 200, target( "helix-tray/api/runs/w1/b2c1/log" ).queryParam( "fromLine", "7" ).queryParam( "x", "1" )
      .request().get().getStatus() );
    assertEquals( List.of( "GET /api/v1/runs/w1/b2c1/log?fromLine=7" ), List.copyOf( seen ) );
    assertEquals( 200, target( "helix-tray/api/runs/w1/b2c1/details" ).queryParam( "path", "0:a b", "1:c" ).request().get()
      .getStatus() );
    assertEquals( "GET /api/v1/runs/w1/b2c1/details?path=0%3Aa+b&path=1%3Ac", List.copyOf( seen ).get( 1 ) );
    assertEquals( 400, target( "helix-tray/api/runs/w1" ).path( "{id}/log" ).resolveTemplate( "id", "%2e%2e", false )
      .request().get().getStatus() );
    assertEquals( 2, seen.size() );
  }

  @Test
  public void unknownMethodsAreNotAllowed() {
    assertEquals( 405, target( "helix-tray/api/workers/w1" ).request().put( Entity.json( "{}" ) ).getStatus() );
    assertEquals( 405, target( "helix-tray/api/workers/w1/drain" ).request().get().getStatus() );
    assertTrue( seen.isEmpty() );
  }

  private static final String JOB = "6f1c2d7e-0001-4a1b-8c2d-000000000001";

  @Test
  public void thePluginReadsReachTrayAndNothingChangesPlugins() {
    assertEquals( 200, target( "helix-tray/api/plugins/packages" ).queryParam( "x", "1" ).request().get().getStatus() );
    assertEquals( 200, target( "helix-tray/api/plugins/wanted" ).request().get().getStatus() );
    assertEquals( 200, target( "helix-tray/api/plugins/status" ).request().get().getStatus() );
    assertEquals( List.of( "GET /api/v1/plugins/packages", "GET /api/v1/plugins/wanted", "GET /api/v1/plugins/status" ),
      List.copyOf( seen ) );
    // CWDI-366: uploads and wanted sets go through Tray's command line, not this proxy
    assertEquals( 405, target( "helix-tray/api/plugins/packages" ).request().post( Entity.text( "" ) ).getStatus() );
    assertEquals( 404, target( "helix-tray/api/plugins/wanted/region=eu" ).request().put( Entity.json( "{}" ) )
      .getStatus() );
    assertEquals( 404, target( "helix-tray/api/plugins/packages/" + "a".repeat( 64 ) ).request().delete().getStatus() );
    assertEquals( 3, seen.size() );
  }

  @Test
  public void routesTheQueueEndpointsToTray() {
    assertEquals( 200, target( "helix-tray/api/jobs" ).queryParam( "state", "QUEUED" ).queryParam( "state", "RUNNING" )
      .queryParam( "limit", "50" ).queryParam( "worker", "w1" ).request().get().getStatus() );
    assertEquals( 200, target( "helix-tray/api/jobs/" + JOB ).request().get().getStatus() );
    assertEquals( 200, target( "helix-tray/api/jobs/" + JOB + "/placement" ).request().get().getStatus() );
    assertEquals( 200, target( "helix-tray/api/jobs/" + JOB + "/attempts" ).request().get().getStatus() );
    assertEquals( 200, target( "helix-tray/api/jobs/" + JOB + "/cancel" ).request().post( Entity.text( "" ) ).getStatus() );
    assertEquals( List.of( "GET /api/v1/jobs?state=QUEUED&state=RUNNING&limit=50", "GET /api/v1/jobs/" + JOB,
      "GET /api/v1/jobs/" + JOB + "/placement", "GET /api/v1/jobs/" + JOB + "/attempts",
      "POST /api/v1/jobs/" + JOB + "/cancel" ), seen );
  }

  @Test
  public void routesStopPauseAndResumeOfARunAndNothingElse() {
    for ( String action : List.of( "stop", "pause", "resume" ) ) {
      assertEquals( 200, target( "helix-tray/api/runs/w1/b2c1/" + action ).request().post( Entity.text( "" ) ).getStatus() );
    }
    assertEquals( 404, target( "helix-tray/api/runs/w1/b2c1/kill" ).request().post( Entity.text( "" ) ).getStatus() );
    assertEquals( 405, target( "helix-tray/api/runs/w1/b2c1/stop" ).request().get().getStatus() );
    assertEquals( List.of( "POST /api/v1/runs/w1/b2c1/stop", "POST /api/v1/runs/w1/b2c1/pause",
      "POST /api/v1/runs/w1/b2c1/resume" ), seen );
  }

  @Test
  public void aJobIdThatIsntAUuidNeverReachesTray() {
    assertEquals( 400, target( "helix-tray/api/jobs/not-a-job" ).request().get().getStatus() );
    assertEquals( 400, target( "helix-tray/api/jobs/w1/cancel" ).request().post( Entity.text( "" ) ).getStatus() );
    assertEquals( 405, target( "helix-tray/api/jobs" ).request().post( Entity.json( "{}" ) ).getStatus() );
    assertEquals( 405, target( "helix-tray/api/jobs/" + JOB ).request().delete().getStatus() );
    assertTrue( seen.toString(), seen.isEmpty() );
  }
}
