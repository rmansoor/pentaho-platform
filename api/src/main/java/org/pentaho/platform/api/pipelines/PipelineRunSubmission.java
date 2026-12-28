/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package org.pentaho.platform.api.pipelines;

/**
 * What {@link IPipelineRunService#submit} did.
 *
 * @param run     the new run, or the earlier one that stands in for it
 * @param outcome which of the two, and why
 */
public record PipelineRunSubmission( PipelineRun run, Outcome outcome ) {

  public enum Outcome {
    /** A new run is queued. */
    QUEUED,
    /** The same {@link PipelineRunRequest#requestId()} was submitted before; this is that run. */
    REPEATED,
    /**
     * Nothing is queued, because an earlier run hasn't ended ({@link PipelineRunRequest#skipIfUnfinished()}); this is
     * that run. The end listener of the skipped request isn't called.
     */
    SKIPPED
  }
}
