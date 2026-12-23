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
import org.pentaho.platform.api.pipelines.PipelineRun;
import org.pentaho.platform.api.pipelines.PipelineRunRefused;
import org.pentaho.platform.api.scheduler2.IScheduler;
import org.pentaho.platform.engine.core.audit.AuditHelper;
import org.pentaho.platform.engine.core.audit.MessageTypes;
import org.pentaho.platform.util.ActionUtil;

import java.time.Duration;
import java.util.Map;

/**
 * What is kept about a scheduled pipeline run (CWDI-326): a log line and an audit record for every run that ended, was
 * refused or was skipped, and a note for the schedule's owner when it didn't end well. A failed run also sends the
 * scheduler's failure email, when that is switched on (scheduler.failure.email.enabled), as a run in the server does.
 */
class ScheduledRunRecords {
  private static final Log logger = LogFactory.getLog( ScheduledRunRecords.class );
  static final String OBJECT_TYPE = "scheduled pipeline run";

  /** One audit record. */
  interface Audit {
    void write( String runId, String user, String path, String lineage, String type, String schedule, String value, float seconds );
  }

  /** {@link ActionUtil#sendFailureEmail}. */
  interface FailureEmail {
    void send( Map<String, Object> schedule, Throwable cause );
  }

  private final Audit audit;
  private final ScheduleRunNotes notes;
  private final FailureEmail email;
  private final ScheduledRunRecipients recipients;

  ScheduledRunRecords() {
    this( ( runId, user, path, lineage, type, schedule, value, seconds ) ->
      AuditHelper.audit( runId, user, path, OBJECT_TYPE, lineage, type, schedule, value, seconds, null ), new ScheduleRunNotes(),
      ActionUtil::sendFailureEmail, new ScheduledRunRecipients() );
  }

  ScheduledRunRecords( Audit audit, ScheduleRunNotes notes, FailureEmail email, ScheduledRunRecipients recipients ) {
    this.audit = audit;
    this.notes = notes;
    this.email = email;
    this.recipients = recipients;
  }

  ScheduledRunRecipients recipients() {
    return recipients;
  }

  /** The reason in words, for the email. The same codes the console puts in words for the note. */
  private static final Map<String, String> REASONS = Map.ofEntries(
    Map.entry( "FAILED", "The run ended with errors." ),
    Map.entry( "STOPPED", "The run was stopped." ),
    Map.entry( "LOST", "The run was interrupted, because its worker stopped answering." ),
    Map.entry( "EXPIRED", "The run wasn't started, because no worker was free in time." ),
    Map.entry( "NOT_ALLOWED", "The run wasn't started: the schedule's owner needs the right to run transformations and jobs." ),
    Map.entry( "NOT_FOUND", "The run wasn't started: the file isn't there any more, or the schedule's owner may not read it." ),
    Map.entry( "REQUEST_ID_REUSED", "The run wasn't started: the request was used before." ),
    Map.entry( "INVALID", "The run wasn't started: the file can't run as it is. Check its connections." ),
    Map.entry( "TOO_MANY", "The run wasn't started: too many runs were waiting or running." ),
    Map.entry( "NOT_CONFIGURED", "The run wasn't started: no worker is set up on this server." ),
    Map.entry( "UNREACHABLE", "The run wasn't started: the server couldn't reach its workers." ),
    Map.entry( "APPROVAL_NEEDED", "The run wasn't started: the file needs an administrator's approval first." ) );

  /** Never fails the caller. Only words from here and the run's id: no text or value from the pipeline. */
  private void mail( Map<String, Object> to, String schedule, String code, String runId ) {
    Map<String, Object> mail = new java.util.HashMap<>( to );
    mail.put( "jobName", nonNull( schedule ) );
    email.send( mail, new IllegalStateException( REASONS.getOrDefault( code, "The run failed." ) + ( runId == null ? "" : " Run id: " + runId ) ) );
  }

  /** The current session is the owner's. */
  void refused( ScheduledPipeline pipeline, Map<String, Object> params, String user, PipelineRunRefused refused ) {
    String lineage = pipeline != null ? pipeline.lineage() : asText( params.get( IScheduler.RESERVEDMAPKEY_LINEAGE_ID ) );
    String schedule = pipeline != null ? pipeline.schedule() : asText( params.get( "jobName" ) );
    logger.error( "Schedule \"" + schedule + "\" of " + user + ": its pipeline wasn't run (" + refused.getKind() + "): " + refused.getMessage() );
    audit.write( "", user, pipeline == null ? OBJECT_TYPE : pipeline.path(), nonNull( lineage ), MessageTypes.INSTANCE_FAILED,
      nonNull( schedule ), refused.getKind().name(), 0 );
    notes.failed( lineage, refused.getKind().name(), null );
    mail( ScheduledRunRecipients.of( params ), schedule, refused.getKind().name(), null );
  }

  /** The current session is the owner's. */
  void skipped( ScheduledPipeline pipeline, String user, PipelineRun earlier ) {
    logger.warn( "Schedule \"" + pipeline.schedule() + "\" of " + user + ": skipped, because its run " + earlier.id()
      + " hasn't ended (" + earlier.state() + ")" );
    audit.write( earlier.id(), user, pipeline.path(), nonNull( pipeline.lineage() ), MessageTypes.CANCELLED, pipeline.schedule(),
      "SKIPPED: run " + earlier.id() + " hasn't ended", 0 );
    notes.skipped( pipeline.lineage(), earlier.id() );
  }

  /** The current session is the owner's. */
  void ended( PipelineRun run, Map<String, String> context ) {
    String schedule = context.get( ScheduledRunEndListener.SCHEDULE );
    String lineage = context.get( ScheduledRunEndListener.LINEAGE );
    float seconds = run.started() == null || run.ended() == null ? 0 : Duration.between( run.started(), run.ended() ).toMillis() / 1000f;
    String line = "Schedule \"" + schedule + "\" of " + run.user() + ": run " + run.id() + " of " + run.path();
    if ( run.succeeded() ) {
      logger.info( line + " ended well after " + seconds + " s" );
    } else {
      logger.error( line + " didn't end well: " + run.state() + ( run.reason() == null ? "" : ", " + run.reason() ) );
    }
    audit.write( run.id(), run.user(), nonNull( run.path() ), nonNull( lineage ),
      run.succeeded() ? MessageTypes.INSTANCE_END : MessageTypes.INSTANCE_FAILED, nonNull( schedule ), run.state().name(), seconds );
    if ( run.succeeded() ) {
      notes.endedWell( lineage, run.id() );
    } else {
      notes.failed( lineage, run.state().name(), run.id() );
      mail( recipients.now( context.get( ScheduledRunEndListener.RECIPIENTS ), lineage ), schedule, run.state().name(), run.id() );
    }
    recipients.delete( context.get( ScheduledRunEndListener.RECIPIENTS ) );
  }

  private static String asText( Object value ) {
    return value == null ? null : value.toString();
  }

  private static String nonNull( String value ) {
    return value == null ? "" : value;
  }
}
