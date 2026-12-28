/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package org.pentaho.platform.api.pipelines;

/** Where a run is. {@link #hasEnded()} tells the final states; a run in one never changes again. */
public enum PipelineRunState {
  /** In the queue: no suitable worker is free or connected, or the run hasn't been given to one yet. */
  WAITING( false ),
  /** A worker has it and loads it. */
  PREPARING( false ),
  RUNNING( false ),
  PAUSED( false ),
  /** Somebody stopped it, and steps finish what they are in the middle of. */
  STOPPING( false ),
  /** Ended without errors. */
  FINISHED( true ),
  /** Ended with errors, or couldn't be loaded. */
  FAILED( true ),
  /** Stopped by a person or at a limit. */
  STOPPED( true ),
  /** Its worker went away, so nobody knows how far it got. */
  LOST( true ),
  /** Waited longer than it may, and never started. */
  EXPIRED( true );

  private final boolean ended;

  PipelineRunState( boolean ended ) {
    this.ended = ended;
  }

  public boolean hasEnded() {
    return ended;
  }
}
