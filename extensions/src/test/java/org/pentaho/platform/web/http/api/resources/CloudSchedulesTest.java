/*! ******************************************************************************
 *
 * Pentaho
 *
 * Copyright (C) 2024 - 2026 by Pentaho Canada Inc. : http://www.pentaho.com
 *
 * Use of this software is governed by the Business Source License included
 * in the LICENSE.TXT file.
 *
 * Change Date: 2030-06-15
 ******************************************************************************/

package org.pentaho.platform.web.http.api.resources;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.ws.rs.core.Response;
import org.junit.Before;
import org.junit.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.pentaho.platform.api.scheduler2.IComplexJobTrigger;
import org.pentaho.platform.api.scheduler2.IJob;
import org.pentaho.platform.api.scheduler2.IJobScheduleParam;
import org.pentaho.platform.api.scheduler2.IJobScheduleRequest;
import org.pentaho.platform.api.scheduler2.IJobTrigger;
import org.pentaho.platform.api.scheduler2.IScheduler;
import org.pentaho.platform.api.scheduler2.ISchedulerResource;
import org.pentaho.platform.api.scheduler2.ISimpleJobTrigger;
import org.pentaho.platform.api.scheduler2.JobState;

import java.io.Serializable;
import java.util.Date;
import java.util.HashMap;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** CWBA-377: a schedule whose output goes to a cloud connection, saved without the plugin rewriting it. */
public class CloudSchedulesTest {
  private static final ObjectMapper JSON = new ObjectMapper();

  private final IScheduler scheduler = mock( IScheduler.class );
  private final ISchedulerResource resource = mock( ISchedulerResource.class );
  private final ISimpleJobTrigger never = mock( ISimpleJobTrigger.class );
  private final ISimpleJobTrigger real = mock( ISimpleJobTrigger.class );
  private final IJob temporary = mock( IJob.class );
  private final IJob copy = mock( IJob.class );
  private IJobScheduleRequest sent;

  @Before
  public void setUp() throws Exception {
    when( scheduler.createJobScheduleRequest() ).thenAnswer( i -> ScheduleOwnerResourceTest.bean( IJobScheduleRequest.class ) );
    when( scheduler.createJobScheduleParam() ).thenAnswer( i -> ScheduleOwnerResourceTest.bean( IJobScheduleParam.class ) );
    when( scheduler.createSchedulerResource() ).thenReturn( resource );
    when( scheduler.createSimpleJobTrigger( eq( CloudSchedules.NEVER ), isNull(), eq( 0 ), eq( 0L ) ) ).thenReturn( never );
    when( scheduler.createSimpleJobTrigger( any( Date.class ), any(), anyInt(), anyLong() ) ).thenAnswer( i ->
      CloudSchedules.NEVER.equals( i.getArgument( 0 ) ) ? never : real );
    when( resource.createJob( any() ) ).thenAnswer( i -> {
      sent = i.getArgument( 0 );
      return Response.ok( "suzy\tSales\ttemp" ).build();
    } );
    Map<String, Object> params = new HashMap<>();
    params.put( IScheduler.RESERVEDMAPKEY_STREAMPROVIDER,
      new RepositoryFileStreamProvider( "/public/Sales.prpt", "/home/suzy/Sales.*", false, "yyyy-MM-dd" ) );
    params.put( CloudSchedules.ACTION_ID, "prpt.backgroundExecution" );
    params.put( CloudSchedules.ACTION_USER, "suzy" );
    params.put( "lineage-id", "L1" );
    when( temporary.getJobParams() ).thenReturn( params );
    when( temporary.getJobName() ).thenReturn( "Sales" );
    when( scheduler.getJob( "suzy\tSales\ttemp" ) ).thenReturn( temporary );
    when( copy.getJobId() ).thenReturn( "suzy\tSales\tcopy" );
    when( scheduler.createJob( anyString(), anyString(), anyMap(), any( IJobTrigger.class ), any() ) ).thenReturn( copy );
  }

  private static JsonNode runOnceNow() throws Exception {
    return JSON.readTree( "{\"jobName\":\"Sales\",\"inputFile\":\"/public/Sales.prpt\",\"outputFile\":\"cloud:c1/reports\","
      + "\"timeZone\":\"America/New_York\",\"simpleJobTrigger\":{\"uiPassParam\":\"RUN_ONCE\",\"repeatCount\":0,\"repeatInterval\":0},"
      + "\"jobParameters\":[{\"name\":\"TopCount\",\"type\":\"string\",\"stringValue\":[\"3\"]},"
      + "{\"name\":\"ActionAdapterQuartzJob-ActionUser\",\"type\":\"string\",\"stringValue\":[\"suzy\"]}]}" );
  }

