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

package org.pentaho.platform.web.http.api.resources;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.ws.rs.core.Response;
import org.junit.Test;
import org.pentaho.di.core.Result;
import org.pentaho.di.core.gui.JobTracker;
import org.pentaho.di.job.Job;
import org.pentaho.di.job.JobEntryResult;

import java.util.ArrayList;
import java.util.Date;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** GET /api/helix/pdi/jobs/{id}/details (CWDI-248). */
public class PdiJobEntriesResourceTest {

  private static final long T0 = 1_765_500_000_000L;
  private final JobTracker tracker = new JobTracker( null, 5000 );
  private final Job job = mock( Job.class );

  private void started( String name, int copy, long at ) {
    note( null, name, copy, at );
  }

  private void ended( String name, int copy, long at, boolean ok, long errors ) {
    Result result = new Result();
    result.setResult( ok );
    result.setNrErrors( errors );
    result.setLogText( "log-canary" );
    note( result, name, copy, at );
  }

  private void note( Result result, String name, int copy, long at ) {
    JobEntryResult r = new JobEntryResult( result, "channel-canary", "comment-canary", "reason-canary", name, copy,
      "/etl/file-canary.ktr" );
    r.setLogDate( new Date( T0 + at ) );
    tracker.addJobTracker( new JobTracker( null, r ) );
  }

  private JsonNode get( int status ) throws Exception {
    when( job.getJobTracker() ).thenReturn( tracker );
    Response r = new PdiJobEntriesResource( () -> true, id -> "j1".equals( id ) ? job : null ).getDetails( "j1" );
    assertEquals( status, r.getStatus() );
    assertTrue( r.getHeaderString( "Cache-Control" ).contains( "no-store" ) );
    return new ObjectMapper().readTree( (String) r.getEntity() );
  }

  private static List<String> rows( JsonNode answer ) {
    List<String> out = new ArrayList<>();
    answer.get( "entries" ).forEach( e -> out.add( e.get( "name" ).asText() + "." + e.get( "copy" ) + "#"
      + e.get( "execution" ) + " " + e.get( "state" ).asText() + " " + e.path( "ms" ) ) );
    return out;
  }

  @Test
  public void onlyAnAdministratorSeesAnything() throws Exception {
    Response r = new PdiJobEntriesResource( () -> false, id -> {
      throw new AssertionError( "looked the job up" );
    } ).getDetails( "j1" );
    assertEquals( 403, r.getStatus() );
    verifyNoInteractions( job );
  }

  @Test
  public void anUnknownJobIs404() throws Exception {
    PdiJobEntriesResource resource = new PdiJobEntriesResource( () -> true, id -> null );
    assertEquals( 404, resource.getDetails( "j2" ).getStatus() );
    assertEquals( 404, resource.getDetails( "x".repeat( 129 ) ).getStatus() );
  }

  @Test
  public void aRunningJobsEntriesInTheOrderTheyRan() throws Exception {
    when( job.isActive() ).thenReturn( true );
    note( null, null, 0, 0 ); // the job's own start
    started( "Start", 0, 0 );
    ended( "Start", 0, 2, true, 0 );
    started( "Load", 0, 10 );
    ended( "Load", 0, 1010, true, 0 );
    started( "Load", 1, 1010 );
    JsonNode answer = get( 200 );
    assertEquals( "job", answer.get( "kind" ).asText() );
    assertEquals( "running", answer.get( "state" ).asText() );
    assertEquals( List.of( "Start.0#1 finished 2", "Load.0#1 finished 1000", "Load.1#1 running " ), rows( answer ) );
    JsonNode load = answer.get( "entries" ).get( 1 );
    assertEquals( "2025-12-12T00:40:00.010Z", load.get( "started" ).asText() );
    assertTrue( load.get( "result" ).asBoolean() );
    assertFalse( load.get( "opens" ).asBoolean() );
  }

