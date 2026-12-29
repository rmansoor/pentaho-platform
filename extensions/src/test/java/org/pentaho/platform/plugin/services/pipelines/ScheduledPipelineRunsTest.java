/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package org.pentaho.platform.plugin.services.pipelines;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.pentaho.platform.action.ActionInvokeStatus;
import org.pentaho.platform.api.action.IAction;
import org.pentaho.platform.api.action.IActionInvokeStatus;
import org.pentaho.platform.api.action.IActionInvoker;
import org.pentaho.platform.api.engine.ISecurityHelper;
import org.pentaho.platform.api.pipelines.IPipelineRunService;
import org.pentaho.platform.api.pipelines.PipelineKind;
import org.pentaho.platform.api.pipelines.PipelineRun;
import org.pentaho.platform.api.pipelines.PipelineRunOrigin;
import org.pentaho.platform.api.pipelines.PipelineRunRefused;
import org.pentaho.platform.api.pipelines.PipelineRunRequest;
import org.pentaho.platform.api.pipelines.PipelineRunState;
import org.pentaho.platform.api.pipelines.PipelineRunSubmission;
import org.pentaho.platform.api.scheduler2.IBackgroundExecutionStreamProvider;
import org.pentaho.platform.api.scheduler2.IJob;
import org.pentaho.platform.api.scheduler2.IJobFilter;
import org.pentaho.platform.api.scheduler2.IScheduler;
import org.pentaho.platform.api.usersettings.IUserSettingService;
import org.pentaho.platform.api.usersettings.pojo.IUserSetting;
import org.pentaho.platform.engine.security.SecurityHelper;
import org.pentaho.platform.plugin.kettle.PdiAction;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** CWDI-326: scheduled transformations and jobs handed to the pipeline run service, and what is kept about them. */
public class ScheduledPipelineRunsTest {
  @org.junit.ClassRule
  public static final org.junit.rules.TemporaryFolder FOLDER = new org.junit.rules.TemporaryFolder();
  private final java.nio.file.Path kept = FOLDER.getRoot().toPath().resolve( java.util.UUID.randomUUID() + "/recipients.json" );

  private static final Instant FIRED = Instant.parse( "2026-12-20T11:00:00Z" );

  private final IActionInvoker delegate = mock( IActionInvoker.class );
  private final FakeRuns runs = new FakeRuns();
  private final Map<String, String> setting = new HashMap<>();
  private final List<String> audit = new ArrayList<>();
  private final List<String> emails = new ArrayList<>();
  private final List<String> sessions = new ArrayList<>();
  private final ScheduledRunRecords records = new ScheduledRunRecords(
    ( run, user, path, lineage, type, schedule, value, seconds ) -> audit.add( String.join( "|", run, user, path, lineage, type, schedule, value, seconds + "s" ) ),
    new ScheduleRunNotes( this::userSettings ), ( schedule, cause ) -> emails.add( new java.util.TreeMap<>( schedule ) + " " + cause.getMessage() ), recipients() );
  private final List<IJob> schedules = new ArrayList<>();
  private boolean mail = true;
  private final ScheduledRunEndListener listener = new ScheduledRunEndListener( records );
  private boolean on = true;
  private boolean overlapping;
  private IPipelineRunService service = runs;
  private final PipelineActionInvoker invoker = new PipelineActionInvoker( delegate, new PipelineRunSettings() {
    @Override
    public boolean useRunService() {
      return on;
    }

    @Override
    public boolean overlappingScheduleRuns() {
      return overlapping;
    }
  }, () -> service, records );

  /** As the service promises: the check for an unfinished run and the queueing are one step. */
  private static final class FakeRuns implements IPipelineRunService {
    final List<PipelineRunRequest> requests = new ArrayList<>();
    final List<PipelineRun> all = new ArrayList<>();
    final Map<String, String> requestIds = new HashMap<>();
    PipelineRunRefused refusal;

    @Override
    public PipelineRunSubmission submit( PipelineRunRequest r ) throws PipelineRunRefused {
      requests.add( r );
      if ( refusal != null ) {
        throw refusal;
      }
      for ( int i = 0; r.requestId() != null && i < requests.size() - 1; i++ ) {
        if ( r.requestId().equals( requests.get( i ).requestId() ) ) {
          String first = requests.get( i ).requestId();
          PipelineRun same = all.stream().filter( run -> first.equals( requestIds.get( run.id() ) ) ).findFirst().orElseThrow();
          return new PipelineRunSubmission( same, PipelineRunSubmission.Outcome.REPEATED );
        }
      }
      if ( r.skipIfUnfinished() ) {
        for ( PipelineRun run : all ) {
          if ( r.originId().equals( run.originId() ) && !run.state().hasEnded() ) {
            return new PipelineRunSubmission( run, PipelineRunSubmission.Outcome.SKIPPED );
          }
        }
      }
      PipelineRun run = run( "r" + ( all.size() + 1 ), r.originId(), PipelineRunState.WAITING );
      all.add( run );
      requestIds.put( run.id(), r.requestId() );
      return new PipelineRunSubmission( run, PipelineRunSubmission.Outcome.QUEUED );
    }

    PipelineRun end( int i, PipelineRunState state ) {
      all.set( i, run( all.get( i ).id(), all.get( i ).originId(), state ) );
      return all.get( i );
    }