  @Test
  public void aRunOnceNowScheduleIsBuiltAsAJobThatCantFireThenCopiedWithItsRealTriggerAndTheCloudTarget() throws Exception {
    long before = System.currentTimeMillis();
    String id = new CloudSchedules( scheduler ).save( runOnceNow(), "suzy", "/home/suzy", "c1", "reports", null );

    assertEquals( "suzy\tSales\tcopy", id );
    // the plugin's job: never fires, and its output is a repository folder it accepts (never written)
    assertEquals( never, sent.getSimpleJobTrigger() );
    verify( never ).setUiPassParam( "RUN_ONCE" ); // the request's own: the plugin judges it as for the repository
    assertEquals( "/home/suzy", sent.getOutputFile() );
    // the copy: now, once, with the cloud provider; the plugin's parameters (lineage, action) kept
    ArgumentCaptor<Date> start = ArgumentCaptor.forClass( Date.class );
    // twice: the temporary job's (never) and the copy's (now)
    verify( scheduler, org.mockito.Mockito.times( 2 ) ).createSimpleJobTrigger( start.capture(), isNull(), eq( 0 ), eq( 0L ) );
    assertTrue( start.getAllValues().contains( CloudSchedules.NEVER ) );
    assertTrue( start.getAllValues().stream().anyMatch( d -> d.getTime() >= before && d.getTime() <= System.currentTimeMillis() ) );
    @SuppressWarnings( "unchecked" )
    ArgumentCaptor<Map<String, Object>> params = ArgumentCaptor.forClass( Map.class );
    ArgumentCaptor<org.pentaho.platform.api.scheduler2.IBackgroundExecutionStreamProvider> provider =
      ArgumentCaptor.forClass( org.pentaho.platform.api.scheduler2.IBackgroundExecutionStreamProvider.class );
    verify( scheduler ).createJob( eq( "Sales" ), eq( "prpt.backgroundExecution" ), params.capture(), eq( real ), provider.capture() );
    assertEquals( "L1", params.getValue().get( "lineage-id" ) );
    assertEquals( "suzy", params.getValue().get( CloudSchedules.ACTION_USER ) );
    assertTrue( !params.getValue().containsKey( IScheduler.RESERVEDMAPKEY_STREAMPROVIDER ) );
    CloudOutputStreamProvider cloud = (CloudOutputStreamProvider) provider.getValue();
    assertEquals( "cloud:c1/reports", cloud.getTarget() );
    // the request says neither option (as the scheduler reads them): no timestamp, never overwrite; not the
    // temporary job's defaults
    assertEquals( null, cloud.getAppendDateFormat() );
    assertTrue( cloud.autoCreateUniqueFilename() );
    assertEquals( "input file = /public/Sales.prpt:outputFile = cloud:c1/reports/Sales.*", cloud.toString() );
    // and the plugin's job is gone, after the copy exists
    InOrder order = inOrder( scheduler );
    order.verify( scheduler ).createJob( anyString(), anyString(), anyMap(), any( IJobTrigger.class ), any() );
    order.verify( scheduler ).removeJob( "suzy\tSales\ttemp" );
  }

  @Test
  public void ifTheCopyCantBeMadeTheTemporaryJobIsRemovedAndNothingIsLeft() throws Exception {
    when( scheduler.createJob( anyString(), anyString(), anyMap(), any( IJobTrigger.class ), any() ) )
      .thenThrow( new RuntimeException( "no" ) );
    try {
      new CloudSchedules( scheduler ).save( runOnceNow(), "suzy", "/home/suzy", "c1", "reports", null );
      fail();
    } catch ( CloudSchedules.Refused e ) {
      assertEquals( 500, e.status() );
    }
    verify( scheduler ).removeJob( "suzy\tSales\ttemp" );
  }

