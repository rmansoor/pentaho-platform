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

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.Test;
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

/** Action sequences hand their transformations and jobs to the run service and wait for them (CWDI-326). */
public class ActionSequenceRunsTest {

  static final String PATH = "/public/etl/Load.ktr";

  static PipelineRun run( PipelineRunState state, String reason ) {
    boolean ended = state.hasEnded();
    return new PipelineRun( "r1", PipelineKind.TRANSFORMATION, PATH, "Load", "suzy", PipelineRunOrigin.ACTION, null, state,
      null, reason, state == PipelineRunState.FAILED ? 1 : 0, null, null, Instant.EPOCH, Instant.EPOCH, ended ? Instant.EPOCH : null );
  }

  /** Plays the states in turn, one for each wait. */
  static final class Script implements IPipelineRunService {
    final Deque<PipelineRun> states = new ArrayDeque<>();
    final List<PipelineRunRequest> submitted = new ArrayList<>();
    final List<PipelineRunControl> controls = new ArrayList<>();
    int logReads;
    PipelineRunRefused refuse;

    Script then( PipelineRunState s, String reason ) {
      states.add( run( s, reason ) );
      return this;
    }

    @Override
    public PipelineRunSubmission submit( PipelineRunRequest r ) throws PipelineRunRefused {
      submitted.add( r );
      if ( refuse != null ) {
        throw refuse;
      }
      return new PipelineRunSubmission( run( PipelineRunState.WAITING, null ), PipelineRunSubmission.Outcome.QUEUED );
    }

    @Override
    public Optional<PipelineRun> get( String id ) {
      return Optional.ofNullable( states.peek() );
    }

    @Override
    public Optional<PipelineRun> await( String id, Duration atMost ) throws InterruptedException {
      return Optional.ofNullable( states.poll() );
    }

    @Override
    public List<PipelineRun> unfinished( PipelineRunOrigin origin, String originId ) {
      return List.of();
    }

    @Override
    public boolean control( String id, PipelineRunControl control ) {
      controls.add( control );
      return true;
    }

    @Override
    public List<String> log( String id, int lastLines ) {
      logReads++;
      return List.of( "line 1", "line 2" );
    }

    @Override
    public PipelineRunsStatus status() {
      return new PipelineRunsStatus( true, null, null );
    }
  }

  static PipelineRunSettings on( boolean on ) {
    return new PipelineRunSettings() {
      @Override
      public boolean useRunService() {
        return on;
      }
    };
  }

  static ActionSequenceRuns runs( Script s, boolean mayRun, boolean mayReadLog ) {
    IPipelineRunLogAccess access = r -> mayReadLog;
    return new ActionSequenceRuns( on( true ), () -> s, () -> access, () -> mayRun );
  }

  @Test
  public void handsOverOnlyWhileTheServerDoes() {
    assertFalse( new ActionSequenceRuns( on( false ), () -> null, () -> null, () -> true ).handsOver() );
    assertTrue( new ActionSequenceRuns( on( true ), () -> null, () -> null, () -> true ).handsOver() );
  }

  @Test
  public void aSequenceWithTheRightWaitsForItsRunAndGetsStatusAndLog() {
    Script s = new Script().then( PipelineRunState.RUNNING, null ).then( PipelineRunState.FINISHED, null );
    ActionSequenceRuns.Outcome o = runs( s, true, true ).run( PATH, Map.of( "DAY", "1" ), Map.of( "REGION", "eu" ),
      new String[] { "a" }, "Detailed" );
    assertTrue( o.succeeded() );
    assertEquals( "Finished", o.status() );
    assertTrue( o.log(), o.log().startsWith( "Run r1 on a worker: finished\n" ) && o.log().contains( "line 1\nline 2\n" ) );
    PipelineRunRequest r = s.submitted.get( 0 );
    assertEquals( PATH, r.path() );
    assertEquals( PipelineKind.TRANSFORMATION, r.kind() );
    assertEquals( PipelineRunOrigin.ACTION, r.origin() );
    assertEquals( Map.of( "DAY", "1" ), r.parameters() );
    assertEquals( Map.of( "REGION", "eu" ), r.variables() );
    assertEquals( List.of( "a" ), r.arguments() );
    assertEquals( "Detailed", r.logLevel() );
  }

