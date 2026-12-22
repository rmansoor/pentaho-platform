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
import jakarta.ws.rs.GET;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.core.Response;
import org.junit.Test;
import org.pentaho.di.job.Job;
import org.pentaho.di.trans.Trans;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** POST /api/helix/pdi/runs/{trans|job}/{id}/{stop|pause|resume|remove} (CWBA-169). */
public class PdiRunControlTest {

  private final Trans trans = mock( Trans.class );
  private final Job job = mock( Job.class );
  private final List<String> audit = new ArrayList<>();
  private final List<String> removed = new ArrayList<>();

  private final PdiJobEntriesResource.Runs runs = new PdiJobEntriesResource.Runs() {
    @Override public Trans transformation( String id ) {
      return "t1".equals( id ) ? trans : null;
    }

    @Override public Job job( String id ) {
      return "j1".equals( id ) ? job : null;
    }

    @Override public void remove( String kind, String id ) {
      removed.add( kind + ":" + id );
    }

    @Override public List<Map<String, Object>> states() {
      return List.of( Map.of( "kind", "trans", "id", "t1", "state", PdiJobEntriesResource.state( trans ) ) );
    }
  };

  private PdiJobEntriesResource resource( boolean admin ) {
    return new PdiJobEntriesResource( () -> admin, runs, () -> "ann", audit::add );
  }

  private JsonNode call( int status, String kind, String id, String action ) throws Exception {
    Response r = resource( true ).control( kind, id, action, "helix-console" );
    assertEquals( status, r.getStatus() );
    return new ObjectMapper().readTree( (String) r.getEntity() );
  }

  private void running() {
    when( trans.isRunning() ).thenReturn( true );
    when( trans.getName() ).thenReturn( "Load orders" );
  }

  @Test
  public void anAdministratorStopsARunningTransformationAndTheAuditNamesWhoWhatAndWhich() throws Exception {
    running();
    call( 200, "trans", "t1", "stop" );
    verify( trans ).stopAll();
    assertEquals( List.of( "PDI run stop: user=ann kind=trans run=t1 name=Load orders was=running" ), audit );
  }

  @Test
  public void stopsARunningJob() throws Exception {
    when( job.isActive() ).thenReturn( true );
    when( job.getJobname() ).thenReturn( "Nightly" );
    call( 200, "job", "j1", "stop" );
    verify( job ).stopAll();
    assertTrue( audit.get( 0 ).contains( "kind=job run=j1 name=Nightly" ) );
  }

  @Test
  public void nonAdministratorsGet403AndNothingIsLookedUp() throws Exception {
    PdiJobEntriesResource.Runs none = mock( PdiJobEntriesResource.Runs.class );
    Response r = new PdiJobEntriesResource( () -> false, none, () -> "suzy", audit::add ).control( "trans", "t1", "stop", "helix-console" );
    assertEquals( 403, r.getStatus() );
    verifyNoInteractions( none );
    assertTrue( audit.get( 0 ).startsWith( "PDI run stop refused: user=suzy" ) );
  }

  @Test
  public void aRunThatEndedMeanwhileGets409WithItsState() throws Exception {
    when( trans.isFinished() ).thenReturn( true );
    JsonNode a = call( 409, "trans", "t1", "stop" );
    assertEquals( "run_ended", a.get( "error" ).asText() );
    assertEquals( "finished", a.get( "state" ).asText() );
    verify( trans, never() ).stopAll();
    assertTrue( audit.isEmpty() );
  }

  @Test
  public void removeOnlyAnEndedRun() throws Exception {
    running();
    assertEquals( "run_active", call( 409, "trans", "t1", "remove" ).get( "error" ).asText() );
    assertTrue( removed.isEmpty() );

    when( job.isFinished() ).thenReturn( true );
    when( job.isStopped() ).thenReturn( true );
    assertEquals( "removed", call( 200, "job", "j1", "remove" ).get( "state" ).asText() );
    assertEquals( List.of( "job:j1" ), removed );
  }

  @Test
  public void pauseAndResumeATransformation() throws Exception {
    running();
    call( 200, "trans", "t1", "pause" );
    verify( trans ).pauseRunning();
    assertEquals( "not_paused", call( 409, "trans", "t1", "resume" ).get( "error" ).asText() );

    when( trans.isPaused() ).thenReturn( true );
    assertEquals( "already_paused", call( 409, "trans", "t1", "pause" ).get( "error" ).asText() );
    call( 200, "trans", "t1", "resume" );
    verify( trans ).resumeRunning();
  }

  @Test
  public void jobsCannotBePaused() throws Exception {
    when( job.isActive() ).thenReturn( true );
    call( 400, "job", "j1", "pause" );
    verify( job, never() ).stopAll();
  }

  @Test
  public void unknownAndMalformedIds() throws Exception {
    assertEquals( "run_gone", call( 404, "trans", "nope", "stop" ).get( "error" ).asText() );
    call( 400, "trans", "../x", "stop" );
    call( 400, "trans", "a".repeat( 129 ), "stop" );
  }

  @Test
  public void withoutTheConsoleHeaderNothingChanges() throws Exception {
    running();
    for ( String header : new String[] { null, "", "XMLHttpRequest", "helix-console-x" } ) {
      Response r = resource( true ).control( "trans", "t1", "stop", header );
      assertEquals( 403, r.getStatus() );
    }
    verify( trans, never() ).stopAll();
    assertTrue( audit.isEmpty() );
  }

  @Test
  public void theControlIsPostOnly() throws Exception {
    Method m = PdiJobEntriesResource.class.getMethod( "control", String.class, String.class, String.class, String.class );
    assertNotNull( m.getAnnotation( POST.class ) );
    assertNull( m.getAnnotation( GET.class ) );
    assertEquals( "/runs/{kind: trans|job}/{id}/{action: stop|pause|resume|remove}", m.getAnnotation( Path.class ).value() );
  }

  @Test
  public void namesInTheAuditLineAreOneLine() throws Exception {
    running();
    when( trans.getName() ).thenReturn( "a\nforged line" );
    call( 200, "trans", "t1", "stop" );
    assertFalse( audit.get( 0 ).contains( "\n" ) );
  }

  @Test
  public void theStatesSayStoppedWhereKettleSaysFinished() throws Exception {
    when( trans.isFinished() ).thenReturn( true );
    when( trans.isStopped() ).thenReturn( true );
    Response r = resource( true ).getStates();
    assertEquals( 200, r.getStatus() );
    JsonNode run = new ObjectMapper().readTree( (String) r.getEntity() ).get( "runs" ).get( 0 );
    assertEquals( "stopped", run.get( "state" ).asText() );
    assertEquals( 403, resource( false ).getStates().getStatus() );
  }

  @Test
  public void stateOfATransformation() {
    assertEquals( "waiting", PdiJobEntriesResource.state( trans ) );
    when( trans.isRunning() ).thenReturn( true );
    assertEquals( "running", PdiJobEntriesResource.state( trans ) );
    when( trans.isPaused() ).thenReturn( true );
    assertEquals( "paused", PdiJobEntriesResource.state( trans ) );
    when( trans.isFinished() ).thenReturn( true );
    when( trans.getErrors() ).thenReturn( 2 );
    assertEquals( "failed", PdiJobEntriesResource.state( trans ) );
    when( trans.isStopped() ).thenReturn( true );
    assertEquals( "stopped", PdiJobEntriesResource.state( trans ) );
  }
}
