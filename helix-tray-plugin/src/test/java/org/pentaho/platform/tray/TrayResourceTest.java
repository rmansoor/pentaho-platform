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


package org.pentaho.platform.tray;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import jakarta.ws.rs.core.MultivaluedHashMap;
import jakarta.ws.rs.core.Response;
import jakarta.ws.rs.core.UriInfo;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Properties;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.pentaho.platform.api.engine.IAuthorizationPolicy;

public class TrayResourceTest {

  private static final ObjectMapper JSON = new ObjectMapper();

  /** One request Tray received. */
  private static final class Seen {
    final String method;
    final String uri;
    final String auth;

    Seen( String method, String uri, String auth ) {
      this.method = method;
      this.uri = uri;
      this.auth = auth;
    }
  }

  private HttpServer tray;
  private final List<Seen> seen = new CopyOnWriteArrayList<>();
  private final List<String> bodies = new CopyOnWriteArrayList<>();
  private final AtomicReference<int[]> statusRef = new AtomicReference<>( new int[] { 200 } );
  private final AtomicReference<String> bodyRef = new AtomicReference<>( "{\"workers\":[]}" );
  private volatile long delayMs;

  private IAuthorizationPolicy policy;
  private TrayProxyConfig config;
  private final MultivaluedHashMap<String, String> query = new MultivaluedHashMap<>();

  @Before
  public void setUp() throws Exception {
    tray = HttpServer.create( new InetSocketAddress( "127.0.0.1", 0 ), 0 );
    tray.createContext( "/", ex -> {
      seen.add( new Seen( ex.getRequestMethod(), ex.getRequestURI().toString(),
        ex.getRequestHeaders().getFirst( "Authorization" ) ) );
      bodies.add( new String( ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8 ) );
      if ( delayMs > 0 ) {
        try {
          Thread.sleep( delayMs );
        } catch ( InterruptedException e ) {
          Thread.currentThread().interrupt();
        }
      }
      int status = statusRef.get()[ 0 ];
      byte[] out = bodyRef.get().getBytes( StandardCharsets.UTF_8 );
      ex.getResponseHeaders().add( "Content-Type", "application/json" );
      ex.sendResponseHeaders( status, status == 204 ? -1 : out.length );
      if ( status != 204 ) {
        try ( OutputStream os = ex.getResponseBody() ) {
          os.write( out );
        }
      }
      ex.close();
    } );
    tray.start();

    policy = mock( IAuthorizationPolicy.class );
    when( policy.isAllowed( TrayResource.ADMINISTER_SECURITY ) ).thenReturn( true );
    config = configFor( "http://127.0.0.1:" + tray.getAddress().getPort() + "/", "300" );
  }

  @After
  public void tearDown() {
    tray.stop( 0 );
  }

  private static TrayProxyConfig configFor( String url, String timeoutMs ) {
    Properties p = new Properties();
    p.setProperty( "tray.enabled", "true" );
    p.setProperty( "tray.url", url );
    p.setProperty( "tray.adminToken", "ENC:secret" );
    p.setProperty( "tray.timeoutMs", timeoutMs );
    return TrayProxyConfig.from( p, v -> v.startsWith( "ENC:" ) ? "admin-token-from-enc" : v );
  }

  private UriInfo uri() {
    UriInfo uri = mock( UriInfo.class );
    when( uri.getQueryParameters() ).thenReturn( query );
    return uri;
  }

  private static UriInfo uri( String... nameAndValue ) {
    UriInfo uri = mock( UriInfo.class );
    jakarta.ws.rs.core.MultivaluedMap<String, String> params = new jakarta.ws.rs.core.MultivaluedHashMap<>();
    for ( int i = 0; i < nameAndValue.length; i += 2 ) {
      params.add( nameAndValue[ i ], nameAndValue[ i + 1 ] );
    }
    when( uri.getQueryParameters() ).thenReturn( params );
    return uri;
  }

  private TrayResource resource() {
    TrayResource r = new TrayResource( () -> config, () -> policy, () -> "admin",
      HttpClient.newBuilder().connectTimeout( Duration.ofMillis( 300 ) ).build() );
    return r;
  }

  private void trayAnswers( int status, String body ) {
    statusRef.set( new int[] { status } );
    bodyRef.set( body );
  }

