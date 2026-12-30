/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package org.pentaho.platform.web.http.api.resources;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.ws.rs.core.Response;
import org.junit.Before;
import org.junit.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.pentaho.platform.api.pipelines.IPipelineRunLogAccess;
import org.pentaho.platform.api.pipelines.IPipelineRunService;
import org.pentaho.platform.api.pipelines.PipelineKind;
import org.pentaho.platform.api.pipelines.PipelineRun;
import org.pentaho.platform.api.pipelines.PipelineRunControl;
import org.pentaho.platform.api.pipelines.PipelineRunOrigin;
import org.pentaho.platform.api.pipelines.PipelineRunRefused;
import org.pentaho.platform.api.pipelines.PipelineRunRequest;
import org.pentaho.platform.api.pipelines.PipelineRunState;
import org.pentaho.platform.api.pipelines.PipelineRunSubmission;
import org.pentaho.platform.api.pipelines.PipelineRunsStatus;
import org.pentaho.platform.plugin.services.pipelines.PipelineRunAccess;
import org.pentaho.platform.plugin.services.pipelines.PipelineRunSettings;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** CWDI-326: the address for pipeline runs. */
public class PipelineRunsResourceTest {
  private static final String JSON_TYPE = "application/json";
  private static final String SAMPLE = "{\"path\":\"/public/etl/Load.ktr\"}";

  private final PipelineRunSettings settings = mock( PipelineRunSettings.class );
  private final PipelineRunAccess access = mock( PipelineRunAccess.class );
  private final IPipelineRunLogAccess log = mock( IPipelineRunLogAccess.class );
  private IPipelineRunService runs = mock( IPipelineRunService.class );
  private IPipelineRunLogAccess rule = log;
  private final PipelineRunsResource resource = new PipelineRunsResource( settings, () -> runs, access, () -> rule );

  private static PipelineRun run( PipelineRunState state ) {
    return new PipelineRun( "r 1", PipelineKind.TRANSFORMATION, "/public/etl/Load.ktr", "Load", "suzy", PipelineRunOrigin.API, null, state, "NO_WORKER",
      "No worker is free.", 2, null, "worker-7", Instant.parse( "2026-12-21T10:00:00Z" ), null, null );
  }

  @Before
  public void on() throws Exception {
    when( settings.useRunService() ).thenReturn( true );
    when( access.mayUse( any() ) ).thenReturn( true );
    when( runs.get( "r 1" ) ).thenReturn( Optional.of( run( PipelineRunState.RUNNING ) ) );
    when( runs.submit( any() ) ).thenReturn( new PipelineRunSubmission( run( PipelineRunState.WAITING ), PipelineRunSubmission.Outcome.QUEUED ) );
  }

  private static JsonNode body( Response r ) throws Exception {
    return new ObjectMapper().readTree( (String) r.getEntity() );
  }

  private static void refused( int status, String code, Response r ) throws Exception {
    assertEquals( r.getEntity() + "", status, r.getStatus() );
    assertEquals( code, body( r ).get( "code" ).asText() );
    assertFalse( body( r ).get( "message" ).asText().isBlank() );
  }

  @Test
  public void aSavedFileRunsWithWhatWasSent() throws Exception {
    Response r = resource.submit( "{\"path\":\"/public/etl/Load.kjb\",\"parameters\":{\"YEAR\":2026,\"NAME\":\"x\"},\"variables\":{\"DIR\":\"\"},"
      + "\"arguments\":[\"a\"],\"logLevel\":\"Detailed\",\"safeMode\":true,\"gatherMetrics\":true,\"startEntry\":\"Second\",\"requestId\":\"q1\"}",
      "application/json; charset=utf-8", "console" );
    assertEquals( 201, r.getStatus() );
    assertTrue( r.getLocation().toString(), r.getLocation().toString().endsWith( "pipeline-runs/r%201" ) );
    ArgumentCaptor<PipelineRunRequest> sent = ArgumentCaptor.forClass( PipelineRunRequest.class );
    verify( runs ).submit( sent.capture() );
    PipelineRunRequest q = sent.getValue();
    assertEquals( "/public/etl/Load.kjb", q.path() );
    assertEquals( Map.of( "YEAR", "2026", "NAME", "x" ), q.parameters() );
    assertEquals( Map.of( "DIR", "" ), q.variables() );
    assertEquals( List.of( "a" ), q.arguments() );
    assertEquals( "Detailed", q.logLevel() );
    assertTrue( q.safeMode() && q.gatherMetrics() );
    assertEquals( "Second", q.startEntry() );
    assertEquals( "q1", q.requestId() );
    assertEquals( PipelineRunOrigin.RUN_NOW, q.origin() );
    assertNull( "only saved files", q.content() );
  }