    private static PipelineRun run( String id, String originId, PipelineRunState state ) {
      boolean ran = state.hasEnded() && state != PipelineRunState.EXPIRED;
      return new PipelineRun( id, PipelineKind.TRANSFORMATION, "/public/etl/Load.ktr", "Load", "suzy", PipelineRunOrigin.SCHEDULE, originId,
        state, null, state == PipelineRunState.FAILED ? "Step \"Write\" ended with an error" : null, 0, null, null, FIRED,
        ran ? FIRED.plusSeconds( 5 ) : null, ran ? FIRED.plusSeconds( 17 ) : null );
    }

    @Override
    public java.util.Optional<PipelineRun> get( String id ) {
      throw new UnsupportedOperationException();
    }

    @Override
    public java.util.Optional<PipelineRun> await( String id, java.time.Duration atMost ) {
      throw new AssertionError( "a schedule never waits: its thread must be free" );
    }

    @Override
    public List<PipelineRun> unfinished( PipelineRunOrigin origin, String id ) {
      throw new AssertionError( "skipping is decided in submit" );
    }

    @Override
    public boolean control( String id, org.pentaho.platform.api.pipelines.PipelineRunControl control ) {
      throw new UnsupportedOperationException();
    }

    @Override
    public List<String> log( String id, int last ) {
      throw new UnsupportedOperationException();
    }

    @Override
    public org.pentaho.platform.api.pipelines.PipelineRunsStatus status() {
      throw new UnsupportedOperationException();
    }
  }

  @Before
  public void setUp() throws Exception {
    ISecurityHelper security = mock( ISecurityHelper.class );
    when( security.runAsUser( anyString(), org.mockito.ArgumentMatchers.<Callable<Object>>any() ) ).thenAnswer( i -> {
      sessions.add( i.getArgument( 0 ) );
      return ( (Callable<?>) i.getArgument( 1 ) ).call();
    } );
    SecurityHelper.setMockInstance( security );
  }

  /** On the same file each time, as after a restart of the server. */
  private ScheduledRunRecipients recipients() {
    return new ScheduledRunRecipients( () -> kept, () -> mail, () -> {
      IScheduler scheduler = mock( IScheduler.class );
      try {
        when( scheduler.getJobs( any() ) ).thenAnswer( i -> schedules.stream().filter( ( (IJobFilter) i.getArgument( 0 ) )::accept ).toList() );
      } catch ( Exception e ) {
        throw new AssertionError( e );
      }
      return scheduler;
    } );
  }

  private static IJob existing( String lineage, String to ) {
    IJob job = mock( IJob.class );
    Map<String, Object> params = new HashMap<>( Map.of( "lineage-id", lineage ) );
    if ( to != null ) {
      params.put( "_SCH_EMAIL_TO", to );
    }
    when( job.getJobParams() ).thenReturn( params );
    return job;
  }

  @After
  public void tearDown() {
    SecurityHelper.setMockInstance( null );
  }

  private IUserSettingService userSettings() {
    IUserSettingService s = mock( IUserSettingService.class );
    when( s.getUserSettings() ).thenAnswer( i -> setting.entrySet().stream().map( e -> {
      IUserSetting one = mock( IUserSetting.class );
      when( one.getSettingName() ).thenReturn( e.getKey() );
      when( one.getSettingValue() ).thenReturn( e.getValue() );
      return one;
    } ).toList() );
    org.mockito.Mockito.doAnswer( i -> setting.put( i.getArgument( 0 ), i.getArgument( 1 ) ) ).when( s ).setUserSetting( anyString(), anyString() );
    return s;
  }

  /** As the scheduler hands them over: the plugin's folder has no slash in front. */
  private static Map<String, Object> schedule() {
    Map<String, Object> params = new HashMap<>();
    params.put( "directory", "public/etl" );
    params.put( "transformation", "Load" );
    params.put( "jobName", "Nightly load" );
    params.put( "lineage-id", "L1" );
    params.put( "ActionAdapterQuartzJob-ActionUser", "suzy" );
    params.put( "ActionAdapterQuartzJob-StreamProvider", "the provider" );
    return params;
  }

  private String note() {
    return setting.getOrDefault( ScheduleRunNotes.SETTING, "" ).replaceAll( "\"at\":\"[^\"]+\"", "\"at\":\"T\"" );
  }

  private IActionInvokeStatus fire() throws Exception {
    return invoker.invokeAction( new PdiAction(), "suzy", schedule() );
  }

  // --- off, or not a pipeline: exactly as before ---

  private void passesThrough( IAction action ) throws Exception {
    Map<String, Object> params = schedule();
    Map<String, Object> before = new HashMap<>( params );
    ActionInvokeStatus status = new ActionInvokeStatus();
    when( delegate.invokeAction( action, "suzy", params ) ).thenReturn( status );
    assertSame( status, invoker.invokeAction( action, "suzy", params ) );
    IllegalStateException boom = new IllegalStateException( "boom" );
    when( delegate.invokeAction( action, "suzy", params ) ).thenThrow( boom );
    try {
      invoker.invokeAction( action, "suzy", params );
      fail();
    } catch ( IllegalStateException e ) {
      assertSame( boom, e );
    }
    assertEquals( "the parameters aren't touched", before, params );
    assertTrue( runs.requests.isEmpty() && audit.isEmpty() && emails.isEmpty() && setting.isEmpty() && sessions.isEmpty() );
  }

