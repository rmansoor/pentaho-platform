/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package org.pentaho.platform.api.pipelines;

/** What started a run. Limits can differ by origin, and lists show it. */
public enum PipelineRunOrigin {
  /** The pipeline designer, previews included. */
  DESIGNER,
  SCHEDULE,
  /** An action sequence. */
  ACTION,
  /** "Run" on a file. */
  RUN_NOW,
  SPOON,
  API
}
