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

import java.util.Map;

/**
 * Is told when a run ends ({@link PipelineRunRequest.Builder#onEnd}). Register it in {@code PentahoSystem} when the
 * server starts, always with the same {@link #id()}: the run stores only that id, and the listener may be called by a
 * server that has restarted since.
 */
public interface IPipelineRunEndListener {

  /** Unique among the listeners, and the same after a restart. */
  String id();

  /**
   * Called <b>at least once</b> for each run, also for one that ended while the server was down. It can be called again
   * for the same run, for example when it threw an exception or the server stopped during the call, so it must do its
   * work only once for each {@link PipelineRun#id()}. It runs on a thread of the service, without a user's session, and
   * should return soon.
   *
   * @param run     the run in its final state
   * @param context as given with the request
   */
  void runEnded( PipelineRun run, Map<String, String> context );
}