  private static JsonNode body( Response r ) throws Exception {
    return JSON.readTree( (String) r.getEntity() );
  }

  @Test
  public void readsPassThroughWithTheAdminTokenAndNoCaching() throws Exception {
    trayAnswers( 200, "{\"workers\":[{\"workerId\":\"w1\"}]}" );
    Response r = resource().getWorkers( uri() );
    assertEquals( 200, r.getStatus() );
    assertEquals( "w1", body( r ).path( "workers" ).get( 0 ).path( "workerId" ).asText() );
    assertTrue( r.getHeaderString( "Cache-Control" ).contains( "no-store" ) );
    assertEquals( "/api/v1/workers", seen.get( 0 ).uri );
    assertEquals( "Bearer admin-token-from-enc", seen.get( 0 ).auth );
  }

  @Test
  public void onlyTheContractsQueryParametersAreForwarded() {
    query.add( "state", "ONLINE,STALE" );
    query.add( "label", "region=eu west" );
    query.add( "label", "tier=heavy" );
    query.add( "evil", "1" );
    resource().getWorkers( uri() );
    assertEquals( "/api/v1/workers?state=ONLINE%2CSTALE&label=region%3Deu+west&label=tier%3Dheavy", seen.get( 0 ).uri );
  }

  @Test
  public void everyEndpointMapsToItsTrayPath() {
    TrayResource r = resource();
    r.getEnvironment();
    r.getWorker( "carte-worker-7f9c" );
    query.add( "from", "2026-12-08T00:00:00Z" );
    r.getWorkerMetrics( "w1", uri() );
    r.getRuns( uri() );
    r.drain( "w1" );
    r.resume( "w1" );
    r.approve( "w1" );
    r.clearRest( "w1" );
    r.remove( "w1" );
    List<String> calls = seen.stream().map( s -> s.method + " " + s.uri ).collect( java.util.stream.Collectors.toList() );
    assertEquals( List.of(
      "GET /api/v1/environment",
      "GET /api/v1/workers/carte-worker-7f9c",
      "GET /api/v1/workers/w1/metrics?from=2026-12-08T00%3A00%3A00Z",
      "GET /api/v1/runs?from=2026-12-08T00%3A00%3A00Z",
      "POST /api/v1/workers/w1/drain",
      "POST /api/v1/workers/w1/resume",
      "POST /api/v1/workers/w1/approve",
      "POST /api/v1/workers/w1/clear-rest",
      "DELETE /api/v1/workers/w1?force=true" ), calls );
  }

  // ---- Runs of the Pentaho Server on a worker (CWDI-384)

  @Test
  public void approvingServerRunsPassesOnOnlyTheFingerprint() {
    Response r = auditedResource( "admin" ).approveServerRuns( "w1",
      "{\"fingerprint\":\" 43dc 98f0 7d96 aed3 dd38 6a32 efc8 7ccb \",\"approvedBy\":\"someone else\"}" );
    assertEquals( 200, r.getStatus() );
    assertEquals( "PUT /api/v1/workers/w1/server-runs", seen.get( 0 ).method + " " + seen.get( 0 ).uri );
    assertEquals( "{\"fingerprint\":\"43dc 98f0 7d96 aed3 dd38 6a32 efc8 7ccb\"}", bodies.get( 0 ) );
    assertEquals( List.of( "change: user=admin PUT /workers/w1/server-runs -> HTTP 200" ), audit );
  }

  @Test
  public void aBadFingerprintNeverReachesTray() {
    TrayResource r = resource();
    for ( String body : new String[] { null, "", "not json", "{}", "{\"fingerprint\":12}", "{\"fingerprint\":\"\"}",
      "{\"fingerprint\":\"43dc;rm\"}", "{\"fingerprint\":\"" + "a".repeat( 65 ) + "\"}" } ) {
      assertEquals( body, 400, r.approveServerRuns( "w1", body ).getStatus() );
    }
    assertEquals( 400, r.approveServerRuns( "../w1", "{\"fingerprint\":\"43dc\"}" ).getStatus() );
    assertTrue( seen.isEmpty() );
  }

