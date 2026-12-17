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

import java.time.Duration;
import java.util.List;
import java.util.Optional;

/**
 * Runs pipelines (PDI transformations and jobs) for every part of the server: the designer, schedules, action
 * sequences, "Run now", Spoon and the API. A run goes to a worker; callers don't choose or know which. One
 * implementation registers itself in {@code PentahoSystem}; get it with
 * {@code PentahoSystem.get( IPipelineRunService.class )}. When there is none, pipelines can't run: callers say so and
 * don't run them another way.
 *
 * <h2>Whose run it is</h2>
 * Every method acts for <b>the current user</b> of the session; there is no user parameter. A schedule calls it while
 * running as its owner. The user needs the right to run pipelines and the right to read the file, and connections and
 * the pipelines it calls are looked up as that user. These rights are checked again when a worker fetches something
 * for the run, so a right withdrawn meanwhile ends the run.
 *
 * <h2>What runs</h2>
 * The version that is saved at the moment of {@link #submit}, or the content in the request. Later changes don't reach
 * a run that waits.
 *
 * <h2>Waiting</h2>
 * A run waits while no suitable worker is free or connected. {@link PipelineRun#reason()} says why at any time. After
 * the waiting limit it ends as {@link PipelineRunState#EXPIRED}. It is never moved to the server instead.
 *
 * <p>The service is thread-safe. No message, log line or returned value holds a password or a parameter's value.
 */
public interface IPipelineRunService {

  /**
   * Checks the pipeline and queues its run. Returns as soon as the run is queued.
   *
   * @throws PipelineRunRefused when it can't run; nothing was queued then
   */
  PipelineRun submit( PipelineRunRequest request ) throws PipelineRunRefused;

  /**
   * The run as it is now. Administrators see every run, others their own. Empty for a run that isn't there, isn't kept
   * any more, or belongs to somebody else: the answer doesn't tell which.
   */
  Optional<PipelineRun> get( String runId );

  /**
   * As {@link #get}, but waits until the run ends, at most {@code atMost}; then returns it as it is. It holds the
   * calling thread, so use it only where a person waits for the result. Schedules use
   * {@link PipelineRunRequest.Builder#onEnd} instead.
   */
  Optional<PipelineRun> await( String runId, Duration atMost ) throws InterruptedException;

  /**
   * The current user's runs from this origin that haven't ended, oldest first. A schedule asks this before it starts
   * again.
   *
   * @param originId as given in {@link PipelineRunRequest#originId()}
   */
  List<PipelineRun> unfinished( PipelineRunOrigin origin, String originId );

  /**
   * Asks the worker to stop, pause or resume the run. Returns before that has happened; {@link #get} shows it. Stopping
   * a run that waits takes it out of the queue, and stopping one that stops already changes nothing.
   *
   * @return false when the run has ended, isn't there or isn't the user's, or can't do this (a job can't be paused)
   */
  boolean control( String runId, PipelineRunControl control );

  /** The last lines of the run's log, at most {@code lastLines}; empty when there are none or {@link #get} is empty. */
  List<String> log( String runId, int lastLines );

  /** Whether pipelines can run here now, and if not, why. Cheap enough to ask for each page. */
  PipelineRunsStatus status();
}
