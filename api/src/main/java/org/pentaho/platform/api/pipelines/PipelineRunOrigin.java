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