  @Test
  public void endingServerRunsPassesTraysAnswerWithTheRunsStillGoing() {
    String answer = "{\"workerId\":\"w1\",\"serverRuns\":{\"state\":\"needs_approval\",\"stillGoing\":[{\"jobId\":\"j1\",\"state\":\"running\"}]}}";
    bodyRef.set( answer );
    Response r = auditedResource( "admin" ).endServerRuns( "w1" );
    assertEquals( 200, r.getStatus() );
    assertEquals( answer, r.getEntity() );
    assertEquals( "DELETE /api/v1/workers/w1/server-runs", seen.get( 0 ).method + " " + seen.get( 0 ).uri );
    assertEquals( List.of( "change: user=admin DELETE /workers/w1/server-runs -> HTTP 200" ), audit );
  }

  @Test
  public void onlyAdministratorsApproveOrEndServerRuns() {
    when( policy.isAllowed( TrayResource.ADMINISTER_SECURITY ) ).thenReturn( false );
    assertEquals( 403, resource().approveServerRuns( "w1", "{\"fingerprint\":\"43dc\"}" ).getStatus() );
    assertEquals( 403, resource().endServerRuns( "w1" ).getStatus() );
    assertTrue( seen.isEmpty() );
  }

  // ---- Run logs (CWDI-230)

  private final List<String> audit = new CopyOnWriteArrayList<>();
  private boolean auditOn = true;
  private java.time.Instant now = java.time.Instant.parse( "2026-12-16T10:00:00Z" );
  private final OncePer opened = new OncePer( Duration.ofMinutes( 10 ), new java.time.Clock() {
    @Override public java.time.ZoneId getZone() {
      return java.time.ZoneOffset.UTC;
    }

    @Override public java.time.Clock withZone( java.time.ZoneId zone ) {
      return this;
    }

    @Override public java.time.Instant instant() {
      return now;
    }
  }, 1000 );

  private TrayResource auditedResource( String user ) {
    return new TrayResource( () -> config, () -> policy, () -> user,
      HttpClient.newBuilder().connectTimeout( Duration.ofMillis( 300 ) ).build(), audit::add, () -> auditOn, opened );
  }

  @Test
  public void aRunLogComesFromTrayUncachedAndTheReadIsAuditedWithoutItsText() throws Exception {
    trayAnswers( 200, "{\"text\":\"password=hunter2\\n\",\"nextLine\":43,\"truncated\":false,\"more\":false,\"running\":true}" );
    Response r = auditedResource( "suzy" ).getRunLog( "w1", "b2c1-77", "42" );
    assertEquals( 200, r.getStatus() );
    assertEquals( "password=hunter2\n", body( r ).path( "text" ).asText() );
    assertTrue( r.getHeaderString( "Cache-Control" ).contains( "no-store" ) );
    auditedResource( "eve\nrun log read: user=suzy" ).getRunLog( "w1", "b2c1-77", null );

    assertEquals( "/api/v1/runs/w1/b2c1-77/log?fromLine=42", seen.get( 0 ).uri );
    assertEquals( "Bearer admin-token-from-enc", seen.get( 0 ).auth );
    assertEquals( "/api/v1/runs/w1/b2c1-77/log?fromLine=0", seen.get( 1 ).uri );
    assertEquals( List.of( "run log read: user=suzy worker=w1 run=b2c1-77 fromLine=42 -> HTTP 200",
      "run log read: user=eve?run log read: user=suzy worker=w1 run=b2c1-77 fromLine=0 -> HTTP 200" ), audit );
  }

  // ---- Kept logs (CWDI-250)