  @Test
  public void whileItIsOffAPipelineRunsInTheServerAsBefore() throws Exception {
    on = false;
    passesThrough( new PdiAction() );
  }

  /** CWBA-1194: once the action returns, or fails, its run leaves the server's Carte maps; a run handed over never was. */
  @Test
  public void aRunInTheServerIsReleasedWhenTheActionReturns() throws Exception {
    List<IAction> released = new ArrayList<>();
    PipelineActionInvoker releasing = new PipelineActionInvoker( delegate, new PipelineRunSettings() {
      @Override
      public boolean useRunService() {
        return on;
      }
    }, () -> service, records, released::add );
    on = false;
    PdiAction ok = new PdiAction();
    when( delegate.invokeAction( eq( ok ), eq( "suzy" ), any() ) ).thenAnswer( a -> {
      assertTrue( "not before the run is over", released.isEmpty() );
      return new ActionInvokeStatus();
    } );
    releasing.invokeAction( ok, "suzy", schedule() );
    assertEquals( List.of( ok ), released );

    PdiAction failing = new PdiAction();
    when( delegate.invokeAction( eq( failing ), eq( "suzy" ), any() ) ).thenThrow( new IllegalStateException( "boom" ) );
    try {
      releasing.invokeAction( failing, "suzy", schedule() );
      fail();
    } catch ( IllegalStateException expected ) {
      // passed on as before
    }
    assertEquals( List.of( ok, failing ), released );

    on = true;
    releasing.invokeAction( new PdiAction(), "suzy", schedule() );
    assertEquals( "handed to the run service: nothing ran here", 2, released.size() );
  }

  /** CWDI-347: the file uses all three and the author set none, as the scheduler plugin stores it. */
  private static Map<String, Object> usingTheScheduleValues() {
    Map<String, Object> params = schedule();
    params.put( "variables", new HashMap<>( Map.of( "scheduledFireTime", "", "jobName", "", "REGION", "EMEA" ) ) );
    params.put( ScheduledPipeline.DUE_TIME, "1797937200000" );
    return params;
  }

  private static String due() {
    return java.time.format.DateTimeFormatter.ISO_OFFSET_DATE_TIME.format(
      Instant.ofEpochMilli( 1797937200000L ).atZone( java.time.ZoneId.systemDefault() ) );
  }

  @Test
  @SuppressWarnings( "unchecked" )
  public void inTheServerThePdiActionGetsACopyWithOnlyTheEmptyScheduleValuesFilledIn() throws Exception {
    on = false;
    Map<String, Object> params = usingTheScheduleValues();
    Map<String, Object> before = new HashMap<>( params );
    org.mockito.ArgumentCaptor<Map<String, Object>> handed = org.mockito.ArgumentCaptor.forClass( Map.class );
    ActionInvokeStatus status = new ActionInvokeStatus();
    PdiAction action = new PdiAction();
    when( delegate.invokeAction( eq( action ), eq( "suzy" ), handed.capture() ) ).thenReturn( status );
    assertSame( status, invoker.invokeAction( action, "suzy", params ) );
    Map<String, Object> got = handed.getValue();
    Map<String, Object> vars = (Map<String, Object>) got.get( "variables" );
    assertEquals( due(), vars.get( "scheduledFireTime" ) );
    assertEquals( "Nightly load", vars.get( "jobName" ) );
    assertEquals( "EMEA", vars.get( "REGION" ) );
    assertEquals( "a value the schedule had nowhere is also the action's own parameter", due(), got.get( "scheduledFireTime" ) );
    assertEquals( "Nightly load", got.get( "jobName" ) );
    Map<String, Object> rest = new HashMap<>( got );
    Map<String, Object> restBefore = new HashMap<>( before );
    for ( String offered : List.of( "variables", "scheduledFireTime", "jobName", "jcrOutputPath" ) ) {
      rest.remove( offered );
      restBefore.remove( offered );
    }
    assertEquals( "every other argument is the same", restBefore, rest );
    assertEquals( "the schedule's own parameters aren't touched", before, params );
  }

  @Test
  public void onAWorkerThePipelineGetsTheScheduleValuesAndTheAuthorsWin() throws Exception {
    invoker.invokeAction( new PdiAction(), "suzy", usingTheScheduleValues() );
    Map<String, String> v = runs.requests.get( 0 ).variables();
    assertEquals( due(), v.get( "scheduledFireTime" ) );
    assertEquals( "Nightly load", v.get( "jobName" ) );
    assertEquals( "EMEA", v.get( "REGION" ) );

    Map<String, Object> mine = usingTheScheduleValues();
    @SuppressWarnings( "unchecked" ) Map<String, Object> vars = (Map<String, Object>) mine.get( "variables" );
    vars.put( "jobName", "Mine" );
    mine.put( ScheduledPipeline.DUE_TIME, "1797940800000" );
    invoker.invokeAction( new PdiAction(), "suzy", mine );
    assertEquals( "the author's value wins over the scheduler's own jobName", "Mine", runs.requests.get( 1 ).variables().get( "jobName" ) );
  }