  @Test
  public void ifTheTemporaryJobCantBeRemovedTheCopyIsRemovedToo() throws Exception {
    doThrow( new RuntimeException( "stuck" ) ).when( scheduler ).removeJob( "suzy\tSales\ttemp" );
    try {
      new CloudSchedules( scheduler ).save( runOnceNow(), "suzy", "/home/suzy", "c1", "reports", null );
      fail();
    } catch ( CloudSchedules.Refused e ) {
      assertTrue( e.getMessage(), e.getMessage().contains( "temporary job couldn't be removed" ) );
    }
    verify( scheduler ).removeJob( "suzy\tSales\tcopy" );
  }

  @Test
  public void anEditMakesTheNewScheduleFirstRemovesTheOldLastAndKeepsItPaused() throws Exception {
    IJob old = mock( IJob.class );
    when( old.getJobId() ).thenReturn( "suzy\tSales\told" );
    when( old.getState() ).thenReturn( JobState.PAUSED );

    String id = new CloudSchedules( scheduler ).save( runOnceNow(), "suzy", "/home/suzy", "c1", "reports", old );

    assertEquals( "suzy\tSales\tcopy", id );
    InOrder order = inOrder( scheduler );
    order.verify( scheduler ).createJob( anyString(), anyString(), anyMap(), any( IJobTrigger.class ), any() );
    order.verify( scheduler ).pauseJob( "suzy\tSales\tcopy" );
    order.verify( scheduler ).removeJob( "suzy\tSales\told" );
  }

  @Test
  public void aFailedEditLeavesTheOldScheduleAsItWas() throws Exception {
    IJob old = mock( IJob.class );
    when( old.getJobId() ).thenReturn( "suzy\tSales\told" );
    when( old.getState() ).thenReturn( JobState.NORMAL );
    doThrow( new RuntimeException( "busy" ) ).when( scheduler ).removeJob( "suzy\tSales\told" );
    try {
      new CloudSchedules( scheduler ).save( runOnceNow(), "suzy", "/home/suzy", "c1", "reports", old );
      fail();
    } catch ( CloudSchedules.Refused e ) {
      assertTrue( e.getMessage().startsWith( "The schedule wasn't changed" ) );
    }
    verify( scheduler ).removeJob( "suzy\tSales\tcopy" );
  }

  @Test
  public void aRefusalFromThePluginIsPassedOnAndNothingIsCopied() throws Exception {
    when( resource.createJob( any() ) ).thenReturn( Response.status( 403 ).entity( "Not allowed to schedule" ).build() );
    try {
      new CloudSchedules( scheduler ).save( runOnceNow(), "suzy", "/home/suzy", "c1", "reports", null );
      fail();
    } catch ( CloudSchedules.Refused e ) {
      assertEquals( 403, e.status() );
      assertEquals( "Not allowed to schedule", e.getMessage() );
    }
    verify( scheduler, never() ).createJob( anyString(), anyString(), anyMap(), any( IJobTrigger.class ), any() );
  }

  @Test
  public void aContentKindWithoutAnActionIdIsRefusedAndTheTemporaryJobRemoved() throws Exception {
    Map<String, Object> params = new HashMap<>( temporary.getJobParams() );
    params.remove( CloudSchedules.ACTION_ID );
    when( temporary.getJobParams() ).thenReturn( params );
    try {
      new CloudSchedules( scheduler ).save( runOnceNow(), "suzy", "/home/suzy", "c1", "reports", null );
      fail();
    } catch ( CloudSchedules.Refused e ) {
      assertEquals( 400, e.status() );
    }
    verify( scheduler ).removeJob( "suzy\tSales\ttemp" );
  }

  @Test
  public void triggersAsTheConsoleSendsThem() throws Exception {
    IComplexJobTrigger complex = mock( IComplexJobTrigger.class );
    when( scheduler.createComplexTrigger( "0 0 9 ? * MON-FRI" ) ).thenReturn( complex );
    JsonNode weekly = JSON.readTree( "{\"timeZone\":\"America/New_York\",\"cronJobTrigger\":{\"uiPassParam\":\"CRON\","
      + "\"cronString\":\"0 0 9 ? * MON-FRI\",\"startHour\":9,\"startMin\":0,\"startYear\":126,\"startMonth\":11,\"startDay\":15}}" );
    assertEquals( complex, new CloudSchedules( scheduler ).trigger( weekly ) );
    ArgumentCaptor<Date> start = ArgumentCaptor.forClass( Date.class );
    verify( complex ).setStartTime( start.capture() );
    assertEquals( "2026-12-15T14:00:00Z", start.getValue().toInstant().toString() ); // 09:00 in New York
    verify( complex ).setUiPassParam( "CRON" );

    try {
      new CloudSchedules( scheduler ).trigger( JSON.readTree( "{\"complexJobTrigger\":{}}" ) );
      fail();
    } catch ( CloudSchedules.Refused e ) {
      assertEquals( 400, e.status() );
    }
  }

