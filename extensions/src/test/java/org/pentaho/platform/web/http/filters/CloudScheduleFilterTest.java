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

package org.pentaho.platform.web.http.filters;

import jakarta.ws.rs.core.Response;
import org.junit.Before;
import org.junit.Test;
import org.pentaho.platform.api.scheduler2.ICloudOutputTarget;
import org.pentaho.platform.api.scheduler2.IJob;
import org.pentaho.platform.api.scheduler2.IJobScheduleParam;
import org.pentaho.platform.api.scheduler2.IJobScheduleRequest;
import org.pentaho.platform.api.scheduler2.IJobTrigger;
import org.pentaho.platform.api.scheduler2.IScheduler;
import org.pentaho.platform.api.scheduler2.ISchedulerResource;
import org.pentaho.platform.api.scheduler2.ISimpleJobTrigger;
import org.pentaho.platform.web.http.api.resources.RepositoryFileStreamProvider;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** CWBA-377: the schedule filter checks and saves schedules whose output goes to a cloud connection. */
public class CloudScheduleFilterTest {
  private final ICloudOutputTarget target = mock( ICloudOutputTarget.class );
  private final IScheduler scheduler = mock( IScheduler.class );
  private boolean cloudAvailable = true;
  private boolean mayCreate = true;

  private ScheduleOutputFolderFilter as( String me, boolean admin ) {
    return new ScheduleOutputFolderFilter( new ScheduleOutputFolderFilter.Platform() {
      @Override
      public ScheduleOutputFolderFilter.Folder folder( String path, String user ) {
        return ScheduleOutputFolderFilter.Folder.WRITABLE;
      }

      @Override
      public String currentUser() {
        return me;
      }

      @Override
      public boolean isAdministrator() {
        return admin;
      }

      @Override
      public boolean userExists( String user ) {
        return true;
      }

      @Override
      public boolean canCreateContent( String user ) {
        return mayCreate;
      }

      @Override
      public ICloudOutputTarget cloudOutput() {
        return cloudAvailable ? target : null;
      }

      @Override
      public IScheduler scheduler() {
        return scheduler;
      }
    } );
  }

  @Before
  public void setUp() throws Exception {
    when( target.describe( "c1" ) ).thenReturn( "Reports bucket" );
    when( target.check( anyString(), anyString(), anyString() ) ).thenReturn( ICloudOutputTarget.Check.OK );
  }

  private static MockHttpServletRequest post( String path, String json ) {
    MockHttpServletRequest req = new MockHttpServletRequest( "POST", "/pentaho/plugin/scheduler-plugin/api/scheduler" + path );
    req.setContextPath( "/pentaho" );
    req.setContentType( "application/json" );
    req.setContent( json.getBytes( StandardCharsets.UTF_8 ) );
    return req;
  }

  private static String schedule( String output, String outputTarget ) {
    return schedule( "/public/Sales.prpt", output, outputTarget );
  }

  private static String schedule( String input, String output, String outputTarget ) {
    return "{\"jobName\":\"Sales\",\"inputFile\":\"" + input + "\",\"outputFile\":\"" + output + "\","
      + "\"simpleJobTrigger\":{\"uiPassParam\":\"RUN_ONCE\",\"repeatCount\":0,\"repeatInterval\":0},\"jobParameters\":["
      + ( outputTarget != null ? "{\"name\":\"output-target\",\"type\":\"string\",\"stringValue\":[\"" + outputTarget + "\"]}," : "" )
      + "{\"name\":\"ActionAdapterQuartzJob-ActionUser\",\"type\":\"string\",\"stringValue\":[\"suzy\"]}]}";
  }

  private MockHttpServletResponse refused( ScheduleOutputFolderFilter filter, MockHttpServletRequest req ) throws Exception {
    MockFilterChain chain = new MockFilterChain();
    MockHttpServletResponse res = new MockHttpServletResponse();
    filter.doFilter( req, res, chain );
    assertNull( "the plugin never sees a cloud target", chain.getRequest() );
    return res;
  }

