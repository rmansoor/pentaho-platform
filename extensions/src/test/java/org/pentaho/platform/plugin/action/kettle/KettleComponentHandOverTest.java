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

package org.pentaho.platform.plugin.action.kettle;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.dom4j.DocumentHelper;
import org.dom4j.Node;
import org.junit.Test;
import org.pentaho.platform.api.pipelines.IPipelineRunLogAccess;
import org.pentaho.platform.api.pipelines.IPipelineRunService;
import org.pentaho.platform.api.pipelines.PipelineKind;
import org.pentaho.platform.api.pipelines.PipelineRun;
import org.pentaho.platform.api.pipelines.PipelineRunControl;
import org.pentaho.platform.api.pipelines.PipelineRunOrigin;
import org.pentaho.platform.api.pipelines.PipelineRunRequest;
import org.pentaho.platform.api.pipelines.PipelineRunState;
import org.pentaho.platform.api.pipelines.PipelineRunSubmission;
import org.pentaho.platform.api.pipelines.PipelineRunsStatus;
import org.pentaho.platform.plugin.services.pipelines.ActionSequenceRuns;
import org.pentaho.platform.plugin.services.pipelines.PipelineRunSettings;

/**
 * An action sequence's Kettle component hands a saved transformation or job to the run service while the server does,
 * and waits for it (CWDI-326, decided 2026-12-20).
 */
public class KettleComponentHandOverTest {

  /** Ends each run at once, as it was asked. */
  static final class Runs implements IPipelineRunService {
    final List<PipelineRunRequest> submitted = new ArrayList<>();
    PipelineRunState end = PipelineRunState.FINISHED;

    private PipelineRun run( PipelineRunState s ) {
      return new PipelineRun( "r1", PipelineKind.TRANSFORMATION, "/public/etl/Load.ktr", "Load", "suzy", PipelineRunOrigin.ACTION, null,
        s, null, null, 0, null, null, Instant.EPOCH, Instant.EPOCH, s.hasEnded() ? Instant.EPOCH : null );
    }

    @Override
    public PipelineRunSubmission submit( PipelineRunRequest r ) {
      submitted.add( r );
      return new PipelineRunSubmission( run( PipelineRunState.WAITING ), PipelineRunSubmission.Outcome.QUEUED );
    }

    @Override
    public Optional<PipelineRun> get( String id ) {
      return Optional.of( run( end ) );
    }

    @Override
    public Optional<PipelineRun> await( String id, Duration atMost ) {
      return Optional.of( run( end ) );
    }

    @Override
    public List<PipelineRun> unfinished( PipelineRunOrigin origin, String originId ) {
      return List.of();
    }

    @Override
    public boolean control( String id, PipelineRunControl control ) {
      return true;
    }

    @Override
    public List<String> log( String id, int lastLines ) {
      return List.of( "Load - Finished processing" );
    }

    @Override
    public PipelineRunsStatus status() {
      return new PipelineRunsStatus( true, null, null );
    }
  }

  /** The component with its sequence's inputs and outputs, and nothing of a running platform. */
  static final class Component extends KettleComponent {
    final Map<String, String> inputs = new HashMap<>();
    final Set<String> outputs;
    final Map<String, Object> written = new HashMap<>();
    final List<String> errors = new ArrayList<>();
    final ActionSequenceRuns runs;
    final Node definition;

    Component( String definitionXml, Set<String> outputs, ActionSequenceRuns runs ) throws Exception {
      this.definition = DocumentHelper.parseText( definitionXml ).getRootElement();
      this.outputs = outputs;
      this.runs = runs;
    }

    @Override
    protected ActionSequenceRuns actionSequenceRuns() {
      return runs;
    }

    @Override
    public Node getComponentDefinition() {
      return definition;
    }

    @Override
    protected boolean isDefinedInput( String name ) {
      return inputs.containsKey( name );
    }

    @Override
    protected String getInputStringValue( String name ) {
      return inputs.get( name );
    }

    @Override
    protected boolean isDefinedOutput( String name ) {
      return outputs.contains( name );
    }

    @Override
    protected boolean isDefinedResource( String name ) {
      return false;
    }

    @Override
    protected Set getInputNames() {
      return inputs.keySet();
    }

    @Override
    protected String applyInputsToFormat( String format ) {
      return format;
    }

    @Override
    protected void setOutputValue( String name, Object value ) {
      written.put( name, value );
    }

    @Override
    public void error( String message ) {
      errors.add( message );
    }
  }

  static final String DEFINITION = "<component-definition><set-parameter><name>DAY</name><mapping>day</mapping></set-parameter>"
    + "</component-definition>";
  static final Set<String> STATUS_AND_LOG = Set.of( "kettle-execution-status", "kettle-execution-log" );

