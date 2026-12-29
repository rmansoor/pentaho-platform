/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.platform.pipelines;

import org.junit.BeforeClass;
import org.junit.Test;
import org.pentaho.di.core.logging.KettleLogStore;
import org.pentaho.di.job.Job;
import org.pentaho.di.job.JobConfiguration;
import org.pentaho.di.trans.Trans;
import org.pentaho.di.trans.TransConfiguration;
import org.pentaho.di.www.JobMap;
import org.pentaho.di.www.TransformationMap;
import org.pentaho.platform.plugin.kettle.PdiAction;
import org.pentaho.platform.web.http.api.resources.PdiJobEntriesResource;

import java.util.UUID;
import java.util.function.Supplier;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** CWBA-1194: a finished in-server run leaves the embedded Carte's maps. */
public class FinishedServerRunsTest {

  private final JobMap jobs = new JobMap();
  private final TransformationMap transformations = new TransformationMap();

  @BeforeClass
  public static void logStore() {
    KettleLogStore.init();
  }

  private static Job job( boolean finished ) {
    Job job = mock( Job.class );
    when( job.isFinished() ).thenReturn( finished );
    when( job.getLogChannelId() ).thenReturn( UUID.randomUUID().toString() );
    return job;
  }

  private static Trans trans( boolean finished ) {
    Trans trans = mock( Trans.class );
    when( trans.isFinished() ).thenReturn( finished );
    when( trans.getLogChannelId() ).thenReturn( UUID.randomUUID().toString() );
    return trans;
  }

  /** As the PDI plugin's action does: the run goes into Carte's map under a new id. */
  private PdiAction ranJob( Job job ) {
    PdiAction action = new PdiAction();
    action.localJob = job;
    jobs.addJob( "load", UUID.randomUUID().toString(), job, mock( JobConfiguration.class ) );
    return action;
  }

  private PdiAction ranTrans( Trans trans ) {
    PdiAction action = new PdiAction();
    action.localTrans = trans;
    transformations.addTransformation( "load", UUID.randomUUID().toString(), trans, mock( TransConfiguration.class ) );
    return action;
  }

  private int release( Object action ) {
    return FinishedServerRuns.release( action,
      ( job, trans ) -> PdiJobEntriesResource.releaseFinished( job, trans, () -> jobs, () -> transformations ) );
  }

  @Test
  public void manyScheduledRunsLeaveTheMapsEmpty() {
    int n = 10_000;
    for ( int i = 0; i < n; i++ ) {
      PdiAction action = i % 2 == 0 ? ranJob( job( true ) ) : ranTrans( trans( true ) );
      assertEquals( 1, release( action ) );
    }
    assertTrue( jobs.getJobObjects().isEmpty() );
    assertTrue( transformations.getTransformationObjects().isEmpty() );
  }

  @Test
  public void onlyTheActionsOwnRunIsRemoved() {
    Job other = job( true );
    ranJob( other );
    PdiAction mine = ranJob( job( true ) );
    assertEquals( 1, release( mine ) );
    assertEquals( 1, jobs.getJobObjects().size() );
    assertSame( other, jobs.getJob( jobs.getJobObjects().get( 0 ) ) );
  }

  @Test
  public void aRunThatHasNotFinishedStays() {
    PdiAction running = ranJob( job( false ) );
    assertEquals( 0, release( running ) );
    assertEquals( 1, jobs.getJobObjects().size() );
  }

  @Test
  public void anActionThatRanNothingDoesNotTouchCarte() {
    Supplier<JobMap> never = () -> {
      throw new AssertionError( "Carte asked for nothing" );
    };
    Supplier<TransformationMap> neverT = () -> {
      throw new AssertionError( "Carte asked for nothing" );
    };
    FinishedServerRuns.Release carte = ( job, trans ) -> PdiJobEntriesResource.releaseFinished( job, trans, never, neverT );
    assertEquals( 0, FinishedServerRuns.release( new PdiAction(), carte ) );
    assertEquals( 0, FinishedServerRuns.release( new Object(), carte ) );
    assertEquals( 0, FinishedServerRuns.release( null, carte ) );
  }
}
