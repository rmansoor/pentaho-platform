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

import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.pentaho.platform.api.engine.IAuthorizationPolicy;
import org.pentaho.platform.api.pipelines.IPipelineRunLogAccess;
import org.pentaho.platform.api.pipelines.IPipelineRunService;
import org.pentaho.platform.api.pipelines.PipelineRun;
import org.pentaho.platform.api.pipelines.PipelineRunControl;
import org.pentaho.platform.api.pipelines.PipelineRunOrigin;
import org.pentaho.platform.api.pipelines.PipelineRunRefused;
import org.pentaho.platform.api.pipelines.PipelineRunRequest;
import org.pentaho.platform.engine.core.system.PentahoSystem;

/**
 * Transformations and jobs that an action sequence runs with the Kettle component, handed to the run service (CWDI-326,
 * decided 2026-12-20). The sequence waits for the run and gets its status and log, as when it ran in the server.
 *
 * <p>Only while the server hands pipelines over ({@link PipelineRunSettings#useRunService()}). A sequence that takes rows
 * from the transformation keeps running it in the server (CWDI-331); the component decides that.
 *
 * <p>The person running the sequence needs the right to run pipelines, also for sequences that ran without it before.
 */
public class ActionSequenceRuns {
  private static final Log logger = LogFactory.getLog( ActionSequenceRuns.class );

  /** The right to run pipelines (Execute). */
  static final String EXECUTE = "org.pentaho.repository.execute";

  static final String NEEDS_RIGHT = "Running a transformation or job from this action sequence needs the right to run "
    + "pipelines (Execute). An administrator can grant it in Users & Roles.";
  static final String NO_SERVICE = "No place to run pipelines is set up on this server. Ask an administrator.";

  /** Kettle's own words for how a run ended, which sequences compare with. */
  static final String FINISHED = "Finished";
  static final String WITH_ERRORS = "Finished (with errors)";
  static final String STOPPED = "Stopped";

  /** The most log lines a sequence gets. */
  static final int LOG_LINES = 5000;
  /** How long one wait for the end lasts; the run's own limits end it in the end. */
  static final Duration STEP = Duration.ofSeconds( 30 );

  /** How the run ended, for the component's outputs. */
  public record Outcome( boolean succeeded, String status, String log ) {
  }

  private final PipelineRunSettings settings;
  private final Supplier<IPipelineRunService> service;
  private final Supplier<IPipelineRunLogAccess> logAccess;
  private final BooleanSupplier mayRun;

  public ActionSequenceRuns() {
    this( new PipelineRunSettings(), () -> PentahoSystem.get( IPipelineRunService.class ),
      () -> PentahoSystem.get( IPipelineRunLogAccess.class ), ActionSequenceRuns::mayRunPipelines );
  }

  public ActionSequenceRuns( PipelineRunSettings settings, Supplier<IPipelineRunService> service,
                      Supplier<IPipelineRunLogAccess> logAccess, BooleanSupplier mayRun ) {
    this.settings = settings;
    this.service = service;
    this.logAccess = logAccess;
    this.mayRun = mayRun;
  }

  /** Whether the component hands its transformation or job over. */
  public boolean handsOver() {
    return settings.useRunService();
  }

  /**
   * Runs the saved file on a worker as the current user and waits until it has ended.
   *
   * @param path the repository path of a .ktr or .kjb
   */
  public Outcome run( String path, Map<String, String> parameters, Map<String, String> variables, String[] arguments,
                      String logLevel ) {
    if ( !mayRun.getAsBoolean() ) {
      return refused( NEEDS_RIGHT );
    }
    IPipelineRunService runs = service.get();
    if ( runs == null ) {
      return refused( NO_SERVICE );
    }
    PipelineRun run;
    try {
      PipelineRunRequest.Builder b = PipelineRunRequest.ofFile( path, PipelineRunOrigin.ACTION )
        .requestId( UUID.randomUUID().toString() )
        .parameters( parameters == null ? Map.of() : parameters )
        .variables( variables == null ? Map.of() : variables )
        .arguments( arguments == null ? List.of() : Arrays.asList( arguments ) );
      if ( logLevel != null && !logLevel.isBlank() ) {
        b.logLevel( logLevel );
      }
      run = runs.submit( b.build() ).run();
    } catch ( PipelineRunRefused e ) {
      return refused( e.getKind() == PipelineRunRefused.Kind.NOT_ALLOWED ? NEEDS_RIGHT : e.getMessage() );
    } catch ( IllegalArgumentException e ) {
      return refused( "This action sequence names no saved transformation or job: " + path );
    }
    logger.info( "Action sequence: run " + run.id() + " of " + path + " is queued" );
    try {
      run = waitForEnd( runs, run );
    } catch ( InterruptedException e ) {
      Thread.currentThread().interrupt();
      runs.control( run.id(), PipelineRunControl.STOP );
      return new Outcome( false, STOPPED, "The action sequence stopped waiting, so run " + run.id() + " was stopped." );
    }
    return new Outcome( run.succeeded(), status( run ), log( runs, run ) );
  }

  private static PipelineRun waitForEnd( IPipelineRunService runs, PipelineRun run ) throws InterruptedException {
    PipelineRun now = run;
    while ( !now.state().hasEnded() ) {
      Optional<PipelineRun> seen = runs.await( now.id(), STEP );
      if ( seen.isEmpty() ) {
        // The run service no longer knows it: nobody can say how it ended.
        return new PipelineRun( now.id(), now.kind(), now.path(), now.name(), now.user(), now.origin(), now.originId(),
          org.pentaho.platform.api.pipelines.PipelineRunState.LOST, "lost", "The run service no longer knows this run.",
          now.errors(), now.exitStatus(), now.worker(), now.submitted(), now.started(), now.ended() );
      }
      now = seen.get();
    }
    return now;
  }

  /** Kettle's words, so sequences that compare the status go on working. */
  static String status( PipelineRun run ) {
    return switch ( run.state() ) {
      case FINISHED -> FINISHED;
      case STOPPED -> STOPPED;
      default -> WITH_ERRORS;
    };
  }

  /** The run's id and how it ended, then its log when the person may read it (the one rule, audited). */
  private String log( IPipelineRunService runs, PipelineRun run ) {
    StringBuilder out = new StringBuilder( "Run " + run.id() + " on a worker: " + run.state().name().toLowerCase( Locale.ROOT ) );
    if ( run.reason() != null && !run.reason().isBlank() ) {
      out.append( ". " ).append( run.reason() );
    }
    out.append( '\n' );
    IPipelineRunLogAccess access = logAccess.get();
    if ( access != null && access.openLog( run ) ) {
      for ( String line : runs.log( run.id(), LOG_LINES ) ) {
        out.append( line ).append( '\n' );
      }
    }
    return out.toString();
  }

  private static Outcome refused( String why ) {
    logger.warn( "Action sequence: " + why );
    return new Outcome( false, WITH_ERRORS, why );
  }

  private static boolean mayRunPipelines() {
    IAuthorizationPolicy policy = PentahoSystem.get( IAuthorizationPolicy.class );
    return policy != null && policy.isAllowed( EXECUTE );
  }
}