  @Test
  public void theTemporaryJobIsMarkedItsCopyIsntAndLeftoversAreRemoved() throws Exception {
    new CloudSchedules( scheduler ).save( runOnceNow(), "suzy", "/home/suzy", "c1", "reports", null );
    assertTrue( sent.getJobParameters().stream().anyMatch( p -> CloudSchedules.TEMPORARY.equals( p.getName() ) ) );
    @SuppressWarnings( "unchecked" )
    ArgumentCaptor<Map<String, Object>> params = ArgumentCaptor.forClass( Map.class );
    verify( scheduler ).createJob( anyString(), anyString(), params.capture(), any( IJobTrigger.class ), any() );
    assertTrue( !params.getValue().containsKey( CloudSchedules.TEMPORARY ) );

    IJob left = mock( IJob.class );
    when( left.getJobId() ).thenReturn( "suzy\tSales\tleft" );
    when( scheduler.getJobs( any() ) ).thenReturn( java.util.List.of( left ) );
    assertEquals( 1, new CloudSchedules( scheduler ).removeLeftovers() );
    verify( scheduler ).removeJob( "suzy\tSales\tleft" );
  }

  private IJob temporaryJob( String id, Object since ) {
    IJob job = mock( IJob.class );
    Map<String, Object> params = new HashMap<>();
    params.put( CloudSchedules.TEMPORARY, "true" );
    if ( since != null ) {
      params.put( CloudSchedules.TEMPORARY_SINCE, since );
    }
    when( job.getJobId() ).thenReturn( id );
    when( job.getJobParams() ).thenReturn( params );
    return job;
  }

  /**
   * CWBA-605: with several servers on one schedule store, a server starting up removed the temporary job of a save
   * another server was making right then, and that save failed (spike CWBA-600, test 8). Only old ones go now.
   */
  @Test
  public void aStartingServerLeavesTheTemporaryJobOfASaveInProgressElsewhere() throws Exception {
    long now = System.currentTimeMillis();
    IJob inProgress = temporaryJob( "bob\tSales\tnow", String.valueOf( now - 3_000 ) );
    IJob stale = temporaryJob( "bob\tSales\tstale", String.valueOf( now - CloudSchedules.LEFTOVER_AGE.toMillis() - 1 ) );
    IJob fromOlderBuild = temporaryJob( "bob\tSales\told", null );
    IJob notTemporary = mock( IJob.class );
    when( notTemporary.getJobParams() ).thenReturn( new HashMap<>() );
    java.util.List<IJob> all = java.util.List.of( inProgress, stale, fromOlderBuild, notTemporary );
    when( scheduler.getJobs( any() ) ).thenAnswer( i -> {
      org.pentaho.platform.api.scheduler2.IJobFilter filter = i.getArgument( 0 );
      return all.stream().filter( filter::accept ).collect( java.util.stream.Collectors.toList() );
    } );

    assertEquals( 2, new CloudSchedules( scheduler ).removeLeftovers( now ) );

    verify( scheduler, never() ).removeJob( "bob\tSales\tnow" );
    verify( scheduler ).removeJob( "bob\tSales\tstale" );
    verify( scheduler ).removeJob( "bob\tSales\told" );
  }

  @Test
  public void theTemporaryJobSaysWhenItWasMadeAndItsCopyDoesnt() throws Exception {
    long before = System.currentTimeMillis();
    new CloudSchedules( scheduler ).save( runOnceNow(), "suzy", "/home/suzy", "c1", "reports", null );
    String since = sent.getJobParameters().stream().filter( p -> CloudSchedules.TEMPORARY_SINCE.equals( p.getName() ) )
      .findFirst().orElseThrow().getStringValue().get( 0 );
    assertTrue( Long.parseLong( since ) >= before );
    @SuppressWarnings( "unchecked" )
    ArgumentCaptor<Map<String, Object>> params = ArgumentCaptor.forClass( Map.class );
    verify( scheduler ).createJob( anyString(), anyString(), params.capture(), any( IJobTrigger.class ), any() );
    assertTrue( !params.getValue().containsKey( CloudSchedules.TEMPORARY_SINCE ) );
  }

