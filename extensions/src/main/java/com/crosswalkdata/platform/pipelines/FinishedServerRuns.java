/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.platform.pipelines;

import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.pentaho.di.core.logging.KettleLogStore;
import org.pentaho.di.job.Job;
import org.pentaho.di.trans.Trans;
import org.pentaho.di.www.CarteObjectEntry;
import org.pentaho.di.www.CarteSingleton;
import org.pentaho.di.www.JobMap;
import org.pentaho.di.www.TransformationMap;

import java.lang.reflect.Field;
import java.util.function.Supplier;

/**
 * Takes a pipeline run inside the server out of the embedded Carte's maps once it has finished (CWBA-1194).
 *
 * <p>The PDI plugin's action adds every job and transformation it runs to Carte's maps, so it shows on
 * {@code /kettle/status}, and nothing takes it out again. Each finished scheduled run kept its job, its metadata and its
 * log lines until the server stopped: about 400 KB a run, a 4 GB heap full after some 10,000 runs. The scheduler calls
 * the action and waits for it, collecting its log, so when the call returns the run is over and can go.
 *
 * <p>The action keeps its run in the fields {@code localJob} and {@code localTrans}, which it doesn't publish; they are
 * read by name. Only that run's own entry is removed, and only once its engine has finished. Nothing here ever fails the
 * schedule's run.
 */
public final class FinishedServerRuns {
  private static final Log logger = LogFactory.getLog( FinishedServerRuns.class );

  static final String JOB_FIELD = "localJob";
  static final String TRANS_FIELD = "localTrans";

  private FinishedServerRuns() {
  }

  /** Removes the action's finished run from the server's Carte maps. */
  public static void release( Object action ) {
    release( action, () -> CarteSingleton.getInstance().getJobMap(),
      () -> CarteSingleton.getInstance().getTransformationMap() );
  }

  /**
   * Removes the action's finished job or transformation from the given maps, and its lines from the central log store.
   * The maps are asked for only when the action ran something.
   *
   * @return how many entries were removed
   */
  static int release( Object action, Supplier<JobMap> jobs, Supplier<TransformationMap> transformations ) {
    if ( action == null ) {
      return 0;
    }
    int removed = 0;
    try {
      Job job = field( action, JOB_FIELD, Job.class );
      if ( job != null && job.isFinished() ) {
        JobMap map = jobs.get();
        for ( CarteObjectEntry entry : map.getJobObjects() ) {
          if ( map.getJob( entry ) == job ) {
            KettleLogStore.discardLines( job.getLogChannelId(), true );
            map.removeJob( entry );
            removed++;
            break;
          }
        }
      }
      Trans trans = field( action, TRANS_FIELD, Trans.class );
      if ( trans != null && trans.isFinished() ) {
        TransformationMap map = transformations.get();
        for ( CarteObjectEntry entry : map.getTransformationObjects() ) {
          if ( map.getTransformation( entry ) == trans ) {
            KettleLogStore.discardLines( trans.getLogChannelId(), true );
            map.removeTransformation( entry );
            removed++;
            break;
          }
        }
      }
    } catch ( RuntimeException | LinkageError e ) {
      logger.warn( "A finished pipeline run couldn't be removed from the server's run list: " + e );
    }
    return removed;
  }

  private static <T> T field( Object action, String name, Class<T> type ) {
    for ( Class<?> c = action.getClass(); c != null && c != Object.class; c = c.getSuperclass() ) {
      try {
        Field f = c.getDeclaredField( name );
        if ( !type.isAssignableFrom( f.getType() ) ) {
          return null;
        }
        f.setAccessible( true );
        return type.cast( f.get( action ) );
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