  @Test
  public void aRunIsDescribedWithoutValuesAndTheWorkerIsForAdministrators() throws Exception {
    JsonNode run = body( resource.get( "r 1" ) );
    assertEquals( "RUNNING", run.get( "state" ).asText() );
    assertFalse( run.get( "ended" ).asBoolean() );
    assertEquals( "2026-12-21T10:00:00Z", run.get( "submittedAt" ).asText() );
    assertTrue( run.get( "startedAt" ).isNull() );
    assertFalse( run.has( "worker" ) );
    assertFalse( "not counted yet", run.has( "errors" ) );
    when( access.isAdministrator() ).thenReturn( true );
    assertEquals( "worker-7", body( resource.get( "r 1" ) ).get( "worker" ).asText() );
  }

  @Test
  public void whatCantBeReadIsRefusedWithoutQuotingIt() throws Exception {
    for ( String body : new String[] { null, "", "[]", "{\"path\":\"/a.ktr\",\"password\":secret}", "{}", "{\"path\":5}", "{\"path\":\"a.ktr\"}",
      "{\"path\":\"/a.prpt\"}", "{\"path\":\"/a.ktr\",\"content\":\"<x/>\"}", "{\"path\":\"/a.ktr\",\"path\":\"/b.ktr\"}",
      "{\"path\":\"/a.ktr\",\"parameters\":[]}", "{\"path\":\"/a.ktr\",\"parameters\":{\"P\":{}}}", "{\"path\":\"/a.ktr\",\"arguments\":\"a\"}",
      "{\"path\":\"/a.ktr\",\"safeMode\":\"yes\"}", "{\"path\":\"/a.ktr\",\"startEntry\":\"x\"}", " ".repeat( PipelineRunsResource.LONGEST_REQUEST + 1 ) } ) {
      Response r = resource.submit( body, JSON_TYPE, null );
      refused( 400, "BAD_REQUEST", r );
      assertFalse( r.getEntity().toString().contains( "secret" ) );
    }
    verify( runs, never() ).submit( any() );
  }

  @Test
  public void anotherSitesFormCantStartOrStopARun() throws Exception {
    for ( String type : new String[] { null, "text/plain", "application/x-www-form-urlencoded", "multipart/form-data", "text/plain; application/json" } ) {
      refused( 415, "NOT_JSON", resource.submit( SAMPLE, type, null ) );
      refused( 415, "NOT_JSON", resource.stop( "r 1", type ) );
    }
    verifyNoInteractions( runs );
  }

  @Test
  public void everyRefusalHasItsStatus() throws Exception {
    Map<PipelineRunRefused.Kind, Integer> expected = Map.of( PipelineRunRefused.Kind.NOT_ALLOWED, 403, PipelineRunRefused.Kind.NOT_FOUND, 404,
      PipelineRunRefused.Kind.INVALID, 422, PipelineRunRefused.Kind.TOO_MANY, 429, PipelineRunRefused.Kind.NOT_CONFIGURED, 503,
      PipelineRunRefused.Kind.UNREACHABLE, 503, PipelineRunRefused.Kind.APPROVAL_NEEDED, 409, PipelineRunRefused.Kind.REQUEST_ID_REUSED, 409 );
    assertEquals( PipelineRunRefused.Kind.values().length, expected.size() );
    for ( Map.Entry<PipelineRunRefused.Kind, Integer> e : expected.entrySet() ) {
      runs = mock( IPipelineRunService.class );
      when( runs.submit( any() ) ).thenThrow( new PipelineRunRefused( e.getKey(), "why" ) );
      refused( e.getValue(), e.getKey().name(), resource.submit( SAMPLE, JSON_TYPE, null ) );
    }
    runs = mock( IPipelineRunService.class );
    when( runs.submit( any() ) ).thenThrow( new IllegalStateException( "internal detail" ) );
    Response r = resource.submit( SAMPLE, JSON_TYPE, null );
    refused( 500, "ERROR", r );
    assertFalse( r.getEntity().toString().contains( "internal detail" ) );
  }