  @Test
  public void whileRunsInTheServerAreAllowedEachScheduledOneIsRecordedForItsOwner() throws Exception {
    on = false;
    org.pentaho.platform.api.pipelines.IPipelineServerRuns serverRuns = mock( org.pentaho.platform.api.pipelines.IPipelineServerRuns.class );
    org.pentaho.platform.api.engine.IPentahoObjectRegistration registration = org.pentaho.platform.engine.core.system.PentahoSystem
      .registerObject( serverRuns, org.pentaho.platform.api.pipelines.IPipelineServerRuns.class );
    try {
      Map<String, Object> params = schedule();
      when( delegate.invokeAction( any(), eq( "suzy" ), eq( params ) ) ).thenReturn( new ActionInvokeStatus() );
      invoker.invokeAction( new PdiAction(), "suzy", params );
      verify( serverRuns ).record( "schedule", ScheduledPipeline.of( params ).path() );
      assertEquals( "recorded as the schedule's owner", List.of( "suzy" ), sessions );
      assertTrue( runs.requests.isEmpty() );
    } finally {
      registration.remove();
    }
  }

  @Test
  public void otherActionsRunAsBeforeAlsoWhileItIsOn() throws Exception {
    passesThrough( mock( IAction.class ) );
    when( delegate.isSupportedAction( any() ) ).thenReturn( true );
    assertTrue( invoker.isSupportedAction( mock( IAction.class ) ) );
  }

  // --- handing over ---

  @Test
  public void aPipelineIsQueuedAsItsOwnerAndTheThreadIsFree() throws Exception {
    IActionInvokeStatus status = fire();
    assertTrue( status.isExecutionSuccessful() );
    assertNull( status.getThrowable() );
    assertFalse( status.requiresUpdate() );
    assertEquals( "the provider", status.getStreamProvider() );
    verifyNoInteractions( delegate );
    assertEquals( List.of( "suzy" ), sessions );
    PipelineRunRequest r = runs.requests.get( 0 );
    assertEquals( "/public/etl/Load.ktr", r.path() );
    assertEquals( PipelineRunOrigin.SCHEDULE, r.origin() );
    assertEquals( "L1", r.originId() );
    assertEquals( "Nightly load", r.originName() );
    assertTrue( r.skipIfUnfinished() );
    assertEquals( ScheduledRunEndListener.ID, r.endListener() );
    assertTrue( "nothing is recorded before the run ends", audit.isEmpty() && setting.isEmpty() );
  }

  @Test
  public void theSameDueTimeRunAgainGivesTheFirstRunAndNoSecond() throws Exception {
    // CWBA-607: the scheduler runs a due time again on another server after the first one died
    Map<String, Object> params = schedule();
    params.put( ScheduledPipeline.DUE_TIME, "1797937200000" );
    params.put( "_SCH_EMAIL_TO", "ann@example.com" );
    assertTrue( invoker.invokeAction( new PdiAction(), "suzy", new HashMap<>( params ) ).isExecutionSuccessful() );
    assertTrue( invoker.invokeAction( new PdiAction(), "suzy", new HashMap<>( params ) ).isExecutionSuccessful() );

    assertEquals( 1, runs.all.size() );
    assertEquals( "schedule:L1@1797937200000", runs.requests.get( 0 ).requestId() );
    assertEquals( runs.requests.get( 0 ).requestId(), runs.requests.get( 1 ).requestId() );
    assertTrue( "not a skip: no note", setting.isEmpty() && audit.isEmpty() );
    String kept = java.nio.file.Files.readString( kept() );
    assertEquals( "only the first run's recipients are kept", 1, kept.split( "ann@example.com", -1 ).length - 1 );

    params.put( ScheduledPipeline.DUE_TIME, "1797940800000" );
    invoker.invokeAction( new PdiAction(), "suzy", new HashMap<>( params ) );
    assertEquals( "schedule:L1@1797940800000", runs.requests.get( 2 ).requestId() );
  }

  @Test
  public void withoutADueTimeOrALineageThereIsNoRequestId() {
    assertNull( ScheduledPipeline.of( schedule() ).request( false, null ).requestId() );
    Map<String, Object> params = schedule();
    params.put( ScheduledPipeline.DUE_TIME, "1797937200000" );
    params.remove( "lineage-id" );
    assertNull( ScheduledPipeline.of( params ).request( false, null ).requestId() );
    params.put( "lineage-id", "L1" );
    params.put( ScheduledPipeline.DUE_TIME, "soon" );
    assertNull( ScheduledPipeline.of( params ).request( false, null ).requestId() );
    params.put( ScheduledPipeline.DUE_TIME, 1797937200000L );
    assertEquals( "schedule:L1@1797937200000", ScheduledPipeline.of( params ).request( false, null ).requestId() );
    assertFalse( "never a variable", ScheduledPipeline.of( params ).request( false, null ).variables()
      .containsKey( ScheduledPipeline.DUE_TIME ) );
  }

  private java.nio.file.Path kept() {
    return kept;
  }

