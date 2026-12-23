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

import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.pentaho.platform.action.ActionInvokeStatus;
import org.pentaho.platform.api.action.IAction;
import org.pentaho.platform.api.action.IActionInvokeStatus;
import org.pentaho.platform.api.action.IActionInvoker;
import org.pentaho.platform.api.engine.ISecurityHelper;
import org.pentaho.platform.api.pipelines.IPipelineRunService;
import org.pentaho.platform.api.pipelines.IPipelineServerRuns;
import org.pentaho.platform.api.pipelines.PipelineRunRefused;
import org.pentaho.platform.api.pipelines.PipelineRunSubmission;
import org.pentaho.platform.api.scheduler2.IScheduler;
import org.pentaho.platform.engine.core.system.PentahoSystem;
import org.pentaho.platform.engine.security.SecurityHelper;

import java.util.Map;
import java.util.concurrent.Callable;
import java.util.function.Supplier;

/**
 * Hands the transformations and jobs of schedules, Run in background included, to the pipeline run service (CWDI-326)
 * and passes every other action on. The scheduler's thread is free as soon as the run is queued;
 * {@link ScheduledRunEndListener} records how it ended.
 *
 * <p>While {@link PipelineRunSettings#useRunService()} is off, everything is passed on as it is: same arguments, same
 * status object or exception, nothing else done. While it is on, a pipeline never runs in the server instead: without a
 * run service, or when the service refuses it, the schedule's run fails with the reason.
 *
 * <p>While an earlier run of the same schedule hasn't ended, the new one is skipped and the schedule goes on. A run that
 * waited too long has ended ({@link org.pentaho.platform.api.pipelines.PipelineRunState#EXPIRED}), so the next due time
 * runs again.
 */
public class PipelineActionInvoker implements IActionInvoker {
  private static final Log logger = LogFactory.getLog( PipelineActionInvoker.class );

  private final IActionInvoker delegate;
  private final PipelineRunSettings settings;
  private final Supplier<IPipelineRunService> service;
  private final ScheduledRunRecords records;

  public PipelineActionInvoker( IActionInvoker delegate ) {
    this( delegate, new PipelineRunSettings(), () -> PentahoSystem.get( IPipelineRunService.class ), new ScheduledRunRecords() );
  }

  PipelineActionInvoker( IActionInvoker delegate, PipelineRunSettings settings, Supplier<IPipelineRunService> service,
                         ScheduledRunRecords records ) {
    this.delegate = delegate;
    this.settings = settings;
    this.service = service;
    this.records = records;
  }

  @Override
  public IActionInvokeStatus invokeAction( IAction action, String user, Map<String, Object> params ) throws Exception {
    if ( params == null || !isPipeline( action ) ) {
      return delegate.invokeAction( action, user, params );
    }
    if ( !settings.useRunService() ) {
      // CWDI-327: runs inside the server are allowed, and each one is recorded
      recordServerRun( user, params );
      return delegate.invokeAction( action, user, params );
    }
    ActionInvokeStatus status = new ActionInvokeStatus();
    status.setStreamProvider( params.get( IScheduler.RESERVEDMAPKEY_STREAMPROVIDER ) );
    try {
      asUser( user, () -> {
        handOver( user, params );
        return null;
      } );
      status.setExecutionStatus( true );
    } catch ( Exception e ) {
      // the scheduler fails the schedule's run with this, and logs it
      status.setThrowable( e );
      status.setExecutionStatus( false );
    }
    return status;
  }

  private static void recordServerRun( String user, Map<String, Object> params ) {
    try {
      IPipelineServerRuns serverRuns = PentahoSystem.get( IPipelineServerRuns.class );
      if ( serverRuns != null ) {
        String path = ScheduledPipeline.of( params ).path();
        asUser( user, () -> {
          serverRuns.record( "schedule", path );
          return null;
        } );
      }
    } catch ( Exception e ) {
      logger.warn( "A scheduled pipeline run inside this server couldn't be recorded: " + e.getMessage() );
    }
  }

  private void handOver( String user, Map<String, Object> params ) throws PipelineRunRefused {
    ScheduledPipeline pipeline = null;
    try {
      pipeline = ScheduledPipeline.of( params );
      IPipelineRunService runs = service.get();
      if ( runs == null ) {
        throw new PipelineRunRefused( PipelineRunRefused.Kind.NOT_CONFIGURED, "No place to run pipelines is set up on this server." );
      }
      PipelineRunSubmission submission = submit( runs, pipeline );
      if ( submission.outcome() == PipelineRunSubmission.Outcome.SKIPPED ) {
        records.skipped( pipeline, user, submission.run() );
      } else if ( submission.outcome() == PipelineRunSubmission.Outcome.REPEATED ) {
        // the scheduler ran this due time again (its first server died): the run from then goes on
        logger.info( "Schedule \"" + pipeline.schedule() + "\" of " + user + ": run " + submission.run().id() + " of "
          + pipeline.path() + " was already queued for this due time" );
      } else {
        logger.info( "Schedule \"" + pipeline.schedule() + "\" of " + user + ": run " + submission.run().id() + " of "
          + pipeline.path() + " is queued" );
      }
    } catch ( IllegalArgumentException e ) {
      PipelineRunRefused refused = new PipelineRunRefused( PipelineRunRefused.Kind.INVALID, "The schedule can't run: " + e.getMessage() + ".", e );
      records.refused( pipeline, params, user, refused );
      throw refused;
    } catch ( PipelineRunRefused e ) {
      records.refused( pipeline, params, user, e );
      throw e;
    }
  }

  /** Keeps who to email before the run is queued, because it could end before this returns. */
  private PipelineRunSubmission submit( IPipelineRunService runs, ScheduledPipeline pipeline ) throws PipelineRunRefused {
    String kept = records.recipients().keep( pipeline.params() );
    boolean queued = false;
    try {
      PipelineRunSubmission submission = runs.submit( pipeline.request( settings.overlappingScheduleRuns(), kept ) );
      queued = submission.outcome() == PipelineRunSubmission.Outcome.QUEUED;
      return submission;
    } finally {
      if ( !queued ) {
        records.recipients().delete( kept );
      }
    }
  }

  private static boolean isPipeline( IAction action ) {
    return action != null && ScheduledPipeline.ACTION.equals( action.getClass().getName() );
  }

  /** In a session of the schedule's owner, as the scheduler's invoker runs an action. */
  static <T> T asUser( String user, Callable<T> work ) throws Exception {
    ISecurityHelper security = SecurityHelper.getInstance();
    return user == null || user.isEmpty() || "system session".equals( user )
      ? security.runAsAnonymous( work ) : security.runAsUser( user, work );
  }

  @Override
  public boolean isSupportedAction( IAction action ) {
    return delegate.isSupportedAction( action );
  }
}
