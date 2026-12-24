/* Copyright (c) 2026 CrossWalk Data. All rights reserved. */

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
