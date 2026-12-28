/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package org.pentaho.platform.api.pipelines;

/** What can be asked of a run ({@link IPipelineRunService#control}). */
public enum PipelineRunControl {
  STOP,
  /** Stops reading, and lets the rows already read go through. Transformations only. */
  STOP_INPUT,
  /** Transformations only. */
  PAUSE,
  RESUME
}