  @Test
  public void aRepeatedRequestGivesTheFirstRunButNeverAnotherFilesOrPersons() throws Exception {
    when( runs.submit( any() ) ).thenReturn( new PipelineRunSubmission( run( PipelineRunState.RUNNING ), PipelineRunSubmission.Outcome.REPEATED ) );
    assertEquals( 200, resource.submit( SAMPLE, JSON_TYPE, null ).getStatus() );
    refused( 409, "REQUEST_ID_REUSED", resource.submit( "{\"path\":\"/public/other.ktr\"}", JSON_TYPE, null ) );
    when( access.mayUse( any() ) ).thenReturn( false );
    refused( 409, "REQUEST_ID_REUSED", resource.submit( SAMPLE, JSON_TYPE, null ) );
  }

  @Test
  public void switchedOffNothingStartsButExistingRunsCanBeSeenReadAndStopped() throws Exception {
    when( settings.useRunService() ).thenReturn( false );
    refused( 503, "SWITCHED_OFF", resource.submit( SAMPLE, JSON_TYPE, null ) );
    verify( runs, never() ).submit( any() );
    assertEquals( 200, resource.get( "r 1" ).getStatus() );
    when( log.openLog( any() ) ).thenReturn( true );
    when( runs.log( anyString(), anyInt() ) ).thenReturn( List.of( "line" ) );
    assertEquals( 200, resource.log( "r 1", 500 ).getStatus() );
    when( runs.control( "r 1", PipelineRunControl.STOP ) ).thenReturn( true );
    assertEquals( 202, resource.stop( "r 1", JSON_TYPE ).getStatus() );
    JsonNode status = body( resource.status() );
    assertFalse( status.get( "enabled" ).asBoolean() || status.get( "ready" ).asBoolean() );
    assertEquals( "SWITCHED_OFF", status.get( "reasonCode" ).asText() );
  }

  @Test
  public void withoutAServiceItSaysSo() throws Exception {
    runs = null;
    refused( 503, "NOT_CONFIGURED", resource.submit( SAMPLE, JSON_TYPE, null ) );
    refused( 503, "NOT_CONFIGURED", resource.get( "r 1" ) );
    assertEquals( "NOT_CONFIGURED", body( resource.status() ).get( "reasonCode" ).asText() );
    runs = mock( IPipelineRunService.class );
    when( runs.status() ).thenReturn( new PipelineRunsStatus( true, null, null ) );
    assertTrue( body( resource.status() ).get( "ready" ).asBoolean() );
  }

  @Test
  public void somebodyElsesRunAndOneThatIsntThereAnswerTheSame() throws Exception {
    Response missing = resource.get( "nope" );
    refused( 404, "NOT_FOUND", missing );
    when( access.mayUse( any() ) ).thenReturn( false );
    for ( Response r : List.of( resource.get( "r 1" ), resource.log( "r 1", 5 ), resource.stop( "r 1", JSON_TYPE ) ) ) {
      assertEquals( 404, r.getStatus() );
      assertEquals( missing.getEntity(), r.getEntity() );
    }
    verify( runs, never() ).control( any(), any() );
    verifyNoInteractions( log );
  }