  @Test
  public void withoutTheRightNothingIsSubmittedAndTheMessageSaysWhoGrantsIt() {
    Script s = new Script();
    ActionSequenceRuns.Outcome o = runs( s, false, true ).run( PATH, Map.of(), Map.of(), null, null );
    assertFalse( o.succeeded() );
    assertEquals( "Finished (with errors)", o.status() );
    assertEquals( "Running a transformation or job from this action sequence needs the right to run pipelines (Execute). "
      + "An administrator can grant it in Users & Roles.", o.log() );
    assertTrue( s.submitted.isEmpty() );
    // The run service's own refusal of the right reads the same.
    s.refuse = new PipelineRunRefused( PipelineRunRefused.Kind.NOT_ALLOWED, "no" );
    assertEquals( ActionSequenceRuns.NEEDS_RIGHT, runs( s, true, true ).run( PATH, Map.of(), Map.of(), null, null ).log() );
  }

  @Test
  public void refusalsAndAMissingServiceFailTheSequenceInWords() {
    Script s = new Script();
    s.refuse = new PipelineRunRefused( PipelineRunRefused.Kind.NOT_FOUND, "There is no pipeline /public/etl/Load.ktr, or you may not read it." );
    ActionSequenceRuns.Outcome o = runs( s, true, true ).run( PATH, Map.of(), Map.of(), null, null );
    assertFalse( o.succeeded() );
    assertEquals( "There is no pipeline /public/etl/Load.ktr, or you may not read it.", o.log() );
    ActionSequenceRuns.Outcome none = new ActionSequenceRuns( on( true ), () -> null, () -> null, () -> true )
      .run( PATH, Map.of(), Map.of(), null, null );
    assertFalse( none.succeeded() );
    assertEquals( ActionSequenceRuns.NO_SERVICE, none.log() );
    assertFalse( runs( new Script(), true, true ).run( "/public/etl/notes.txt", Map.of(), Map.of(), null, null ).succeeded() );
  }

  @Test
  public void eachEndHasKettlesWordsAndTheReason() {
    for ( PipelineRunState end : List.of( PipelineRunState.FAILED, PipelineRunState.STOPPED, PipelineRunState.LOST, PipelineRunState.EXPIRED ) ) {
      Script s = new Script().then( end, "Why it ended" );
      ActionSequenceRuns.Outcome o = runs( s, true, true ).run( PATH, Map.of(), Map.of(), null, null );
      assertFalse( end.name(), o.succeeded() );
      assertEquals( end == PipelineRunState.STOPPED ? "Stopped" : "Finished (with errors)", o.status() );
      assertTrue( o.log(), o.log().contains( ". Why it ended\n" ) );
    }
  }

  @Test
  public void theLogIsShownOnlyWhenTheOneRuleAllowsIt() {
    Script s = new Script().then( PipelineRunState.FINISHED, null );
    ActionSequenceRuns.Outcome o = runs( s, true, false ).run( PATH, Map.of(), Map.of(), null, null );
    assertEquals( "Run r1 on a worker: finished\n", o.log() );
    assertEquals( 0, s.logReads );
  }

  @Test
  public void aRunTheServiceForgetsIsLost() {
    Script s = new Script();
    ActionSequenceRuns.Outcome o = runs( s, true, true ).run( PATH, Map.of(), Map.of(), null, null );
    assertFalse( o.succeeded() );
    assertTrue( o.log(), o.log().startsWith( "Run r1 on a worker: lost. The run service no longer knows this run." ) );
  }

  @Test
  public void aSequenceThatStopsWaitingStopsItsRun() {
    Script waits = new Script() {
      @Override
      public Optional<PipelineRun> await( String id, Duration atMost ) throws InterruptedException {
        throw new InterruptedException();
      }
    };
    ActionSequenceRuns.Outcome o = runs( waits, true, true ).run( PATH, Map.of(), Map.of(), null, null );
    assertFalse( o.succeeded() );
    assertEquals( "Stopped", o.status() );
    assertEquals( List.of( PipelineRunControl.STOP ), waits.controls );
    assertTrue( "the thread stays interrupted", Thread.interrupted() );
  }
}
