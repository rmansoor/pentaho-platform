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
