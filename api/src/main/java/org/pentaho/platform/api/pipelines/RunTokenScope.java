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

/** What a run's token can be good for. One scope never implies another. */
public enum RunTokenScope {
  /** Fetch a pipeline that the run calls. */
  PIPELINES,
  /** Read and write files in the repository and the server's shared folders. */
  FILES,
  /** Read and write file storage through the server's VFS connections. */
  STORAGE,
  /** Send the rows of a preview. */
  ROWS
}
