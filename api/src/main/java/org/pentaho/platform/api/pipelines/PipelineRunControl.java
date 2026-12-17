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

/** What can be asked of a run ({@link IPipelineRunService#control}). */
public enum PipelineRunControl {
  STOP,
  /** Stops reading, and lets the rows already read go through. Transformations only. */
  STOP_INPUT,
  /** Transformations only. */
  PAUSE,
  RESUME
}