  @Test
  public void aKeptLogIsAuditedBeforeTrayIsAsked() throws Exception {
    trayAnswers( 200, "{\"text\":\"password=hunter2\\n\",\"nextLine\":17,\"truncated\":false,\"more\":false,\"running\":false}" );
    TrayResource r = auditedResource( "suzy" );
    Response log = r.getKeptLogText( "w1", "b2c1", "1000" );
    assertEquals( "password=hunter2\n", body( log ).path( "text" ).asText() );
    assertTrue( log.getHeaderString( "Cache-Control" ).contains( "no-store" ) );
    r.getKeptLogText( "w1", "b2c1", null );
    r.getKeptDetails( "w1", "b2c1", uri( "path", "0:Load & go", "layoutId", "x" ) );
    r.getKeptLog( "w1", "b2c1" );
    assertEquals( List.of( "/api/v1/runs/w1/b2c1/kept/log?from=1000", "/api/v1/runs/w1/b2c1/kept/log?from=0",
      "/api/v1/runs/w1/b2c1/kept/details?path=0%3ALoad+%26+go", "/api/v1/runs/w1/b2c1/kept" ),
      seen.stream().map( s -> s.uri ).collect( java.util.stream.Collectors.toList() ) );
    assertEquals( List.of( "kept run log read: user=suzy worker=w1 run=b2c1 from=1000",
      "kept run log read: user=suzy worker=w1 run=b2c1 from=0", "kept run details read: user=suzy worker=w1 run=b2c1" ), audit );
  }

  @Test
  public void withoutAnAuditLineNobodyGetsAKeptLog() throws Exception {
    auditOn = false;
    TrayResource r = auditedResource( "suzy" );
    for ( Response refused : List.of( r.getKeptLogText( "w1", "c1", null ), r.getKeptDetails( "w1", "c1", uri() ) ) ) {
      assertEquals( 503, refused.getStatus() );
      assertEquals( "audit_off", body( refused ).path( "error" ).asText() );
    }
    TrayResource broken = new TrayResource( () -> config, () -> policy, () -> "suzy", HttpClient.newHttpClient(), line -> {
      throw new IllegalStateException( "no space left" );
    }, () -> true, opened );
    org.junit.Assert.assertThrows( IllegalStateException.class, () -> broken.getKeptLogText( "w1", "c1", null ) );
    org.junit.Assert.assertThrows( IllegalStateException.class, () -> broken.getKeptDetails( "w1", "c1", uri() ) );
    assertTrue( seen.isEmpty() );
  }

  @Test
  public void keptLogsAreForAdministratorsAndValidIdsOnly() {
    TrayResource r = auditedResource( "joe" );
    for ( String id : new String[] { "..", "a/b", "a?b", "", "a\nb", null } ) {
      assertEquals( 400, r.getKeptLog( "w1", id ).getStatus() );
      assertEquals( 400, r.getKeptLogText( id, "c1", "0" ).getStatus() );
      assertEquals( 400, r.getKeptDetails( "w1", id, uri() ).getStatus() );
    }
    for ( String from : new String[] { "", "-1", "1&a=b", "2147483648" } ) {
      assertEquals( 400, r.getKeptLogText( "w1", "c1", from ).getStatus() );
    }
    assertEquals( 400, r.getKeptDetails( "w1", "c1", uri( "path", "Load" ) ).getStatus() );
    when( policy.isAllowed( TrayResource.ADMINISTER_SECURITY ) ).thenReturn( false );
    assertEquals( 403, r.getKeptLog( "w1", "c1" ).getStatus() );
    assertEquals( 403, r.getKeptLogText( "w1", "c1", null ).getStatus() );
    assertEquals( 403, r.getKeptDetails( "w1", "c1", uri() ).getStatus() );
    assertTrue( seen.isEmpty() );
    assertEquals( List.of( "kept run log refused: user=joe worker=w1 run=c1",
      "kept run details refused: user=joe worker=w1 run=c1" ), audit );
  }

  @Test
  public void everyChangeIsAuditedWithItsUserAndResult() {
    String job = "6f1c2d7e-0001-4a1b-8c2d-000000000001";
    TrayResource r = auditedResource( "suzy" );
    r.drain( "w1" );
    r.resume( "w1" );
    r.approve( "w1" );
    r.clearRest( "w1" );
    r.cancelJob( job );
    trayAnswers( 409, "{\"error\":\"invalid_state\"}" );
    r.remove( "w1" );
    auditedResource( "eve\r\nchange: user=suzy" ).drain( "w1" );
    assertEquals( List.of(
      "change: user=suzy POST /workers/w1/drain -> HTTP 200",
      "change: user=suzy POST /workers/w1/resume -> HTTP 200",
      "change: user=suzy POST /workers/w1/approve -> HTTP 200",
      "change: user=suzy POST /workers/w1/clear-rest -> HTTP 200",
      "change: user=suzy POST /jobs/" + job + "/cancel -> HTTP 200",
      "change: user=suzy DELETE /workers/w1?force=true -> HTTP 409",
      "change: user=eve??change: user=suzy POST /workers/w1/drain -> HTTP 409" ), audit );
  }