  @Test
  public void nothingButTheNamedFieldsIsInTheAnswer() throws Exception {
    when( job.isActive() ).thenReturn( true );
    started( "Load", 0, 0 );
    ended( "Load", 0, 5, false, 2 );
    JsonNode answer = get( 200 );
    assertFalse( answer.toString(), answer.toString().contains( "canary" ) );
    List<String> fields = new ArrayList<>();
    answer.get( "entries" ).get( 0 ).fieldNames().forEachRemaining( fields::add );
    assertEquals( List.of( "name", "copy", "execution", "state", "started", "opens", "ended", "ms", "result", "errors" ),
      fields );
    assertEquals( "failed", answer.get( "entries" ).get( 0 ).get( "state" ).asText() );
  }

  @Test
  public void anEntryInALoopShowsItsLatestExecution() throws Exception {
    when( job.isActive() ).thenReturn( true );
    for ( int i = 0; i < 3; i++ ) {
      started( "Wait", 0, i * 100L );
      ended( "Wait", 0, i * 100L + 7, true, 0 );
      started( "Check", 0, i * 100L + 7 );
      ended( "Check", 0, i * 100L + 9, true, 0 );
    }
    started( "Wait", 0, 300 );
    assertEquals( List.of( "Check.0#3 finished 2", "Wait.0#4 running " ), rows( get( 200 ) ) );
  }

  @Test
  public void anEntryTheJobNeverFinishedEndedWithIt() throws Exception {
    started( "Load", 0, 0 );
    when( job.isFinished() ).thenReturn( true );
    when( job.getErrors() ).thenReturn( 1 );
    assertEquals( List.of( "Load.0#1 failed " ), rows( get( 200 ) ) );
    when( job.isStopped() ).thenReturn( true );
    assertEquals( List.of( "Load.0#1 stopped " ), rows( get( 200 ) ) );
  }

  /**
   * Seen on a server: Kettle says "result true, no errors" for a transformation that was cut short. The example is shared:
   * the same file is in pentaho-kettle, plugins/tray, for a Tray worker's answer, and both web apps' tests read it.
   */
  @Test
  public void theEntriesOfAStoppedJobAreCalledWhatTheSharedExampleSays() throws Exception {
    JsonNode example = new ObjectMapper().readTree( getClass().getResource( "/PdiJobEntriesResourceTest/stopped-job.json" ) );
    assertEquals( 4, example.get( "cases" ).size() );
    for ( JsonNode one : example.get( "cases" ) ) {
      tracker.clear();
      when( job.isFinished() ).thenReturn( true );
      when( job.isStopped() ).thenReturn( one.get( "stopped" ).asBoolean() );
      long at = 0;
      for ( JsonNode event : one.get( "events" ) ) {
        String what = event.get( 1 ).asText();
        if ( "start".equals( what ) ) {
          started( event.get( 0 ).asText(), 0, at++ );
        } else {
          ended( event.get( 0 ).asText(), 0, at++, "ok".equals( what ), "ok".equals( what ) ? 0 : 1 );
        }
      }
      List<String> expected = new ArrayList<>();
      one.get( "entries" ).forEach( e -> expected.add( e.asText() ) );
      List<String> entries = new ArrayList<>();
      get( 200 ).get( "entries" ).forEach( e -> entries.add( e.get( "name" ).asText() + " " + e.get( "state" ).asText() + " "
        + ( e.has( "result" ) ? e.get( "result" ).asText() : "-" ) ) );
      assertEquals( one.get( "name" ).asText(), expected, entries );
    }
  }

  @Test
  public void aJobIsRunningUntilItHasReallyEnded() {
    assertEquals( "waiting", PdiJobEntriesResource.state( job ) );
    when( job.isActive() ).thenReturn( true );
    when( job.isStopped() ).thenReturn( true );
    assertEquals( "running", PdiJobEntriesResource.state( job ) );
  }
}