  @Test
  public void itGetsTheOptionsParametersAndVariablesTheActionWouldUse() {
    Map<String, Object> params = schedule();
    params.remove( "transformation" );
    params.put( "job", "Load.v2" );
    Map<String, String> parameters = new HashMap<>( Map.of( "REGION", "EMEA" ) );
    parameters.put( "EMPTY", null );
    params.put( "parameters", parameters );
    params.put( "variables", new HashMap<>( Map.of( "DIR", "/data", "KEPT", "yes" ) ) );
    params.put( "DIR", "/other" );
    params.put( "KEPT", "" );
    params.put( "LIMIT", 5 );
    params.put( "arguments", new String[] { "a", "b" } );
    params.put( "logLevel", "Detailed" );
    params.put( "runSafeMode", "true" );
    params.put( "gatheringMetrics", "true" );
    params.put( "startCopyName", "Second" );
    PipelineRunRequest r = ScheduledPipeline.of( params ).request( false, null );
    assertEquals( "/public/etl/Load.v2.kjb", r.path() );
    assertEquals( Map.of( "REGION", "EMEA" ), r.parameters() );
    assertEquals( "/other", r.variables().get( "DIR" ) );
    assertEquals( "an empty value replaces nothing", "yes", r.variables().get( "KEPT" ) );
    assertEquals( "every other parameter is a variable, as in the action", "5", r.variables().get( "LIMIT" ) );
    assertFalse( r.variables().keySet().stream().anyMatch( k -> k.startsWith( "ActionAdapterQuartzJob" ) || "logLevel".equals( k ) ) );
    assertEquals( List.of( "a", "b" ), r.arguments() );
    assertEquals( "Detailed", r.logLevel() );
    assertTrue( r.safeMode() && r.gatherMetrics() );
    assertEquals( "Second", r.startEntry() );
    assertFalse( "no values are stored for the listener", r.endContext().toString().contains( "EMEA" ) );
  }

  @Test
  public void withoutAServiceOrWhenRefusedTheRunFailsAndNeverRunsInTheServer() throws Exception {
    service = null;
    IActionInvokeStatus status = fire();
    assertFalse( status.isExecutionSuccessful() );
    assertEquals( PipelineRunRefused.Kind.NOT_CONFIGURED, ( (PipelineRunRefused) status.getThrowable() ).getKind() );

    service = runs;
    for ( PipelineRunRefused.Kind kind : PipelineRunRefused.Kind.values() ) {
      setting.clear();
      audit.clear();
      emails.clear();
      runs.refusal = new PipelineRunRefused( kind, "why" );
      status = fire();
      assertFalse( status.isExecutionSuccessful() );
      assertSame( "the scheduler gets the reason", runs.refusal, status.getThrowable() );
      assertEquals( "{\"L1\":{\"kind\":\"run-failed\",\"reason\":\"" + kind + "\",\"at\":\"T\"}}", note() );
      assertEquals( List.of( "|suzy|/public/etl/Load.ktr|L1|instance_failed|Nightly load|" + kind + "|0.0s" ), audit );
      assertEquals( 1, emails.size() );
      assertTrue( emails.get( 0 ), emails.get( 0 ).startsWith( "{jobName=Nightly load} The run wasn't started" ) );
      assertFalse( "only words of the platform", emails.get( 0 ).contains( "why" ) );
    }
    verify( delegate, never() ).invokeAction( any(), any(), any() );
  }

  @Test
  public void aScheduleThatNamesNoFileInTheRepositoryFailsWithThatReason() throws Exception {
    for ( String directory : new String[] { null, "pvfs://shared/etl" } ) {
      Map<String, Object> params = schedule();
      params.put( "directory", directory );
      IActionInvokeStatus status = invoker.invokeAction( new PdiAction(), "suzy", params );
      assertEquals( PipelineRunRefused.Kind.INVALID, ( (PipelineRunRefused) status.getThrowable() ).getKind() );
    }
    assertTrue( runs.requests.isEmpty() );
  }

  // --- the next due time while a run hasn't ended ---

  @Test
  public void aFireIsSkippedWhileTheEarlierRunHasntEndedAndTheScheduleGoesOn() throws Exception {
    for ( PipelineRunState state : PipelineRunState.values() ) {
      if ( state.hasEnded() ) {
        continue;
      }
      runs.all.clear();
      setting.clear();
      audit.clear();
      fire();
      runs.end( 0, state );
      assertTrue( "a skipped run isn't a failed one", fire().isExecutionSuccessful() );
      assertEquals( 1, runs.all.size() );
      assertEquals( "{\"L1\":{\"kind\":\"run-skipped\",\"at\":\"T\",\"run\":\"r1\"}}", note() );
      assertEquals( List.of( "r1|suzy|/public/etl/Load.ktr|L1|cancelled|Nightly load|SKIPPED: run r1 hasn't ended|0.0s" ), audit );
    }
    assertTrue( emails.isEmpty() );
  }

  @Test
  public void onceTheEarlierRunEndedAlsoAsExpiredTheNextDueTimeRunsAgain() throws Exception {
    for ( PipelineRunState state : PipelineRunState.values() ) {
      if ( state.hasEnded() ) {
        runs.all.clear();
        fire();
        runs.end( 0, state );
        fire();
        assertEquals( state + ": the next run is queued", 2, runs.all.size() );
      }
    }
  }

  @Test
  public void overlappingRunsCanBeAllowed() throws Exception {
    overlapping = true;
    fire();
    fire();
    assertEquals( 2, runs.all.size() );
  }

  // --- how a run ended ---