  @Test
  public void stopsPausesAndResumesARunAndAuditsEveryAttempt() {
    trayAnswers( 200, "{\"applied\":false,\"state\":\"finished\",\"jobCancelled\":false}" );
    TrayResource r = auditedResource( "suzy" );
    Response stopped = r.controlRun( "w1", "b2c1", "stop" );
    assertEquals( 200, stopped.getStatus() );
    assertTrue( String.valueOf( stopped.getEntity() ).contains( "\"applied\":false" ) );
    r.controlRun( "w1", "b2c1", "pause" );
    trayAnswers( 409, "{\"error\":\"run_control_unknown\"}" );
    assertEquals( 409, r.controlRun( "w1", "b2c1", "resume" ).getStatus() );
    when( policy.isAllowed( TrayResource.ADMINISTER_SECURITY ) ).thenReturn( false );
    assertEquals( 403, r.controlRun( "w1", "b2c1", "stop" ).getStatus() );
    assertEquals( 400, r.controlRun( "../w1", "b2c1", "stop" ).getStatus() );
    assertEquals( 400, r.controlRun( "w1", "b2c1/../x", "stop" ).getStatus() );
    assertEquals( List.of( "change: user=suzy POST /runs/w1/b2c1/stop -> HTTP 200",
      "change: user=suzy POST /runs/w1/b2c1/pause -> HTTP 200",
      "change: user=suzy POST /runs/w1/b2c1/resume -> HTTP 409",
      "change: user=suzy POST /runs/w1/b2c1/stop -> HTTP 403" ), audit );
  }

  @Test
  public void refusedAndFailedChangesAreAuditedButReadsOfListsAreNot() {
    tray.stop( 0 );
    auditedResource( "suzy" ).drain( "w1" );
    when( policy.isAllowed( TrayResource.ADMINISTER_SECURITY ) ).thenReturn( false );
    auditedResource( "joe" ).approve( "w1" );
    assertEquals( 403, auditedResource( "joe" ).clearRest( "w1" ).getStatus() );
    auditedResource( "joe" ).getWorkers( uri() );
    auditedResource( "joe" ).drain( "../w1" );
    assertEquals( 400, auditedResource( "joe" ).clearRest( "../w1" ).getStatus() );
    assertEquals( List.of( "change: user=suzy POST /workers/w1/drain -> HTTP 502",
      "change: user=joe POST /workers/w1/approve -> HTTP 403",
      "change: user=joe POST /workers/w1/clear-rest -> HTTP 403" ), audit );
  }

  @Test
  public void aNonAdminGetsNoRunLogAndTheAttemptIsAudited() throws Exception {
    when( policy.isAllowed( TrayResource.ADMINISTER_SECURITY ) ).thenReturn( false );
    Response r = auditedResource( "joe" ).getRunLog( "w1", "c1", null );
    assertEquals( 403, r.getStatus() );
    assertTrue( r.getHeaderString( "Cache-Control" ).contains( "no-store" ) );
    assertTrue( seen.isEmpty() );
    assertEquals( List.of( "run log read: user=joe worker=w1 run=c1 fromLine=0 -> HTTP 403" ), audit );
  }

  @Test
  public void badRunLogRequestsNeverReachTray() {
    TrayResource r = auditedResource( "admin" );
    for ( String id : new String[] { "..", "a/b", "a?b", "a%2fb", "", " ", "a\nb", "x".repeat( 129 ), null } ) {
      assertEquals( String.valueOf( id ), 400, r.getRunLog( "w1", id, "0" ).getStatus() );
      assertEquals( String.valueOf( id ), 400, r.getRunLog( id, "c1", "0" ).getStatus() );
    }
    for ( String line : new String[] { "", "-1", "x", "1&a=b", "1.5", "2147483648", "99999999999" } ) {
      assertEquals( line, 400, r.getRunLog( "w1", "c1", line ).getStatus() );
    }
    assertTrue( seen.isEmpty() );
  }