  @Test
  public void eachReasonACloudTargetCantBeUsedIsSaid() throws Exception {
    ScheduleOutputFolderFilter suzy = as( "suzy", false );
    String ok = schedule( "cloud:c1/reports", "pageable/pdf" );

    // CWBA-541: HTML only for a report (.prpt)
    MockHttpServletResponse res = refused( suzy, post( "/job", schedule( "/public/Sales.xanalyzer", "cloud:c1/reports", "table/html;page-mode=page" ) ) );
    assertEquals( 400, res.getStatus() );
    assertEquals( "HTML output can be saved to a cloud connection only for a report (.prpt): choose PDF, Excel or CSV for this file.",
      res.getContentAsString() );

    when( target.check( "c1", "reports", "suzy" ) ).thenReturn( ICloudOutputTarget.Check.NOT_SHARED );
    res = refused( suzy, post( "/job", ok ) );
    assertEquals( 403, res.getStatus() );
    assertEquals( "That cloud connection doesn't exist or isn't shared with you.", res.getContentAsString() );

    when( target.check( "c1", "reports", "suzy" ) ).thenReturn( ICloudOutputTarget.Check.OUTPUT_NOT_ALLOWED );
    assertEquals( "\"Reports bucket\" doesn't allow scheduled output: an administrator can allow it.",
      refused( suzy, post( "/job", ok ) ).getContentAsString() );

    when( target.check( "c1", "../x", "suzy" ) ).thenReturn( ICloudOutputTarget.Check.BAD_PATH );
    res = refused( suzy, post( "/job", schedule( "cloud:c1/../x", "pageable/pdf" ) ) );
    assertEquals( 400, res.getStatus() );

    when( target.check( "gone", "", "suzy" ) ).thenReturn( ICloudOutputTarget.Check.NO_CONNECTION );
    // the same answer whether it isn't there or isn't shared
    assertEquals( "That cloud connection doesn't exist or isn't shared with you.",
      refused( suzy, post( "/job", schedule( "cloud:gone", "pageable/pdf" ) ) ).getContentAsString() );

    mayCreate = false;
    when( target.check( anyString(), anyString(), anyString() ) ).thenReturn( ICloudOutputTarget.Check.OK );
    res = refused( suzy, post( "/job", ok ) );
    assertEquals( 403, res.getStatus() );
    assertEquals( "You aren't allowed to create content, so the schedule couldn't save its output.", res.getContentAsString() );
    mayCreate = true;

    cloudAvailable = false;
    assertEquals( "Cloud output isn't available on this server.", refused( suzy, post( "/job", ok ) ).getContentAsString() );
    cloudAvailable = true;

    // only a schedule's own create and update may name one
    assertEquals( 400, refused( suzy, post( "/blockout/add", ok ) ).getStatus() );
  }

  @Test
  public void createContentIsCheckedBeforeTheConnectionSoItsMessageWins() throws Exception {
    mayCreate = false;
    refused( as( "suzy", false ), post( "/job", schedule( "cloud:c1/reports", "pageable/pdf" ) ) );
    verify( target, never() ).check( anyString(), anyString(), anyString() );
  }

  @Test
  public void onlyTheOwnerOrAnAdministratorMayEditACloudSchedule() throws Exception {
    IJob tiffanys = mock( IJob.class );
    when( tiffanys.getUserName() ).thenReturn( "tiffany" );
    when( scheduler.getJob( "t1" ) ).thenReturn( tiffanys );
    String edit = schedule( "cloud:c1/reports", "pageable/pdf" ).replaceFirst( "\\{", "{\"jobId\":\"t1\"," );
    MockHttpServletResponse res = refused( as( "suzy", false ), post( "/job/update", edit ) );
    assertEquals( 403, res.getStatus() );
    assertEquals( "Only tiffany or an administrator can change this schedule.", res.getContentAsString() );
    // the connection is checked for the schedule's owner, not the editor
    refused( as( "admin", true ), post( "/job/update", edit ) );
    verify( target ).check( "c1", "reports", "tiffany" );
  }

  @Test
  public void aGoodCloudScheduleIsSavedHereAndTheNewIdAnswered() throws Exception {
    ISchedulerResource resource = mock( ISchedulerResource.class );
    when( scheduler.createSchedulerResource() ).thenReturn( resource );
    when( scheduler.createJobScheduleRequest() ).thenReturn( mock( IJobScheduleRequest.class ) );
    when( scheduler.createJobScheduleParam() ).thenAnswer( i -> mock( IJobScheduleParam.class ) );
    when( scheduler.createSimpleJobTrigger( any(), any(), anyInt(), anyLong() ) ).thenReturn( mock( ISimpleJobTrigger.class ) );
    when( resource.createJob( any() ) ).thenReturn( Response.ok( "temp" ).build() );
    IJob temp = mock( IJob.class );
    Map<String, Object> params = new HashMap<>();
    params.put( IScheduler.RESERVEDMAPKEY_STREAMPROVIDER, new RepositoryFileStreamProvider( "/public/Sales.prpt", "/home/suzy/Sales.*", true ) );
    params.put( "ActionAdapterQuartzJob-ActionId", "prpt.backgroundExecution" );
    when( temp.getJobParams() ).thenReturn( params );
    when( temp.getJobName() ).thenReturn( "Sales" );
    when( scheduler.getJob( "temp" ) ).thenReturn( temp );
    IJob copy = mock( IJob.class );
    when( copy.getJobId() ).thenReturn( "suzy\tSales\tnew" );
    when( scheduler.createJob( anyString(), anyString(), anyMap(), any( IJobTrigger.class ), any() ) ).thenReturn( copy );

    MockHttpServletResponse res = refused( as( "suzy", false ), post( "/job", schedule( "cloud:c1/reports", "pageable/pdf" ) ) );

    assertEquals( 200, res.getStatus() );
    assertEquals( "suzy\tSales\tnew", res.getContentAsString() );

    verify( scheduler ).removeJob( "temp" );
    verify( target ).check( eq( "c1" ), eq( "reports" ), eq( "suzy" ) );

    // CWBA-541: a report's HTML is saved too
    res = refused( as( "suzy", false ), post( "/job", schedule( "cloud:c1/reports", "table/html;page-mode=page" ) ) );
    assertEquals( 200, res.getStatus() );
    assertEquals( "suzy\tSales\tnew", res.getContentAsString() );
  }

  @Test
  public void controlCharactersCantFakeALogLine() {
    assertEquals( "Sales?Audit: admin did something", ScheduleOutputFolderFilter.clean( "Sales\nAudit: admin did something" ) );
    assertEquals( "", ScheduleOutputFolderFilter.clean( null ) );
  }
}