  private PipelineRun endsAs( PipelineRunState state ) throws Exception {
    runs.all.clear();
    fire();
    PipelineRun run = runs.end( 0, state );
    listener.runEnded( run, runs.requests.get( runs.requests.size() - 1 ).endContext() );
    return run;
  }

  @Test
  public void aRunThatEndsWellIsRecordedAndTakesTheNoteAway() throws Exception {
    setting.put( ScheduleRunNotes.SETTING, "{\"L1\":{\"kind\":\"run-failed\",\"reason\":\"LOST\"},\"L2\":{\"kind\":\"run-failed\"}}" );
    endsAs( PipelineRunState.FINISHED );
    assertEquals( List.of( "r1|suzy|/public/etl/Load.ktr|L1|instance_end|Nightly load|FINISHED|12.0s" ), audit );
    assertEquals( "{\"L2\":{\"kind\":\"run-failed\"}}", note() );
    assertTrue( emails.isEmpty() );
  }

  @Test
  public void aRunThatDoesntEndWellLeavesANoteWithoutAnyText() throws Exception {
    for ( PipelineRunState state : List.of( PipelineRunState.FAILED, PipelineRunState.STOPPED, PipelineRunState.LOST, PipelineRunState.EXPIRED ) ) {
      ScheduledRunEndListener fresh = new ScheduledRunEndListener( records );
      setting.clear();
      audit.clear();
      emails.clear();
      runs.all.clear();
      Map<String, Object> params = schedule();
      params.put( "_SCH_EMAIL_TO", "ops@example.com" );
      params.put( "_SCH_EMAIL_MESSAGE", "not needed" );
      invoker.invokeAction( new PdiAction(), "suzy", params );
      fresh.runEnded( runs.end( 0, state ), runs.requests.get( runs.requests.size() - 1 ).endContext() );
      assertEquals( "{\"L1\":{\"kind\":\"run-failed\",\"reason\":\"" + state + "\",\"at\":\"T\",\"run\":\"r1\"}}", note() );
      assertEquals( "r1|suzy|/public/etl/Load.ktr|L1|instance_failed|Nightly load|" + state + "|" + ( state == PipelineRunState.EXPIRED ? "0.0s" : "12.0s" ), audit.get( 0 ) );
      assertEquals( 1, emails.size() );
      assertTrue( emails.get( 0 ), emails.get( 0 ).startsWith( "{_SCH_EMAIL_TO=ops@example.com, jobName=Nightly load} The run w" )
        || state == PipelineRunState.FAILED && emails.get( 0 ).endsWith( "} The run ended with errors. Run id: r1" ) );
      assertTrue( emails.get( 0 ).endsWith( " Run id: r1" ) );
      assertFalse( "no text from the pipeline", emails.get( 0 ).contains( "Write" ) );
      assertFalse( "deleted once the end is recorded", java.nio.file.Files.exists( kept ) );
    }
  }

  @Test
  public void aSkippedNoteStaysWhenTheRunItWaitedForEndsWell() throws Exception {
    fire();
    Map<String, String> context = runs.requests.get( 0 ).endContext();
    fire(); // skipped
    listener.runEnded( runs.end( 0, PipelineRunState.FINISHED ), context );
    assertTrue( note(), note().contains( "run-skipped" ) );
    fire();
    listener.runEnded( runs.end( 1, PipelineRunState.FINISHED ), context );
    assertEquals( "{}", note() );
  }

  @Test
  public void aNoteOfTheStudioPluginsStays() throws Exception {
    setting.put( ScheduleRunNotes.SETTING, "{\"L1\":{\"kind\":\"rows-may-differ\"}}" );
    endsAs( PipelineRunState.FINISHED );
    assertEquals( "{\"L1\":{\"kind\":\"rows-may-differ\"}}", note() );
  }

  @Test
  public void aSecondCallForTheSameRunRecordsNothing() throws Exception {
    PipelineRun run = endsAs( PipelineRunState.FAILED );
    listener.runEnded( run, runs.requests.get( 0 ).endContext() );
    assertEquals( 1, audit.size() );
    assertEquals( 1, emails.size() );
  }

  @Test
  public void onlyTheLastRunIdsAreRemembered() {
    Map<String, String> context = Map.of( ScheduledRunEndListener.SCHEDULE, "s" );
    for ( int i = 0; i <= ScheduledRunEndListener.REMEMBERED; i++ ) {
      listener.runEnded( FakeRuns.run( "x" + i, null, PipelineRunState.FINISHED ), context );
    }
    audit.clear();
    listener.runEnded( FakeRuns.run( "x" + ScheduledRunEndListener.REMEMBERED, null, PipelineRunState.FINISHED ), context );
    assertEquals( "a recent one is known", 0, audit.size() );
    listener.runEnded( FakeRuns.run( "x0", null, PipelineRunState.FINISHED ), context );
    assertEquals( "the oldest was forgotten", 1, audit.size() );
  }