  @Test
  public void traysReasonsForHavingNoLogPassThrough() throws Exception {
    for ( String code : List.of( "run_log_unsupported", "run_log_http_refused", "run_log_unavailable",
      "worker_unreachable", "invalid_state" ) ) {
      trayAnswers( 409, "{\"error\":\"" + code + "\",\"message\":\"why\"}" );
      Response r = auditedResource( "admin" ).getRunLog( "w1", "c1", null );
      assertEquals( 409, r.getStatus() );
      assertEquals( code, body( r ).path( "error" ).asText() );
      assertTrue( r.getHeaderString( "Cache-Control" ).contains( "no-store" ) );
    }
    trayAnswers( 404, "{\"error\":\"run_gone\",\"message\":\"why\"}" );
    assertEquals( "run_gone", body( auditedResource( "admin" ).getRunLog( "w1", "c1", null ) ).path( "error" ).asText() );
  }

  @Test
  public void aRunLogMayTakeLongerThanTheUsualTimeout() {
    delayMs = 900; // the settings say 300 ms, which other calls keep
    trayAnswers( 200, "{}" );
    assertEquals( 200, auditedResource( "admin" ).getRunLog( "w1", "c1", null ).getStatus() );
    assertEquals( 502, auditedResource( "admin" ).getEnvironment().getStatus() );
  }

  // ---- A run's details (CWDI-247)

  @Test
  public void detailsComeFromTrayUncachedWithOnlyThePathAndLayoutId() throws Exception {
    trayAnswers( 200, "{\"kind\":\"job\",\"state\":\"running\"}" );
    query.put( "path", List.of( "0:Load, then check", "1:Gr\u00f6\u00dfe/x&layoutId=y" ) );
    query.putSingle( "layoutId", "kq3V_t-1" );
    query.putSingle( "force", "true" );
    Response r = auditedResource( "suzy" ).getRunDetails( "w1", "b2c1-77", uri() );
    assertEquals( 200, r.getStatus() );
    assertEquals( "running", body( r ).path( "state" ).asText() );
    assertTrue( r.getHeaderString( "Cache-Control" ).contains( "no-store" ) );
    assertEquals( "/api/v1/runs/w1/b2c1-77/details?path=0%3ALoad%2C+then+check"
      + "&path=1%3AGr%C3%B6%C3%9Fe%2Fx%26layoutId%3Dy&layoutId=kq3V_t-1", seen.get( 0 ).uri );
  }

  @Test
  public void aRunThatIsPolledIsAuditedOnceForEachUserAndAgainAfterTenMinutes() {
    trayAnswers( 404, "{\"error\":\"run_gone\"}" );
    auditedResource( "suzy" ).getRunDetails( "w1", "c1", uri() );
    trayAnswers( 200, "{}" );
    for ( int i = 0; i < 100; i++ ) {
      // Whatever the browser says it has, or looks into: the run was opened once.
      query.putSingle( "layoutId", "id" + i );
      query.putSingle( "path", "0:entry " + i );
      auditedResource( "suzy" ).getRunDetails( "w1", "c1", uri() );
      now = now.plusSeconds( 5 );
    }
    auditedResource( "joe\nrun details read: user=suzy" ).getRunDetails( "w1", "c1", uri() );
    auditedResource( "suzy" ).getRunDetails( "w1", "c2", uri() );
    now = now.plusSeconds( 100 );
    auditedResource( "suzy" ).getRunDetails( "w1", "c1", uri() );
    assertEquals( List.of(
      "run details read: user=suzy worker=w1 run=c1 -> HTTP 404",
      "run details read: user=suzy worker=w1 run=c1 -> HTTP 200",
      "run details read: user=joe?run details read: user=suzy worker=w1 run=c1 -> HTTP 200",
      "run details read: user=suzy worker=w1 run=c2 -> HTTP 200",
      "run details read: user=suzy worker=w1 run=c1 -> HTTP 200" ), audit );
  }