  static ActionSequenceRuns handing( Runs runs, boolean mayRun ) {
    IPipelineRunLogAccess logs = r -> true;
    return new ActionSequenceRuns( new PipelineRunSettings() {
      @Override
      public boolean useRunService() {
        return true;
      }
    }, () -> runs, () -> logs, () -> mayRun );
  }

  static Component sequence( ActionSequenceRuns runs ) throws Exception {
    Component c = new Component( DEFINITION, STATUS_AND_LOG, runs );
    c.inputs.put( "directory", "/public/etl" );
    c.inputs.put( "transformation", "Load" );
    c.inputs.put( "day", "2026-12-23" );
    return c;
  }

  @Test
  public void aSequenceRunWithTheRightGoesToAWorkerAndGetsStatusAndLog() throws Exception {
    Runs runs = new Runs();
    Component c = sequence( handing( runs, true ) );
    assertTrue( c.executeAction() );
    PipelineRunRequest r = runs.submitted.get( 0 );
    assertEquals( "/public/etl/Load.ktr", r.path() );
    assertEquals( PipelineRunOrigin.ACTION, r.origin() );
    assertEquals( Map.of( "DAY", "2026-12-23" ), r.parameters() );
    assertEquals( "Finished", c.written.get( "kettle-execution-status" ) );
    assertTrue( String.valueOf( c.written.get( "kettle-execution-log" ) ).contains( "Load - Finished processing" ) );
    assertTrue( c.errors.isEmpty() );
  }

  @Test
  public void aSequenceRunWithoutTheRightIsRefusedSayingWhichRightAndWhoGrantsIt() throws Exception {
    Runs runs = new Runs();
    Component c = sequence( handing( runs, false ) );
    assertFalse( c.executeAction() );
    assertTrue( runs.submitted.isEmpty() );
    String why = "Running a transformation or job from this action sequence needs the right to run pipelines (Execute). "
      + "An administrator can grant it in Users & Roles.";
    assertEquals( why, c.written.get( "kettle-execution-log" ) );
    assertEquals( "Finished (with errors)", c.written.get( "kettle-execution-status" ) );
    assertEquals( List.of( why ), c.errors );
  }

  @Test
  public void aFailedRunFailsTheSequence() throws Exception {
    Runs runs = new Runs();
    runs.end = PipelineRunState.FAILED;
    Component c = sequence( handing( runs, true ) );
    assertFalse( c.executeAction() );
    assertEquals( "Finished (with errors)", c.written.get( "kettle-execution-status" ) );
  }

  @Test
  public void aSequenceThatTakesRowsKeepsRunningHere() throws Exception {
    Component monitor = new Component( DEFINITION, STATUS_AND_LOG, null );
    monitor.inputs.put( "monitor-step", "Output" );
    assertTrue( monitor.takesRows() );
    for ( String rows : List.of( "transformation-output-rows", "transformation-output-error-rows", "transformation-output-rows-count",
      "transformation-output-error-rows-count" ) ) {
      assertTrue( rows, new Component( DEFINITION, Set.of( rows ), null ).takesRows() );
    }
    assertFalse( new Component( DEFINITION, STATUS_AND_LOG, null ).takesRows() );
  }

  @Test
  public void thePathComesFromTheFolderAndName() throws Exception {
    Component job = new Component( DEFINITION, STATUS_AND_LOG, null );
    job.inputs.put( "directory", "/public/etl/" );
    job.inputs.put( "job", "Nightly" );
    assertEquals( "/public/etl/Nightly.kjb", job.pipelinePath() );
    assertNull( new Component( DEFINITION, STATUS_AND_LOG, null ).pipelinePath() );
  }

  @Test
  public void aRunInsideTheServerIsRecorded() throws Exception {
    org.pentaho.platform.api.pipelines.IPipelineServerRuns serverRuns =
      org.mockito.Mockito.mock( org.pentaho.platform.api.pipelines.IPipelineServerRuns.class );
    org.pentaho.platform.api.engine.IPentahoObjectRegistration registration = org.pentaho.platform.engine.core.system.PentahoSystem
      .registerObject( serverRuns, org.pentaho.platform.api.pipelines.IPipelineServerRuns.class );
    try {
      Component job = new Component( DEFINITION, STATUS_AND_LOG, null );
      job.inputs.put( "directory", "/public/etl" );
      job.inputs.put( "job", "Nightly" );
      job.recordServerRun();
      org.mockito.Mockito.verify( serverRuns ).record( "action sequence", "/public/etl/Nightly.kjb" );
      Component monitor = new Component( DEFINITION, STATUS_AND_LOG, null );
      monitor.inputs.put( "monitor-step", "Output" );
      monitor.recordServerRun();
      org.mockito.Mockito.verify( serverRuns ).record( "action sequence, reading rows", "a file outside the repository" );
    } finally {
      registration.remove();
    }
  }
}
