/*! ******************************************************************************
 *
 * Pentaho
 *
 * Copyright (C) 2024 - 2026 by Pentaho Canada Inc. : http://www.pentaho.com
 *
 * Use of this software is governed by the Business Source License included
 * in the LICENSE.TXT file.
 *
 * Change Date: 2030-06-15
 ******************************************************************************/

package org.pentaho.platform.web.http.api.resources;

import org.junit.Before;
import org.junit.Test;
import org.mockito.ArgumentCaptor;
import org.pentaho.platform.api.scheduler2.IBackgroundExecutionStreamProvider;
import org.pentaho.platform.api.scheduler2.ICloudOutputTarget;
import org.pentaho.platform.api.scheduler2.IJob;
import org.pentaho.platform.api.scheduler2.IJobTrigger;
import org.pentaho.platform.api.scheduler2.IScheduler;
import org.pentaho.platform.api.scheduler2.JobState;
import org.pentaho.platform.web.http.filters.ScheduleOutputFolderFilter;

import java.util.HashMap;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.fail;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** CWBA-377: handing over a schedule whose output goes to a cloud connection keeps the target, checked for the new owner. */
public class CloudOwnerChangeTest {
  private final IScheduler scheduler = mock( IScheduler.class );
  private final ICloudOutputTarget target = mock( ICloudOutputTarget.class );
  private final IJob job = mock( IJob.class );
  private final IJobTrigger trigger = mock( IJobTrigger.class );
  private boolean mayCreate = true;

  private ScheduleOwnerResource resource() {
    return new ScheduleOwnerResource( new ScheduleOwnerResource.Platform() {
      public String currentUser() {
        return "admin";
      }

      public boolean isAdministrator() {
        return true;
      }

      public boolean userExists( String user ) {
        return true;
      }

      public ScheduleOutputFolderFilter.Folder folder( String path, String user ) {
        return ScheduleOutputFolderFilter.Folder.WRITABLE;
      }

      public IScheduler scheduler() {
        return scheduler;
      }

      @Override
      public boolean canCreateContent( String user ) {
        return mayCreate;
      }

      @Override
      public ICloudOutputTarget cloudOutput() {
        return target;
      }
    } );
  }

  @Before
  public void setUp() throws Exception {
    Map<String, Object> params = new HashMap<>();
    params.put( IScheduler.RESERVEDMAPKEY_STREAMPROVIDER, new CloudOutputStreamProvider( "/public/Sales.prpt",
      "/home/suzy/Sales.*", true, null, "c1", "reports", "Sales" ) );
    params.put( CloudSchedules.ACTION_ID, "prpt.backgroundExecution" );
    params.put( CloudSchedules.ACTION_USER, "suzy" );
    when( job.getJobParams() ).thenReturn( params );
    when( job.getJobName() ).thenReturn( "Sales" );
    when( job.getJobId() ).thenReturn( "suzy\tSales\t1" );
    when( job.getUserName() ).thenReturn( "suzy" );
    when( job.getJobTrigger() ).thenReturn( trigger );
    when( job.getState() ).thenReturn( JobState.PAUSED );
    when( scheduler.getJob( "suzy\tSales\t1" ) ).thenReturn( job );
    when( target.check( anyString(), anyString(), anyString() ) ).thenReturn( ICloudOutputTarget.Check.OK );
    IJob copy = mock( IJob.class );
    when( copy.getJobId() ).thenReturn( "tiffany\tSales\t2" );
    when( scheduler.createJob( anyString(), anyString(), anyMap(), any( IJobTrigger.class ), any() ) ).thenReturn( copy );
  }

  @Test
  public void theCopyKeepsTheCloudTargetAndTriggerAndTheOldOneGoesLast() throws Exception {
    assertEquals( "tiffany\tSales\t2", resource().changeOwner( "suzy\tSales\t1", "tiffany" ) );

    verify( target ).check( "c1", "reports", "tiffany" );
    ArgumentCaptor<IBackgroundExecutionStreamProvider> provider = ArgumentCaptor.forClass( IBackgroundExecutionStreamProvider.class );
    @SuppressWarnings( "unchecked" )
    ArgumentCaptor<Map<String, Object>> params = ArgumentCaptor.forClass( Map.class );
    verify( scheduler ).createJob( eq( "Sales" ), eq( "prpt.backgroundExecution" ), params.capture(), eq( trigger ), provider.capture() );
    assertEquals( "tiffany", params.getValue().get( CloudSchedules.ACTION_USER ) );
    CloudOutputStreamProvider cloud = (CloudOutputStreamProvider) provider.getValue();
    assertEquals( "cloud:c1/reports", cloud.getTarget() );
    assertEquals( "/home/tiffany/Sales.*", cloud.getOutputPath() );
    var order = inOrder( scheduler );
    order.verify( scheduler ).pauseJob( "tiffany\tSales\t2" );
    order.verify( scheduler ).removeJob( "suzy\tSales\t1" );
    // never through the plugin's resource, which would rewrite the target
    verify( scheduler, never() ).createSchedulerResource();
  }

  @Test
  public void aNewOwnerTheConnectionIsntSharedWithIsRefusedAndNothingChanges() throws Exception {
    when( target.describe( "c1" ) ).thenReturn( "Reports bucket" );
    when( target.check( "c1", "reports", "tiffany" ) ).thenReturn( ICloudOutputTarget.Check.NOT_SHARED );
    try {
      resource().changeOwner( "suzy\tSales\t1", "tiffany" );
      fail();
    } catch ( Exception e ) {
      assertEquals( "Its cloud connection doesn't exist or isn't shared with tiffany: share it with them first.", e.getMessage() );
    }
    verify( scheduler, never() ).removeJob( anyString() );
  }

  @Test
  public void aNewOwnerWhoMayNotCreateContentIsRefusedFirst() throws Exception {
    mayCreate = false;
    try {
      resource().changeOwner( "suzy\tSales\t1", "tiffany" );
      fail();
    } catch ( Exception e ) {
      assertEquals( "tiffany isn't allowed to create content, so the schedule couldn't save its output: choose someone who is.", e.getMessage() );
    }
    verify( target, never() ).check( anyString(), anyString(), anyString() );
  }
}