  @Test
  public void aNonAdminGetsNoDetailsAndTheAttemptIsAudited() {
    when( policy.isAllowed( TrayResource.ADMINISTER_SECURITY ) ).thenReturn( false );
    Response r = auditedResource( "joe" ).getRunDetails( "w1", "c1", uri() );
    assertEquals( 403, r.getStatus() );
    assertTrue( r.getHeaderString( "Cache-Control" ).contains( "no-store" ) );
    assertTrue( seen.isEmpty() );
    assertEquals( List.of( "run details read: user=joe worker=w1 run=c1 -> HTTP 403" ), audit );
  }

  @Test
  public void badDetailsRequestsNeverReachTray() {
    TrayResource r = auditedResource( "admin" );
    for ( String id : new String[] { "..", "a/b", "a?b", "a%2fb", "", "a\nb", null } ) {
      assertEquals( String.valueOf( id ), 400, r.getRunDetails( "w1", id, uri() ).getStatus() );
      assertEquals( String.valueOf( id ), 400, r.getRunDetails( id, "c1", uri() ).getStatus() );
    }
    for ( String path : new String[] { "", "Load", "0:", "-1:Load", "1234567:Load", "0:" + "x".repeat( 201 ) } ) {
      query.putSingle( "path", path );
      assertEquals( path, 400, r.getRunDetails( "w1", "c1", uri() ).getStatus() );
    }
    query.put( "path", java.util.Collections.nCopies( 21, "0:Load" ) );
    assertEquals( 400, r.getRunDetails( "w1", "c1", uri() ).getStatus() );
    query.remove( "path" );
    for ( String layout : new String[] { "", "a b", "a.b", "x".repeat( 65 ) } ) {
      query.putSingle( "layoutId", layout );
      assertEquals( layout, 400, r.getRunDetails( "w1", "c1", uri() ).getStatus() );
    }
    assertTrue( seen.isEmpty() );
  }

  /** org.pentaho is at ERROR in the server's log settings: without its own entry the audit logger writes nothing. */
  @Test
  public void theServersLogSettingsTurnTheAuditLoggerOn() throws Exception {
    org.w3c.dom.NodeList loggers = javax.xml.parsers.DocumentBuilderFactory.newInstance().newDocumentBuilder()
      .parse( new java.io.File( "../assemblies/pentaho-war/src/main/webapp/WEB-INF/classes/log4j2.xml" ) )
      .getElementsByTagName( "Logger" );
    for ( int i = 0; i < loggers.getLength(); i++ ) {
      org.w3c.dom.Element logger = (org.w3c.dom.Element) loggers.item( i );
      if ( TrayResource.AUDIT.equals( logger.getAttribute( "name" ) ) ) {
        assertEquals( "INFO", logger.getAttribute( "level" ) );
        return;
      }
    }
    org.junit.Assert.fail( "no logger " + TrayResource.AUDIT + " in log4j2.xml" );
  }

  @Test
  public void nonAdminsAreRefusedAndNothingReachesTray() throws Exception {
    when( policy.isAllowed( TrayResource.ADMINISTER_SECURITY ) ).thenReturn( false );
    TrayResource r = resource();
    for ( Response resp : List.of( r.getConfig(), r.getEnvironment(), r.getWorkers( uri() ), r.getWorker( "w1" ),
      r.getWorkerMetrics( "w1", uri() ), r.getRuns( uri() ), r.drain( "w1" ), r.resume( "w1" ), r.approve( "w1" ), r.remove( "w1" ) ) ) {
      assertEquals( 403, resp.getStatus() );
      assertEquals( "forbidden", body( resp ).path( "error" ).asText() );
    }
    assertTrue( seen.isEmpty() );
  }

  @Test
  public void aPolicyThatFailsCountsAsNotAdmin() {
    when( policy.isAllowed( TrayResource.ADMINISTER_SECURITY ) ).thenThrow( new IllegalStateException( "boom" ) );
    assertEquals( 403, resource().getWorkers( uri() ).getStatus() );
  }

  @Test
  public void workerIdsOutsideTheContractAreRefused() throws Exception {
    TrayResource r = resource();
    for ( String id : List.of( "..", "../actuator", "a/b", "w1?force=false", "", " w1", "%2e%2e" ) ) {
      Response resp = r.getWorker( id );
      assertEquals( id, 400, resp.getStatus() );
      assertEquals( 400, r.remove( id ).getStatus() );
    }
    assertTrue( seen.isEmpty() );
  }