  @Test
  public void aTimeThatIsntANumberCountsAsLeftOver() {
    assertTrue( CloudSchedules.isLeftover( "soon", System.currentTimeMillis() ) );
    assertTrue( CloudSchedules.isLeftover( java.util.List.of( "1" ), System.currentTimeMillis() ) );
    assertTrue( !CloudSchedules.isLeftover( java.util.List.of( String.valueOf( System.currentTimeMillis() ) ),
      System.currentTimeMillis() ) );
  }

  private CloudOutputStreamProvider savedProvider( JsonNode request, IJob replacing ) throws Exception {
    org.mockito.Mockito.clearInvocations( scheduler );
    new CloudSchedules( scheduler ).save( request, "suzy", "/home/suzy", "c1", "reports", replacing );
    ArgumentCaptor<org.pentaho.platform.api.scheduler2.IBackgroundExecutionStreamProvider> provider =
      ArgumentCaptor.forClass( org.pentaho.platform.api.scheduler2.IBackgroundExecutionStreamProvider.class );
    verify( scheduler ).createJob( anyString(), anyString(), anyMap(), any( IJobTrigger.class ), provider.capture() );
    return (CloudOutputStreamProvider) provider.getValue();
  }

  private static JsonNode withParameters( String... nameTypeValue ) throws Exception {
    com.fasterxml.jackson.databind.node.ObjectNode request = (com.fasterxml.jackson.databind.node.ObjectNode) runOnceNow();
    com.fasterxml.jackson.databind.node.ArrayNode params = (com.fasterxml.jackson.databind.node.ArrayNode) request.get( "jobParameters" );
    for ( int i = 0; i < nameTypeValue.length; i += 3 ) {
      params.addObject().put( "name", nameTypeValue[ i ] ).put( "type", nameTypeValue[ i + 1 ] )
        .putArray( "stringValue" ).add( nameTypeValue[ i + 2 ] );
    }
    return request;
  }

  @Test
  public void overwriteAndTimestampAreReadAsThePluginReadsThem() throws Exception {
    // the typed job parameters the scheduler plugin reads for the repository
    CloudOutputStreamProvider cloud = savedProvider( withParameters( "autoCreateUniqueFilename", "boolean", "false",
      "appendDateFormat", "string", "yyyy-MM-dd-HHmm" ), null );
    assertTrue( "overwrite allowed", !cloud.autoCreateUniqueFilename() );
    assertEquals( "yyyy-MM-dd-HHmm", cloud.getAppendDateFormat() );

    // top-level fields, which the plugin ignores, and untyped parameters: ignored here too
    com.fasterxml.jackson.databind.node.ObjectNode topLevel = (com.fasterxml.jackson.databind.node.ObjectNode) withParameters(
      "autoCreateUniqueFilename", "string", "false" );
    topLevel.put( "overwriteFile", "true" );
    topLevel.put( "appendDateFormat", "yyyy" );
    cloud = savedProvider( topLevel, null );
    assertTrue( "saying nothing the plugin reads: never overwrite", cloud.autoCreateUniqueFilename() );
    assertEquals( null, cloud.getAppendDateFormat() );
  }

  @Test
  public void anEditThatDoesntSayKeepsTheSchedulesOwnOptions() throws Exception {
    IJob old = mock( IJob.class );
    when( old.getJobId() ).thenReturn( "suzy\tSales\told" );
    when( old.getState() ).thenReturn( JobState.NORMAL );
    Map<String, Object> oldParams = new HashMap<>();
    oldParams.put( IScheduler.RESERVEDMAPKEY_STREAMPROVIDER, new CloudOutputStreamProvider( "/public/Sales.prpt",
      "/home/suzy/Sales.*", false, "yyyy-MM-dd", "c1", "reports", "Sales" ) );
    when( old.getJobParams() ).thenReturn( oldParams );

    CloudOutputStreamProvider cloud = savedProvider( runOnceNow(), old );
    assertTrue( "kept: overwrite allowed", !cloud.autoCreateUniqueFilename() );
    assertEquals( "yyyy-MM-dd", cloud.getAppendDateFormat() );

    // one that says, wins
    cloud = savedProvider( withParameters( "autoCreateUniqueFilename", "boolean", "true" ), old );
    assertTrue( cloud.autoCreateUniqueFilename() );
  }