  @Test
  public void aCallThatFailedIsDoneAgain() throws Exception {
    ISecurityHelper broken = mock( ISecurityHelper.class );
    when( broken.runAsUser( anyString(), org.mockito.ArgumentMatchers.<Callable<Object>>any() ) ).thenThrow( new IllegalStateException( "no such user now" ) );
    ISecurityHelper works = SecurityHelper.getInstance();
    PipelineRun run = FakeRuns.run( "r9", "L1", PipelineRunState.FINISHED );
    SecurityHelper.setMockInstance( broken );
    try {
      listener.runEnded( run, Map.of( ScheduledRunEndListener.LINEAGE, "L1", ScheduledRunEndListener.SCHEDULE, "s" ) );
      fail();
    } catch ( IllegalStateException e ) {
      assertTrue( audit.isEmpty() );
    }
    SecurityHelper.setMockInstance( works );
    listener.runEnded( run, Map.of( ScheduledRunEndListener.LINEAGE, "L1", ScheduledRunEndListener.SCHEDULE, "s" ) );
    assertEquals( 1, audit.size() );
  }

  @Test
  public void aNewListenerAfterARestartHasTheSameIdAndRecordsFromTheContextAlone() {
    ScheduledRunEndListener restarted = new ScheduledRunEndListener( records );
    assertEquals( "scheduled-pipeline-run", restarted.id() );
    restarted.runEnded( FakeRuns.run( "r5", "L1", PipelineRunState.LOST ),
      Map.of( ScheduledRunEndListener.LINEAGE, "L1", ScheduledRunEndListener.SCHEDULE, "Nightly load" ) );
    assertTrue( note(), note().contains( "\"LOST\"" ) );
  }

  @Test
  public void unlessSetRunsGoToWorkersAndDontOverlap() {
    // CWDI-327: nothing set means runs inside the server aren't allowed
    assertTrue( new PipelineRunSettings().useRunService() );
    assertFalse( new PipelineRunSettings().overlappingScheduleRuns() );
  }

  // --- who gets the email ---

  private Map<String, String> fireWithRecipients() throws Exception {
    Map<String, Object> params = schedule();
    params.put( "_SCH_EMAIL_TO", "ann@example.com" );
    params.put( "_SCH_EMAIL_CC", "bob@example.com" );
    invoker.invokeAction( new PdiAction(), "suzy", params );
    return runs.requests.get( runs.requests.size() - 1 ).endContext();
  }

  @Test
  public void theRunCarriesOnlyAReferenceAndTheAddressesSurviveARestart() throws Exception {
    Map<String, String> context = fireWithRecipients();
    assertFalse( context.toString(), context.toString().contains( "@" ) );
    assertTrue( java.nio.file.Files.readString( kept ).contains( "ann@example.com" ) );
    if ( kept.getFileSystem().supportedFileAttributeViews().contains( "posix" ) ) {
      assertEquals( "rw-------", java.nio.file.attribute.PosixFilePermissions.toString( java.nio.file.Files.getPosixFilePermissions( kept ) ) );
    }
    assertEquals( Map.of( "_SCH_EMAIL_TO", "ann@example.com", "_SCH_EMAIL_CC", "bob@example.com" ),
      recipients().now( context.get( ScheduledRunEndListener.RECIPIENTS ), "L1" ) );
    listener.runEnded( runs.end( 0, PipelineRunState.FAILED ), context );
    assertFalse( "no address in the audit", audit.toString().contains( "@" ) );
  }

  @Test
  public void aScheduleThatIsStillThereSaysWhoItIsNow() throws Exception {
    schedules.add( existing( "L2", "other@example.com" ) );
    schedules.add( existing( "L1", "carl@example.com" ) );
    listener.runEnded( end( fireWithRecipients() ), runs.requests.get( 0 ).endContext() );
    assertTrue( emails.get( 0 ), emails.get( 0 ).contains( "{_SCH_EMAIL_TO=carl@example.com, jobName" ) );

    emails.clear();
    schedules.clear();
    schedules.add( existing( "L1", null ) ); // everybody was taken off it
    Map<String, String> context = fireWithRecipients();
    listener.runEnded( runs.end( 1, PipelineRunState.LOST ), context );
    assertTrue( emails.get( 0 ), emails.get( 0 ).startsWith( "{jobName=Nightly load}" ) );
  }

  private PipelineRun end( Map<String, String> context ) {
    return runs.end( 0, PipelineRunState.FAILED );
  }

  @Test
  public void withoutAnEntryTheAdministratorsStillGetTheEmail() throws Exception {
    Map<String, String> context = fireWithRecipients();
    java.nio.file.Files.delete( kept );
    listener.runEnded( runs.end( 0, PipelineRunState.FAILED ), context );
    assertTrue( emails.get( 0 ), emails.get( 0 ).startsWith( "{jobName=Nightly load}" ) );
  }

  @Test
  public void nothingIsKeptWhenNoRunIsQueuedOrNoEmailsAreSentOrItEndedWell() throws Exception {
    fireWithRecipients();
    String first = java.nio.file.Files.readString( kept );
    fireWithRecipients(); // skipped
    assertEquals( first, java.nio.file.Files.readString( kept ) );
    listener.runEnded( runs.end( 0, PipelineRunState.FINISHED ), runs.requests.get( 0 ).endContext() );
    assertFalse( java.nio.file.Files.exists( kept ) );
    runs.refusal = new PipelineRunRefused( PipelineRunRefused.Kind.TOO_MANY, "why" );
    fireWithRecipients();
    assertFalse( java.nio.file.Files.exists( kept ) );
    runs.refusal = null;
    mail = false;
    assertFalse( fireWithRecipients().containsKey( ScheduledRunEndListener.RECIPIENTS ) );
    assertFalse( java.nio.file.Files.exists( kept ) );
  }

