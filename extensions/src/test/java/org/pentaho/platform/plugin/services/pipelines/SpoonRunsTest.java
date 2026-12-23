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

package org.pentaho.platform.plugin.services.pipelines;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.Test;
import org.pentaho.di.www.SlaveServerJobStatus;
import org.pentaho.di.www.SlaveServerTransStatus;
import org.pentaho.di.www.WebResult;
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

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class SpoonRunsTest {

  static final String TRANS = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<transformation_configuration>"
    + "<transformation><info><name>Load</name><directory>/public/etl</directory></info>"
    + "<step><name>Gen</name><type>RowGenerator</type></step></transformation>"
    + "<transformation_execution_configuration>"
    + "<parameters><parameter><name>DAY</name><value>monday</value></parameter></parameters>"
    + "<variables><variable><name>Internal.Job.Filename.Directory</name><value>/home/spoon</value></variable>"
    + "<variable><name>REGION</name><value>east</value></variable></variables>"
    + "<arguments><argument><name>1</name><value>first</value></argument></arguments>"
    + "<log_level>Detailed</log_level><safe_mode>Y</safe_mode><gather_metrics>N</gather_metrics>"
    + "<repository><name>pentaho</name><login>suzy</login><password>Encrypted 2be98afc86aa7f2e4cb79ce10df90acde</password>"
    + "</repository></transformation_execution_configuration></transformation_configuration>";

  static final String JOB = "<job_configuration><job><name>Nightly</name><directory>/home/suzy</directory>"
    + "<entries/></job><job_execution_configuration><log_level>Basic</log_level>"
    + "<start_copy_name>Load files</start_copy_name></job_execution_configuration></job_configuration>";

  /** A run service that queues what it gets and lets the test move the runs on. */
  static class Service implements IPipelineRunService {
    final List<PipelineRunRequest> submitted = new ArrayList<>();
    final List<PipelineRunControl> controls = new ArrayList<>();
    final Map<String, PipelineRun> runs = new HashMap<>();
    PipelineRunRefused refusal;
    int logReads;

    @Override
    public PipelineRunSubmission submit( PipelineRunRequest request ) throws PipelineRunRefused {
      if ( refusal != null ) {
        throw refusal;
      }
      submitted.add( request );
      PipelineRun run = run( "r" + submitted.size(), "suzy", PipelineRunState.WAITING, 0, null );
      runs.put( run.id(), run );
      return new PipelineRunSubmission( run, PipelineRunSubmission.Outcome.QUEUED );
    }

    void move( String id, PipelineRunState state, long errors, String reason ) {
      runs.put( id, run( id, runs.get( id ).user(), state, errors, reason ) );
    }

    @Override
    public Optional<PipelineRun> get( String runId ) {
      return Optional.ofNullable( runs.get( runId ) );
    }

    @Override
    public Optional<PipelineRun> await( String runId, Duration atMost ) {
      return get( runId );
    }

    @Override
    public List<PipelineRun> unfinished( PipelineRunOrigin origin, String originId ) {
      return List.of();
    }

    @Override
    public boolean control( String runId, PipelineRunControl control ) {
      controls.add( control );
      return true;
    }

    @Override
    public List<String> log( String runId, int lastLines ) {
      logReads++;
      return List.of( "Load - started", "Load - day monday" );
    }

    @Override
    public PipelineRunsStatus status() {
      return null;
    }
  }

  static PipelineRun run( String id, String user, PipelineRunState state, long errors, String reason ) {
    return new PipelineRun( id, PipelineKind.TRANSFORMATION, "/public/etl/Load.ktr", "Load", user, PipelineRunOrigin.SPOON,
      null, state, null, reason, errors, null, "w1", Instant.EPOCH, null, null );
  }

  final Service service = new Service();
  final AtomicReference<String> user = new AtomicReference<>( "suzy" );
  final AtomicReference<Instant> now = new AtomicReference<>( Instant.parse( "2026-12-23T10:00:00Z" ) );
  final List<String> audited = new ArrayList<>();
  boolean on = true;

  SpoonRuns runs() {
    PipelineRunSettings settings = new PipelineRunSettings() {
      @Override
      public boolean useRunService() {
        return on;
      }
    };
    PipelineRunAccess access = new PipelineRunAccess( user::get, () -> false, ( r, reader ) -> audited.add( reader ) );
    Clock clock = new Clock() {
      @Override
      public ZoneOffset getZone() {
        return ZoneOffset.UTC;
      }

      @Override
      public Clock withZone( java.time.ZoneId zone ) {
        return this;
      }

      @Override
      public Instant instant() {
        return now.get();
      }
    };
    return new SpoonRuns( settings, () -> service, access, () -> access, user::get, clock );
  }

  static Optional<SpoonRuns.Answer> call( SpoonRuns runs, String path, String id, String body ) {
    Map<String, String> query = new HashMap<>();
    query.put( "xml", "Y" );
    if ( id != null ) {
      query.put( "id", id );
    }
    return runs.answer( path, query, () -> body );
  }

  static WebResult result( Optional<SpoonRuns.Answer> answer ) throws Exception {
    assertTrue( "answered here, not by Carte", answer.isPresent() );
    return WebResult.fromXMLString( answer.get().body() );
  }

  /** Sends, prepares and starts as Trans.sendToSlaveServer does, and gives the id Spoon got. */
  static String sendAndStart( SpoonRuns runs ) throws Exception {
    WebResult added = result( call( runs, "/addTrans/", null, TRANS ) );
    assertEquals( WebResult.STRING_OK, added.getResult() );
    String id = added.getId();
    assertEquals( WebResult.STRING_OK, result( call( runs, "/prepareExec/", id, null ) ).getResult() );
    assertEquals( WebResult.STRING_OK, result( call( runs, "/startExec/", id, null ) ).getResult() );
    return id;
  }

  @Test
  public void withTheSwitchOffCarteAnswersEverything() {
    on = false;
    SpoonRuns runs = runs();
    for ( String path : List.of( "/addTrans", "/startExec", "/transStatus", "/addExport", "/executeTrans", "/stopTrans" ) ) {
      assertFalse( path, call( runs, path, "x", TRANS ).isPresent() );
    }
    assertTrue( service.submitted.isEmpty() );
  }

  @Test
  public void aTransformationFromSpoonIsHandedOverWithItsSettings() throws Exception {
    SpoonRuns runs = runs();
    String id = sendAndStart( runs );

    assertEquals( 1, service.submitted.size() );
    PipelineRunRequest request = service.submitted.get( 0 );
    assertEquals( PipelineRunOrigin.SPOON, request.origin() );
    assertEquals( PipelineKind.TRANSFORMATION, request.kind() );
    assertEquals( "/public/etl/Load.ktr", request.path() );
    assertEquals( id, request.requestId() );
    assertEquals( Map.of( "DAY", "monday" ), request.parameters() );
    assertEquals( "Spoon's own Internal.* variables stay behind", Map.of( "REGION", "east" ), request.variables() );
    assertEquals( List.of( "first" ), request.arguments() );
    assertEquals( "Detailed", request.logLevel() );
    assertTrue( request.safeMode() );
    assertFalse( request.gatherMetrics() );
    assertTrue( request.content(), request.content().contains( "<transformation>" ) );
    assertTrue( request.content().contains( "RowGenerator" ) );
    assertFalse( "the repository login Spoon sent isn't passed on", request.content().contains( "Encrypted" ) );

    // A second start is the same run.
    assertEquals( WebResult.STRING_OK, result( call( runs, "/startTrans", id, null ) ).getResult() );
    assertEquals( 1, service.submitted.size() );
  }

  @Test
  public void spoonFollowsTheRunUntilItEndsAndGetsTheLogOnce() throws Exception {
    SpoonRuns runs = runs();
    String id = sendAndStart( runs );

    SlaveServerTransStatus waiting = SlaveServerTransStatus.fromXML( call( runs, "/transStatus/", id, null ).get().body() );
    assertTrue( "a queued run keeps Spoon waiting", waiting.isRunning() );
    assertEquals( 0, waiting.getResult().getNrErrors() );

    service.move( "r1", PipelineRunState.RUNNING, 0, null );
    assertTrue( SlaveServerTransStatus.fromXML( call( runs, "/transStatus/", id, null ).get().body() ).isRunning() );
    assertEquals( "no log, and no audited read, while it runs", 0, service.logReads );

    service.move( "r1", PipelineRunState.FINISHED, 0, null );
    SlaveServerTransStatus done = SlaveServerTransStatus.fromXML( call( runs, "/transStatus/", id, null ).get().body() );
    assertFalse( done.isRunning() );
    assertEquals( "Finished", done.getStatusDescription() );
    assertEquals( 0, done.getResult().getNrErrors() );
    assertEquals( "Load - started\nLoad - day monday", done.getLoggingString() );

    call( runs, "/transStatus/", id, null );
    assertEquals( "an ended run's log is read and audited once", 1, service.logReads );
    assertEquals( List.of( "suzy" ), audited );
  }

  @Test
  public void aFailedRunIsAnErrorForSpoon() throws Exception {
    SpoonRuns runs = runs();
    String id = sendAndStart( runs );
    service.move( "r1", PipelineRunState.LOST, 0, "Its worker went away." );
    SlaveServerTransStatus status = SlaveServerTransStatus.fromXML( call( runs, "/transStatus", id, null ).get().body() );
    assertFalse( status.isRunning() );
    assertEquals( "Finished (with errors)", status.getStatusDescription() );
    assertEquals( "Its worker went away.", status.getErrorDescription() );
    assertEquals( 1, status.getResult().getNrErrors() );
  }

  @Test
  public void stopStopsTheRun() throws Exception {
    SpoonRuns runs = runs();
    String id = sendAndStart( runs );
    service.move( "r1", PipelineRunState.RUNNING, 0, null );
    assertEquals( WebResult.STRING_OK, result( call( runs, "/stopTrans", id, null ) ).getResult() );
    assertEquals( List.of( PipelineRunControl.STOP ), service.controls );
  }

  @Test
  public void somebodyElseCantStartSeeOrStopIt() throws Exception {
    SpoonRuns runs = runs();
    String added = result( call( runs, "/addTrans", null, TRANS ) ).getId();
    user.set( "rita" );
    WebResult start = result( call( runs, "/startExec", added, null ) );
    assertEquals( WebResult.STRING_ERROR, start.getResult() );
    assertEquals( SpoonRuns.UNKNOWN, start.getMessage() );
    assertTrue( service.submitted.isEmpty() );

    user.set( "suzy" );
    result( call( runs, "/startExec", added, null ) );
    user.set( "rita" );
    assertEquals( "Carte isn't asked about it either", WebResult.STRING_ERROR,
      result( call( runs, "/transStatus", added, null ) ).getResult() );
    assertEquals( WebResult.STRING_ERROR, result( call( runs, "/stopTrans", added, null ) ).getResult() );
    assertTrue( service.controls.isEmpty() );
  }

  @Test
  public void aJobKeepsItsStartEntry() throws Exception {
    SpoonRuns runs = runs();
    String id = result( call( runs, "/addJob", null, JOB ) ).getId();
    assertEquals( WebResult.STRING_OK, result( call( runs, "/startJob", id, null ) ).getResult() );
    PipelineRunRequest request = service.submitted.get( 0 );
    assertEquals( PipelineKind.JOB, request.kind() );
    assertEquals( "/home/suzy/Nightly.kjb", request.path() );
    assertEquals( "Load files", request.startEntry() );
    assertEquals( "Basic", request.logLevel() );
    SlaveServerJobStatus status = SlaveServerJobStatus.fromXML( call( runs, "/jobStatus", id, null ).get().body() );
    assertEquals( "Initializing", status.getStatusDescription() );
    assertEquals( "Nightly", status.getJobName() );
  }

  @Test
  public void aRefusalReachesSpoonInWords() throws Exception {
    SpoonRuns runs = runs();
    service.refusal = new PipelineRunRefused( PipelineRunRefused.Kind.NOT_ALLOWED, "You may not run pipelines." );
    String id = result( call( runs, "/addTrans", null, TRANS ) ).getId();
    WebResult start = result( call( runs, "/startExec", id, null ) );
    assertEquals( WebResult.STRING_ERROR, start.getResult() );
    assertEquals( "You may not run pipelines.", start.getMessage() );
  }

  @Test
  public void whatWouldStillRunHereIsRefused() throws Exception {
    SpoonRuns runs = runs();
    assertEquals( SpoonRuns.EXPORT_REFUSED, result( call( runs, "/addExport/", null, "zip" ) ).getMessage() );
    assertEquals( SpoonRuns.EXPORT_REFUSED, result( call( runs, "/registerPackage", null, "zip" ) ).getMessage() );
    for ( String path : List.of( "/runTrans", "/runJob", "/executeTrans", "/executeJob" ) ) {
      assertEquals( path, SpoonRuns.DIRECT_REFUSED, result( call( runs, path, null, null ) ).getMessage() );
    }
    assertEquals( "a broken configuration is refused, not run", WebResult.STRING_ERROR,
      result( call( runs, "/addTrans", null, "<transformation/>" ) ).getResult() );
    assertTrue( service.submitted.isEmpty() );
  }

  @Test
  public void carteStillAnswersWhatIsntARun() {
    SpoonRuns runs = runs();
    assertFalse( call( runs, "/status", null, null ).isPresent() );
    assertFalse( "an id nobody sent here", call( runs, "/transStatus", "carte-own-id", null ).isPresent() );
    assertFalse( call( runs, "/getSlaves", null, null ).isPresent() );
  }

  @Test
  public void whatWasSentLongAgoIsntStarted() throws Exception {
    SpoonRuns runs = runs();
    String id = result( call( runs, "/addTrans", null, TRANS ) ).getId();
    now.set( now.get().plus( SpoonRuns.KEPT ).plusSeconds( 1 ) );
    assertEquals( WebResult.STRING_ERROR, result( call( runs, "/startExec", id, null ) ).getResult() );
    assertTrue( service.submitted.isEmpty() );
  }

  @Test
  public void withoutARunServiceTheStartIsRefused() throws Exception {
    SpoonRuns runs = new SpoonRuns( new PipelineRunSettings() {
      @Override
      public boolean useRunService() {
        return true;
      }
    }, () -> null, new PipelineRunAccess( user::get, () -> false, ( r, w ) -> { } ), () -> null, user::get,
      Clock.systemUTC() );
    String id = result( call( runs, "/addTrans", null, TRANS ) ).getId();
    assertEquals( SpoonRuns.NO_SERVICE, result( call( runs, "/startExec", id, null ) ).getMessage() );
  }

  @Test
  public void aStateForEveryRunState() {
    for ( PipelineRunState state : PipelineRunState.values() ) {
      String description = SpoonRuns.description( state );
      SlaveServerTransStatus status = new SlaveServerTransStatus( "t", "i", description );
      assertEquals( state.name(), !state.hasEnded() && state != PipelineRunState.PAUSED, status.isRunning() );
    }
  }

  @Test
  public void whileRunsStayInTheServerEachCarteStartIsRecorded() {
    List<String> recorded = new java.util.ArrayList<>();
    org.pentaho.platform.api.pipelines.IPipelineServerRuns serverRuns = new org.pentaho.platform.api.pipelines.IPipelineServerRuns() {
      @Override public boolean allowed() {
        return true;
      }

      @Override public boolean decided() {
        return true;
      }

      @Override public void record( String way, String path ) {
        recorded.add( way + " " + path );
      }
    };
    SpoonRuns runs = new SpoonRuns( new PipelineRunSettings() {
      @Override
      public boolean useRunService() {
        return false;
      }
    }, () -> null, new PipelineRunAccess( user::get, () -> true, ( r, w ) -> { } ), () -> null, user::get,
      Clock.systemUTC(), () -> serverRuns );
    assertTrue( runs.answer( "/addTrans", Map.of(), () -> TRANS ).isEmpty() );
    assertTrue( runs.answer( "/startExec/", Map.of( "name", "Rows", "id", "1" ), () -> null ).isEmpty() );
    assertTrue( runs.answer( "/executeTrans", Map.of( "trans", "/public/etl/load" ), () -> null ).isEmpty() );
    assertTrue( runs.answer( "/transStatus", Map.of( "name", "Rows" ), () -> null ).isEmpty() );
    assertEquals( List.of( "spoon Rows", "spoon /public/etl/load" ), recorded );

    // as the Carte filter calls it: only a start's parameters are read, so other calls keep their bodies
    recorded.clear();
    runs.recordServerRun( "/registerTrans/", () -> {
      throw new AssertionError( "the parameters of a call that starts nothing were read" );
    } );
    runs.recordServerRun( "/startExec/", () -> Map.of( "name", "Rows" ) );
    assertEquals( List.of( "spoon Rows" ), recorded );
  }
}
