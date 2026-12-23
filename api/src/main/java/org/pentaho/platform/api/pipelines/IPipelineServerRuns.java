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
 * Whether transformations and jobs may still run inside this server, or only on workers through
 * {@link IPipelineRunService} (CWDI-327). One switch, set by an administrator; while it is on, every run inside the server
 * is recorded with {@link #record}.
 * <p>
 * The pipeline designer asks it for its default, so it follows the same switch as schedules, "Run", action sequences
 * and Spoon.
 */
public interface IPipelineServerRuns {

  /** Whether pipelines may run inside this server. When not, they go to workers, or are refused in words. */
  boolean allowed();

  /**
   * Whether the switch was set, by an administrator or in pentaho.xml. A server upgraded without it allows runs inside
   * the server, as before, and says so until it is set.
   */
  boolean decided();

  /**
   * Records one run inside this server: in the server log and as an audit record.
   *
   * @param way  how it was started, such as "schedule", "run", "action sequence", "spoon" or "designer"
   * @param path the repository path of the transformation or job, or a name when it has none
   */
  void record( String way, String path );
}
