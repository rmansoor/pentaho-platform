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
import org.pentaho.platform.api.engine.IAuthorizationPolicy;
import org.pentaho.platform.api.engine.IPentahoSession;
import org.pentaho.platform.api.pipelines.IPipelineRunService;
import org.pentaho.platform.api.pipelines.PipelineRun;
import org.pentaho.platform.engine.core.audit.AuditHelper;
import org.pentaho.platform.engine.core.audit.MessageTypes;
import org.pentaho.platform.engine.core.system.PentahoSessionHolder;
import org.pentaho.platform.engine.core.system.PentahoSystem;
import org.pentaho.platform.security.policy.rolebased.actions.AdministerSecurityAction;

import java.util.List;
import java.util.Optional;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

/**
 * The one place that decides who may read the log of a pipeline run (CWDI-326): administrators, and the person who
 * started it. For a schedule that is its owner, whom the run belongs to. Every read by somebody who isn't an
 * administrator is audited. Whatever shows a log to people gets it here, never from {@link IPipelineRunService#log}.
 *
 * <p>A log is text written by a pipeline: show it as text, never as HTML.
 */
public class PipelineRunLogs {
  private static final Log logger = LogFactory.getLog( PipelineRunLogs.class );
  static final String OBJECT_TYPE = "pipeline run log";
  /** The most lines given at once. */
  static final int MOST_LINES = 5000;

  /** The audit record of one read. */
  interface Audit {
    void read( PipelineRun run, String reader );
  }

  private final Supplier<String> user;
  private final BooleanSupplier administrator;
  private final Audit audit;

  public PipelineRunLogs() {
    this( () -> {
      IPentahoSession session = PentahoSessionHolder.getSession();
      return session == null || !session.isAuthenticated() ? null : session.getName();
    }, () -> {
      IAuthorizationPolicy policy = PentahoSystem.get( IAuthorizationPolicy.class );
      return policy != null && policy.isAllowed( AdministerSecurityAction.NAME );
    }, ( run, reader ) -> AuditHelper.audit( run.id(), reader, run.path() == null ? OBJECT_TYPE : run.path(), OBJECT_TYPE, run.id(),
      MessageTypes.EXECUTION, "read", run.origin().name(), 0, null ) );
  }

  PipelineRunLogs( Supplier<String> user, BooleanSupplier administrator, Audit audit ) {
    this.user = user;
    this.administrator = administrator;
    this.audit = audit;
  }

  /**
   * The last lines of a run's log, at most {@code lines} and never more than {@link #MOST_LINES}. Empty when there is no
   * such run or the current user may not read its log; the answer doesn't tell which.
   */
  public Optional<List<String>> read( IPipelineRunService runs, String runId, int lines ) {
    Optional<PipelineRun> found = runs.get( runId );
    String reader = user.get();
    if ( found.isEmpty() || reader == null || reader.isEmpty() ) {
      return Optional.empty();
    }
    PipelineRun run = found.get();
    if ( !administrator.getAsBoolean() ) {
      if ( !reader.equals( run.user() ) ) {
        // the service should have hidden the run already
        logger.warn( "The log of run " + run.id() + " was refused to " + reader + ", who didn't start it" );
        return Optional.empty();
      }
      audit.read( run, reader );
    }
    return Optional.of( List.copyOf( runs.log( run.id(), Math.max( 1, Math.min( lines, MOST_LINES ) ) ) ) );
  }
}