  @Test
  public void switchingFailureEmailsOffDeletesWhatWasKept() throws Exception {
    fireWithRecipients();
    assertTrue( java.nio.file.Files.exists( kept ) );
    mail = false;
    listener.start(); // the setting is read again when the server starts
    assertFalse( java.nio.file.Files.exists( kept ) );

    mail = true;
    overlapping = true;
    fireWithRecipients();
    mail = false;
    fireWithRecipients(); // or at the next run, when the settings were refreshed without a restart
    assertFalse( java.nio.file.Files.exists( kept ) );
  }

  @Test
  public void entriesAreDeletedAfterThirtyDays() throws Exception {
    java.nio.file.Files.createDirectories( kept.getParent() );
    java.nio.file.Files.writeString( kept, "{\"old\":{\"at\":\"" + Instant.now().minus( ScheduledRunRecipients.KEPT ).minusSeconds( 60 )
      + "\",\"_SCH_EMAIL_TO\":\"x@example.com\"},\"new\":{\"at\":\"" + Instant.now().minusSeconds( 60 ) + "\",\"_SCH_EMAIL_TO\":\"y@example.com\"}}" );
    listener.start();
    String left = java.nio.file.Files.readString( kept );
    assertTrue( left, left.contains( "y@example.com" ) && !left.contains( "x@example.com" ) );
  }

  @Test
  public void whenTheRecipientsCantBeKeptTheRunIsStillQueued() throws Exception {
    java.nio.file.Files.writeString( kept.getParent(), "a file where the folder should be" );
    fireWithRecipients();
    assertEquals( 1, runs.all.size() );
  }

  // --- only the author's own parameters ---

  @Test
  public void aScheduleWithEveryOptionSetHandsOverOnlyTheAuthorsParameters() {
    Map<String, Object> params = schedule();
    for ( String name : ScheduledPipeline.NOT_THE_AUTHORS ) {
      params.putIfAbsent( name, "platform" );
    }
    for ( String name : List.of( "ActionClass", "ActionId", "ActionUser", "Restart", "StreamProvider", "StreamProvider-InputFile" ) ) {
      params.put( "ActionAdapterQuartzJob-" + name, "platform" );
    }
    for ( String name : List.of( "logLevel", "clearLog", "runSafeMode", "gatheringMetrics", "runClustered", "expandingRemoteJob" ) ) {
      params.put( name, "true" );
    }
    params.put( "REGION", "EMEA" );
    params.put( "parameters", Map.of( "YEAR", "2026" ) );
    params.put( "variables", Map.of( "DIR", "/data", "startTime", "declared by the file" ) );
    // names the platform doesn't set on a schedule: these are the author's own
    params.put( "inputFile", "/in/a.csv" );
    params.put( "timezone", "UTC" );
    params.put( "scheduledFireTime", "author time" );
    PipelineRunRequest r = ScheduledPipeline.of( params ).request( false, null );
    assertEquals( Map.of( "YEAR", "2026" ), r.parameters() );
    assertEquals( Map.of( "REGION", "EMEA", "DIR", "/data", "startTime", "declared by the file",
      "inputFile", "/in/a.csv", "timezone", "UTC", "scheduledFireTime", "author time", "jobName", "Nightly load" ), r.variables() );
  }

  /** As measured on a server on 2026-12-20, with the same four files. */
  @Test
  public void theNameAndTheOutputFolderArriveAsTheyDoInTheServer() {
    IBackgroundExecutionStreamProvider output = mock( IBackgroundExecutionStreamProvider.class );
    when( output.getOutputPath() ).thenReturn( "/home/suzy/My output/Load.*" );
    // a file that asks for them in a script: the scheduler stored nothing for them
    Map<String, Object> params = schedule();
    params.put( "ActionAdapterQuartzJob-StreamProvider", output );
    assertEquals( Map.of( "jobName", "Nightly load", "jcrOutputPath", "/home/suzy/My output" ), ScheduledPipeline.of( params ).request( false, null ).variables() );

    // a file that uses them: the scheduler stored empty values, in both places
    for ( String name : List.of( "jobName", "jcrOutputPath", "scheduledFireTime", "REGION" ) ) {
      params.put( name, "" );
    }
    params.put( "variables", new HashMap<>( Map.of( "jobName", "", "jcrOutputPath", "", "scheduledFireTime", "", "REGION", "" ) ) );
    ScheduledPipeline pipeline = ScheduledPipeline.of( params );
    assertEquals( Map.of( "jobName", "", "jcrOutputPath", "", "scheduledFireTime", "", "REGION", "" ), pipeline.request( false, null ).variables() );
    assertEquals( "the log and the note need a name", "Load.ktr", pipeline.schedule() );

    // the author sets them
    for ( String name : List.of( "jobName", "jcrOutputPath", "scheduledFireTime", "REGION" ) ) {
      params.put( name, "author's" );
    }
    assertEquals( Map.of( "jobName", "author's", "jcrOutputPath", "author's", "scheduledFireTime", "author's", "REGION", "author's" ),
      ScheduledPipeline.of( params ).request( false, null ).variables() );
  }
}