  /** As helix-console's RunInBackgroundDialog sends it (CWBA-374 options as typed parameters). */
  private static final String CONSOLE_BACKGROUND = "{\"inputFile\":\"/public/Sales.prpt\",\"jobName\":\"Sales now\","
    + "\"outputFile\":\"cloud:c1/reports\",\"runInBackground\":true,\"jobParameters\":["
    + "{\"name\":\"appendDateFormat\",\"type\":\"string\",\"stringValue\":[\"yyyy-MM-dd\"]},"
    + "{\"name\":\"autoCreateUniqueFilename\",\"type\":\"boolean\",\"stringValue\":[\"false\"]},"
    + "{\"name\":\"ActionAdapterQuartzJob-ActionUser\",\"type\":\"string\",\"stringValue\":[\"suzy\"]}]}";

  /** As helix-console's buildScheduleRequest sends a daily schedule (schedule-form.ts). */
  private static final String CONSOLE_DAILY = "{\"jobName\":\"Sales\",\"inputFile\":\"/public/Sales.prpt\","
    + "\"outputFile\":\"cloud:c1/reports\",\"timeZone\":\"America/New_York\",\"simpleJobTrigger\":{\"uiPassParam\":\"DAILY\","
    + "\"repeatInterval\":86400,\"repeatCount\":-1,\"startHour\":6,\"startMin\":15,\"startYear\":126,\"startMonth\":11,"
    + "\"startDay\":20,\"endTime\":null},\"jobParameters\":["
    + "{\"name\":\"autoCreateUniqueFilename\",\"type\":\"boolean\",\"stringValue\":[\"true\"]},"
    + "{\"name\":\"ActionAdapterQuartzJob-ActionUser\",\"type\":\"string\",\"stringValue\":[\"suzy\"]}]}";

  @Test
  public void theConsolesRunInBackgroundRunsNowWithItsOptions() throws Exception {
    long before = System.currentTimeMillis();
    CloudOutputStreamProvider cloud = savedProvider( JSON.readTree( CONSOLE_BACKGROUND ), null );
    assertTrue( "overwrite allowed", !cloud.autoCreateUniqueFilename() );
    assertEquals( "yyyy-MM-dd", cloud.getAppendDateFormat() );
    // no trigger: run once, now (the temporary job still never fires)
    ArgumentCaptor<Date> start = ArgumentCaptor.forClass( Date.class );
    verify( scheduler, org.mockito.Mockito.times( 2 ) ).createSimpleJobTrigger( start.capture(), isNull(), eq( 0 ), eq( 0L ) );
    assertTrue( start.getAllValues().contains( CloudSchedules.NEVER ) );
    assertTrue( start.getAllValues().stream().anyMatch( d -> d.getTime() >= before ) );
  }

  @Test
  public void theConsolesDailyScheduleKeepsItsTimeAndOptions() throws Exception {
    CloudOutputStreamProvider cloud = savedProvider( JSON.readTree( CONSOLE_DAILY ), null );
    assertTrue( "no overwrite", cloud.autoCreateUniqueFilename() );
    assertEquals( null, cloud.getAppendDateFormat() );
    ArgumentCaptor<Date> start = ArgumentCaptor.forClass( Date.class );
    verify( scheduler, org.mockito.Mockito.atLeastOnce() ).createSimpleJobTrigger( start.capture(), any(), eq( -1 ), eq( 86400L ) );
    // 06:15 in New York on 2026-12-20
    assertTrue( start.getAllValues().stream().anyMatch( d -> "2026-12-20T11:15:00Z".equals( d.toInstant().toString() ) ) );
  }

  @Test
  public void targetsAreReadFromOutputPaths() {
    assertEquals( "c1|reports/daily", String.join( "|", CloudOutputStreamProvider.parseTarget( "cloud:c1/reports/daily/" ) ) );
    assertEquals( "c1|reports", String.join( "|", CloudOutputStreamProvider.parseTarget( "cloud:c1/reports/Sales.*" ) ) );
    assertEquals( "c1|", String.join( "|", CloudOutputStreamProvider.parseTarget( "cloud:c1" ) ) );
    assertEquals( null, CloudOutputStreamProvider.parseTarget( "/home/suzy" ) );
    Map<String, Serializable> unused = new HashMap<>();
    assertTrue( unused.isEmpty() );
  }
}