  @Test
  public void theLogIsTextAndTheRuleIsAskedBeforeItIsRead() throws Exception {
    when( log.openLog( any() ) ).thenReturn( true );
    when( runs.log( anyString(), anyInt() ) ).thenReturn( List.of( "<script>alert(1)</script>", "two" ) );
    Response r = resource.log( "r 1", 9_999_999 );
    assertEquals( "<script>alert(1)</script>\ntwo", r.getEntity() );
    assertEquals( "text/plain", r.getMediaType().getType() + "/" + r.getMediaType().getSubtype() );
    assertEquals( "nosniff", r.getHeaderString( "X-Content-Type-Options" ) );
    assertEquals( "no-store", r.getHeaderString( "Cache-Control" ) );
    InOrder order = inOrder( log, runs );
    order.verify( log ).openLog( any() );
    order.verify( runs ).log( "r 1", PipelineRunsResource.MOST_LINES );
  }

  @Test
  public void withoutTheRuleOrWhenItSaysNoThereIsNoLog() throws Exception {
    refused( 404, "NOT_FOUND", resource.log( "r 1", 5 ) );
    rule = null;
    refused( 404, "NOT_FOUND", resource.log( "r 1", 5 ) );
    verify( runs, never() ).log( anyString(), anyInt() );
  }

  @Test
  public void aRunThatHasEndedCantBeStopped() throws Exception {
    when( runs.control( "r 1", PipelineRunControl.STOP ) ).thenReturn( false ); // it ended in between
    refused( 409, "HAS_ENDED", resource.stop( "r 1", JSON_TYPE ) );
    when( runs.get( "r 1" ) ).thenReturn( Optional.of( run( PipelineRunState.FINISHED ) ) );
    refused( 409, "HAS_ENDED", resource.stop( "r 1", JSON_TYPE ) );
    verify( runs ).control( "r 1", PipelineRunControl.STOP );
  }

  // CWDI-327: the switch for runs inside the server

  private final List<String> changes = new java.util.ArrayList<>();
  private final PipelineRunsResource admin = new PipelineRunsResource( settings, () -> runs, access, () -> rule,
    new org.pentaho.platform.plugin.services.pipelines.ServerRunsPolicy( settings, () -> "admin",
      ( who, what, type, message, value ) -> changes.add( who + ": " + message ) ), () -> "admin" );

  @Test
  public void onlyAnAdministratorSeesOrChangesTheSwitch() throws Exception {
    when( access.isAdministrator() ).thenReturn( false );
    refused( 403, "NOT_ALLOWED", admin.serverRuns() );
    refused( 403, "NOT_ALLOWED", admin.chooseServerRuns( "{\"allowed\":false}", JSON_TYPE ) );
    org.mockito.Mockito.verify( settings, org.mockito.Mockito.never() ).choose( org.mockito.ArgumentMatchers.anyBoolean(), any() );
    assertTrue( changes.isEmpty() );
  }

  @Test
  public void theSwitchShowsWhetherItWasSet() throws Exception {
    when( access.isAdministrator() ).thenReturn( true );
    when( settings.serverRuns() ).thenReturn( new PipelineRunSettings.ServerRuns( false, PipelineRunSettings.Source.NOT_SET, null, null ) );
    JsonNode json = body( admin.serverRuns() );
    assertFalse( json.get( "allowed" ).asBoolean() );
    assertFalse( json.get( "decided" ).asBoolean() );
    assertEquals( "NOT_SET", json.get( "source" ).asText() );
    assertFalse( json.get( "notice" ).asText().isBlank() );
  }

  @Test
  public void anAdministratorsChangeIsSavedAndAudited() throws Exception {
    when( access.isAdministrator() ).thenReturn( true );
    when( settings.choose( false, "admin" ) ).thenReturn( new PipelineRunSettings.ServerRuns( true, PipelineRunSettings.Source.NOT_SET, null, null ) );
    when( settings.serverRuns() ).thenReturn( new PipelineRunSettings.ServerRuns( false, PipelineRunSettings.Source.ADMINISTRATOR, "admin",
      Instant.parse( "2026-12-23T10:00:00Z" ) ) );
    Response r = admin.chooseServerRuns( "{\"allowed\":false}", "application/json" );
    assertEquals( 200, r.getStatus() );
    JsonNode json = body( r );
    assertFalse( json.get( "allowed" ).asBoolean() );
    assertEquals( "ADMINISTRATOR", json.get( "source" ).asText() );
    assertEquals( "admin", json.get( "changedBy" ).asText() );
    assertFalse( json.has( "notice" ) );
    assertEquals( List.of( "admin: allowed -> not allowed" ), changes );
  }

