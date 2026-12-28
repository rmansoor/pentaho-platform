/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package org.pentaho.platform.api.pipelines;

import java.time.Instant;

/**
 * A run as it was when asked for.
 *
 * @param id         stable and never used twice
 * @param path       the pipeline's repository path; null for content without one
 * @param name       the pipeline's name
 * @param user       who it runs as
 * @param reasonCode why it waits, or why it ended as it did, as a code a page can translate; null when there is
 *                   nothing to say
 * @param reason     the same as a sentence in English; null with {@code reasonCode}
 * @param errors     how many errors Kettle counted
 * @param exitStatus a job's exit status; null for a transformation and before the end
 * @param worker     the worker that has it, for people to read; null while it waits
 * @param started    when a worker started it; null while it waits
 * @param ended      null until it has ended
 */
public record PipelineRun( String id, PipelineKind kind, String path, String name, String user, PipelineRunOrigin origin,
                           String originId, PipelineRunState state, String reasonCode, String reason, long errors,
                           Integer exitStatus, String worker, Instant submitted, Instant started, Instant ended ) {

  /** Whether it ended, and ended well. */
  public boolean succeeded() {
    return state == PipelineRunState.FINISHED;
  }
}
