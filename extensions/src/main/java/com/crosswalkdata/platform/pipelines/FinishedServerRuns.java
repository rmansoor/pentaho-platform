/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.platform.pipelines;

import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;

import java.lang.reflect.Field;

/**
 * Takes a pipeline run inside the server out of the embedded Carte's maps once it has finished (CWBA-1194).
 *
 * <p>The PDI plugin's action adds every job and transformation it runs to Carte's maps, so it shows on
 * {@code /kettle/status}, and nothing takes it out again. Each finished scheduled run kept its job, its metadata and its
 * log lines until the server stopped: about 400 KB a run, a 4 GB heap full after some 10,000 runs. The scheduler calls
 * the action and waits for it, collecting its log, so when the call returns the run is over and can go.
 *
 * <p>The action keeps its run in the fields {@code localJob} and {@code localTrans}, which it doesn't publish; they are
 * read by name. The engine's own objects are handled by the Pipelines runtime plugin ({@link PipelinesRuntime}, which
 * keeps the server's Carte runs since CWBA-885), so this class uses no engine class (CWBA-1030). Nothing here ever
 * fails the schedule's run.
 */
public final class FinishedServerRuns {
  private static final Log logger = LogFactory.getLog( FinishedServerRuns.class );

  static final String JOB_FIELD = "localJob";
  static final String TRANS_FIELD = "localTrans";

  /** Removes a finished job and transformation from the server's run list; returns how many entries went. */
  @FunctionalInterface
  public interface Release {
    int release( Object job, Object trans );
  }

  private FinishedServerRuns() {
  }

  /** Removes the action's finished run from the server's Carte maps. */
  public static void release( Object action ) {
    release( action, ( job, trans ) -> {
      PipelinesRuntime runtime = PipelinesRuntime.get();
      return runtime == null ? 0 : runtime.releaseFinished( job, trans );
    } );
  }

  /** @return how many entries were removed; the release isn't called when the action ran nothing */
  static int release( Object action, Release release ) {
    if ( action == null ) {
      return 0;
    }
    try {
      Object job = field( action, JOB_FIELD );
      Object trans = field( action, TRANS_FIELD );
      return job == null && trans == null ? 0 : release.release( job, trans );
    } catch ( RuntimeException | LinkageError e ) {
      logger.warn( "A finished pipeline run couldn't be removed from the server's run list: " + e );
      return 0;
    }
  }

  private static Object field( Object action, String name ) {
    for ( Class<?> c = action.getClass(); c != null && c != Object.class; c = c.getSuperclass() ) {
      try {
        Field f = c.getDeclaredField( name );
        f.setAccessible( true );
        return f.get( action );
      } catch ( NoSuchFieldException e ) {
        // look in the superclass
      } catch ( ReflectiveOperationException | RuntimeException e ) {
        logger.debug( "The run of " + action.getClass().getName() + " can't be read: " + e );
        return null;
      }
    }
    return null;
  }
}
