/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package org.pentaho.platform.api.pipelines;

/**
 * What a run on a worker will probably take (CWDI-369), from the run service's history: numbers only, for a page to
 * put in words. Never a promise.
 *
 * @param usualMs      how long the pipeline's last runs usually took (the median); null until enough runs ended
 * @param slowMs       how long a slow run of it took (the 90th percentile); null with {@code usualMs}
 * @param basedOnRuns  how many runs {@code usualMs} comes from; 0 without them
 * @param waitMinMs    while it waits for a worker: the low end of the probable wait; null when it doesn't wait or
 *                     nothing is known
 * @param waitMaxMs    the high end; null when work ahead of it has no history, so the high end is open
 * @param unknownAhead how many runs ahead of it have no history
 */
public record PipelineRunEstimate( Long usualMs, Long slowMs, int basedOnRuns, Long waitMinMs, Long waitMaxMs,
                                   int unknownAhead ) {

  public PipelineRunEstimate {
    if ( usualMs != null && usualMs < 0 || slowMs != null && slowMs < 0 || waitMinMs != null && waitMinMs < 0
      || waitMaxMs != null && waitMaxMs < 0 || basedOnRuns < 0 || unknownAhead < 0 ) {
      throw new IllegalArgumentException( "an estimate is never negative" );
    }
  }

  /** Whether there is anything to say. */
  public boolean isEmpty() {
    return usualMs == null && waitMinMs == null && waitMaxMs == null;
  }
}