  @Test
  public void aChangeMustBeJsonAndSayTrueOrFalse() throws Exception {
    when( access.isAdministrator() ).thenReturn( true );
    refused( 415, "NOT_JSON", admin.chooseServerRuns( "{\"allowed\":false}", "text/plain" ) );
    refused( 415, "NOT_JSON", admin.chooseServerRuns( "{\"allowed\":false}", null ) );
    for ( String body : new String[] { null, "", "{}", "{\"allowed\":\"false\"}", "{\"allowed\":0}", "{\"allowed\":false,\"x\":1}", "[]" } ) {
      refused( 400, "BAD_REQUEST", admin.chooseServerRuns( body, JSON_TYPE ) );
    }
    org.mockito.Mockito.verify( settings, org.mockito.Mockito.never() ).choose( org.mockito.ArgumentMatchers.anyBoolean(), any() );
  }

  @Test
  public void aChoiceThatCantBeSavedSaysSoAndIsntAudited() throws Exception {
    when( access.isAdministrator() ).thenReturn( true );
    when( settings.choose( true, "admin" ) ).thenThrow( new java.io.IOException( "disk full" ) );
    refused( 500, "NOT_SAVED", admin.chooseServerRuns( "{\"allowed\":true}", JSON_TYPE ) );
    assertTrue( changes.isEmpty() );
  }

  /** CWDI-369: what a run on a worker will probably take, as numbers, for anyone who may see the run. */
  @Test
  public void aRunCarriesItsEstimateButNotItsWorker() throws Exception {
    PipelineRun r = run( PipelineRunState.WAITING );
    when( runs.get( "r 1" ) ).thenReturn( Optional.of( new PipelineRun( r.id(), r.kind(), r.path(), r.name(), r.user(), r.origin(),
      r.originId(), r.state(), r.reasonCode(), r.reason(), r.errors(), r.exitStatus(), r.worker(), r.submitted(), r.started(),
      r.ended(), new org.pentaho.platform.api.pipelines.PipelineRunEstimate( 90_000L, 150_000L, 5, 30_000L, null, 1 ) ) ) );

    JsonNode run = body( resource.get( "r 1" ) );

    JsonNode e = run.get( "estimate" );
    assertEquals( 90_000, e.get( "usualMs" ).asLong() );
    assertEquals( 150_000, e.get( "slowMs" ).asLong() );
    assertEquals( 5, e.get( "basedOnRuns" ).asInt() );
    assertEquals( 30_000, e.get( "waitMinMs" ).asLong() );
    assertTrue( e.get( "waitMaxMs" ).isNull() ); // open: one run ahead has no history
    assertEquals( 1, e.get( "unknownAhead" ).asInt() );
    assertNull( run.get( "worker" ) );
  }

  @Test
  public void anEndedRunOrOneWithoutHistoryHasNoEstimate() throws Exception {
    assertNull( body( resource.get( "r 1" ) ).get( "estimate" ) );
    PipelineRun r = run( PipelineRunState.FINISHED );
    when( runs.get( "r 1" ) ).thenReturn( Optional.of( new PipelineRun( r.id(), r.kind(), r.path(), r.name(), r.user(), r.origin(),
      r.originId(), r.state(), null, null, 0, null, r.worker(), r.submitted(), r.submitted(), r.submitted(),
      new org.pentaho.platform.api.pipelines.PipelineRunEstimate( 90_000L, 150_000L, 5, null, null, 0 ) ) ) );
    assertNull( body( resource.get( "r 1" ) ).get( "estimate" ) );
  }
}
