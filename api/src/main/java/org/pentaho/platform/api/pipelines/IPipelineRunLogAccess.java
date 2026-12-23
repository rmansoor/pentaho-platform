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

package org.pentaho.platform.api.pipelines;

/**
 * The one rule for reading a run's log: the person who started the run may, and administrators may. A schedule's run
 * belongs to the schedule's owner. The platform implements it; get it with
 * {@code PentahoSystem.get( IPipelineRunLogAccess.class )}.
 *
 * <p>Whatever shows a log to people asks here first: once each time somebody opens or refreshes a log, or opens a live
 * one, not for each line. Without an implementation no log is shown.
 */
public interface IPipelineRunLogAccess {

  /**
   * Whether the current user may read the log of this run now. When it answers true, it has already written the audit
   * record of the read, for administrators too, so ask only when the log is about to be sent. When that record can't be
   * written, it answers false.
   */
  boolean openLog( PipelineRun run );
}