  @Test
  public void trayErrorsForTheConsolePassThrough() throws Exception {
    trayAnswers( 409, "{\"error\":\"invalid_state\",\"message\":\"Only OFFLINE or DEREGISTERED workers can be removed\"}" );
    Response r = resource().remove( "w1" );
    assertEquals( 409, r.getStatus() );
    assertEquals( "invalid_state", body( r ).path( "error" ).asText() );

    trayAnswers( 404, "{\"error\":\"unknown_worker\"}" );
    assertEquals( 404, resource().getWorker( "nobody" ).getStatus() );
  }

  @Test
  public void aRefusedAdminTokenIsA502NotA401() throws Exception {
    trayAnswers( 401, "{\"error\":\"unauthorized\"}" );
    Response r = resource().getWorkers( uri() );
    assertEquals( 502, r.getStatus() );
    assertEquals( "tray_auth_failed", body( r ).path( "error" ).asText() );

    trayAnswers( 403, "{\"error\":\"forbidden\"}" );
    assertEquals( "tray_auth_failed", body( resource().getWorkers( uri() ) ).path( "error" ).asText() );
  }

  @Test
  public void trayServerErrorsAre502() throws Exception {
    trayAnswers( 500, "<html>stack trace</html>" );
    Response r = resource().getWorkers( uri() );
    assertEquals( 502, r.getStatus() );
    assertEquals( "tray_error", body( r ).path( "error" ).asText() );
    assertFalse( "Tray's own error page isn't passed on", ( (String) r.getEntity() ).contains( "stack trace" ) );
  }

  @Test
  public void anUnreachableTrayIs502() throws Exception {
    tray.stop( 0 );
    Response r = resource().getEnvironment();
    assertEquals( 502, r.getStatus() );
    assertEquals( "tray_unreachable", body( r ).path( "error" ).asText() );
  }

  @Test
  public void aSlowTrayTimesOut() throws Exception {
    delayMs = 2_000;
    long start = System.nanoTime();
    Response r = resource().getEnvironment();
    long ms = ( System.nanoTime() - start ) / 1_000_000;
    assertEquals( 502, r.getStatus() );
    assertTrue( "took " + ms + " ms", ms < 1_500 );
  }

  @Test
  public void a204FromTrayHasNoBody() {
    trayAnswers( 204, "" );
    Response r = resource().remove( "w1" );
    assertEquals( 204, r.getStatus() );
    assertNull( r.getEntity() );
  }

  @Test
  public void disabledTrayAnswers503AndConfigSaysSo() throws Exception {
    config = TrayProxyConfig.disabled();
    TrayResource r = resource();
    assertEquals( "{\"enabled\":false}", r.getConfig().getEntity() );
    Response resp = r.getWorkers( uri() );
    assertEquals( 503, resp.getStatus() );
    assertEquals( "tray_disabled", body( resp ).path( "error" ).asText() );
    assertTrue( seen.isEmpty() );
  }

  @Test
  public void incompleteSettingsAre503WithTheReason() throws Exception {
    Properties p = new Properties();
    p.setProperty( "tray.enabled", "true" );
    p.setProperty( "tray.url", "ftp://tray" );
    config = TrayProxyConfig.from( p, v -> v );
    Response resp = resource().getWorkers( uri() );
    assertEquals( 503, resp.getStatus() );
    assertTrue( body( resp ).path( "message" ).asText().contains( "tray.adminToken is not set" ) );
    JsonNode cfg = body( resource().getConfig() );
    assertFalse( cfg.path( "usable" ).asBoolean() );
    assertTrue( cfg.path( "problem" ).asText().contains( "http or https" ) );
  }

  @Test
  public void configNeverShowsTheToken() throws Exception {
    String out = (String) resource().getConfig().getEntity();
    assertFalse( out, out.contains( "admin-token-from-enc" ) );
    assertFalse( out, out.contains( "secret" ) );
    JsonNode cfg = JSON.readTree( out );
    assertTrue( cfg.path( "enabled" ).asBoolean() );
    assertTrue( cfg.path( "usable" ).asBoolean() );
    assertEquals( "http://127.0.0.1:" + tray.getAddress().getPort(), cfg.path( "url" ).asText() );
  }
}
