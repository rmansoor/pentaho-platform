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
import org.mockito.ArgumentCaptor;
import org.pentaho.platform.api.scheduler2.IConnectorRowTarget;
import org.pentaho.platform.api.scheduler2.IConnectorRowTarget.Check;
import org.pentaho.platform.api.scheduler2.IConnectorRowTarget.Mode;
import org.pentaho.platform.api.scheduler2.IJob;
import org.pentaho.platform.api.scheduler2.IJobScheduleParam;
import org.pentaho.platform.api.scheduler2.IJobScheduleRequest;
import org.pentaho.platform.api.scheduler2.IJobTrigger;
import org.pentaho.platform.api.scheduler2.IReportRowSource;
import org.pentaho.platform.api.scheduler2.IScheduler;
import org.pentaho.platform.api.scheduler2.ISchedulerResource;
import org.pentaho.platform.api.scheduler2.ISimpleJobTrigger;
import org.pentaho.platform.web.http.api.resources.ConnectorOutputStreamProvider;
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

/** CWBA-729: the schedule filter checks and saves schedules whose report rows go to a connector table. */
public class ConnectorScheduleFilterTest {
  private final IConnectorRowTarget target = mock( IConnectorRowTarget.class );
  private final IReportRowSource rows = mock( IReportRowSource.class );
  private final IScheduler scheduler = mock( IScheduler.class );
  private boolean available = true;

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
      public IConnectorRowTarget connectorOutput() {
        return available ? target : null;
      }

      @Override
      public IReportRowSource reportRows() {
        return rows;
      }

      @Override
      public IScheduler scheduler() {
        return scheduler;
      }
    } );
  }

  @Before
  public void setUp() {
    when( target.describe( "Warehouse" ) ).thenReturn( "Warehouse" );
    when( target.check( anyString(), anyString(), any(), anyString() ) ).thenReturn( Check.OK );
    when( rows.supports( anyString() ) ).thenAnswer( i -> i.getArgument( 0, String.class ).endsWith( ".prpt" ) );
  }

  private static MockHttpServletRequest post( String path, String json ) {
    MockHttpServletRequest req = new MockHttpServletRequest( "POST", "/pentaho/plugin/scheduler-plugin/api/scheduler" + path );
    req.setContextPath( "/pentaho" );
    req.setContentType( "application/json" );
    req.setContent( json.getBytes( StandardCharsets.UTF_8 ) );
    return req;
  }

  private static String schedule( String input, String output ) {
    return "{\"jobName\":\"Sales\",\"inputFile\":\"" + input + "\",\"outputFile\":\"" + output + "\","
      + "\"simpleJobTrigger\":{\"uiPassParam\":\"RUN_ONCE\",\"repeatCount\":0,\"repeatInterval\":0},\"jobParameters\":["
      + "{\"name\":\"region\",\"type\":\"string\",\"stringValue\":[\"East\"]},"
      + "{\"name\":\"ActionAdapterQuartzJob-ActionUser\",\"type\":\"string\",\"stringValue\":[\"suzy\"]}]}";
  }

  private MockHttpServletResponse refused( ScheduleOutputFolderFilter filter, MockHttpServletRequest req ) throws Exception {
    MockFilterChain chain = new MockFilterChain();
    MockHttpServletResponse res = new MockHttpServletResponse();
    filter.doFilter( req, res, chain );
    assertNull( "the plugin never sees a connector target", chain.getRequest() );
    return res;
  }

  @Test
  public void eachReasonAConnectorTargetCantBeUsedIsSaid() throws Exception {
    ScheduleOutputFolderFilter suzy = as( "suzy", false );
    String ok = schedule( "/public/Sales.prpt", "connector:Warehouse/sales.daily?mode=APPEND" );

    MockHttpServletResponse res = refused( suzy, post( "/job", schedule( "/public/Sales.ktr", "connector:Warehouse/sales.daily" ) ) );
    assertEquals( 400, res.getStatus() );
    assertEquals( "Only a report's (.prpt) rows can be written to a connector table.", res.getContentAsString() );

    when( target.check( "Warehouse", "sales.daily", Mode.APPEND, "suzy" ) ).thenReturn( Check.NOT_SHARED );
    res = refused( suzy, post( "/job", ok ) );
    assertEquals( 403, res.getStatus() );
    assertEquals( "That connector connection doesn't exist or isn't shared with you for Write.", res.getContentAsString() );

    when( target.check( "Warehouse", "sales.daily", Mode.APPEND, "suzy" ) ).thenReturn( Check.NO_CONNECTION );
    // the same answer whether it isn't there or isn't shared
    assertEquals( "That connector connection doesn't exist or isn't shared with you for Write.",
      refused( suzy, post( "/job", ok ) ).getContentAsString() );

    when( target.check( "Warehouse", "sales.daily", Mode.APPEND, "suzy" ) ).thenReturn( Check.CANNOT_WRITE );
    assertEquals( "The connector of that connection can't write: choose one whose connector can.",
      refused( suzy, post( "/job", ok ) ).getContentAsString() );

    when( target.check( "Warehouse", "sales.daily", Mode.REPLACE, "suzy" ) ).thenReturn( Check.MODE_NOT_SAFE );
    res = refused( suzy, post( "/job", schedule( "/public/Sales.prpt", "connector:Warehouse/sales.daily?mode=replace" ) ) );
    assertEquals( 400, res.getStatus() );
    assertEquals( "The connector of that connection can't replace a table's rows in one transaction: use APPEND.", res.getContentAsString() );

    when( target.check( "Warehouse", "nope", Mode.APPEND, "suzy" ) ).thenReturn( Check.BAD_TABLE );
    assertEquals( "The table nope of \"Warehouse\" doesn't exist.",
      refused( suzy, post( "/job", schedule( "/public/Sales.prpt", "connector:Warehouse/nope" ) ) ).getContentAsString() );

    assertEquals( "The mode of a connector table output is APPEND or REPLACE.",
      refused( suzy, post( "/job", schedule( "/public/Sales.prpt", "connector:Warehouse/t?mode=MERGE" ) ) ).getContentAsString() );
    assertEquals( "Choose the table the rows go to.",
      refused( suzy, post( "/job", schedule( "/public/Sales.prpt", "connector:Warehouse" ) ) ).getContentAsString() );

    available = false;
    assertEquals( "Writing report rows to a connector table isn't available on this server.",
      refused( suzy, post( "/job", ok ) ).getContentAsString() );
    available = true;

    // only a schedule's own create and update may name one
    assertEquals( 400, refused( suzy, post( "/blockout/add", ok ) ).getStatus() );
  }

  @Test
  public void anEditIsCheckedForTheSchedulesOwner() throws Exception {
    IJob tiffanys = mock( IJob.class );
    when( tiffanys.getUserName() ).thenReturn( "tiffany" );
    when( scheduler.getJob( "t1" ) ).thenReturn( tiffanys );
    String edit = schedule( "/public/Sales.prpt", "connector:Warehouse/sales.daily" ).replaceFirst( "\\{", "{\"jobId\":\"t1\"," );
    MockHttpServletResponse res = refused( as( "suzy", false ), post( "/job/update", edit ) );
    assertEquals( 403, res.getStatus() );
    assertEquals( "Only tiffany or an administrator can change this schedule.", res.getContentAsString() );
    verify( target, never() ).check( anyString(), anyString(), any(), anyString() );
    refused( as( "admin", true ), post( "/job/update", edit ) );
    verify( target ).check( "Warehouse", "sales.daily", Mode.APPEND, "tiffany" );
  }

  @Test
  public void aGoodConnectorScheduleIsSavedWithItsTarget() throws Exception {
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
    params.put( "region", "East" );
    when( temp.getJobParams() ).thenReturn( params );
    when( temp.getJobName() ).thenReturn( "Sales" );
    when( scheduler.getJob( "temp" ) ).thenReturn( temp );
    IJob copy = mock( IJob.class );
    when( copy.getJobId() ).thenReturn( "suzy\tSales\tnew" );
    when( scheduler.createJob( anyString(), anyString(), anyMap(), any( IJobTrigger.class ), any() ) ).thenReturn( copy );

    MockHttpServletResponse res = refused( as( "suzy", false ),
      post( "/job", schedule( "/public/Sales.prpt", "connector:Ware%2Fhouse/sales.daily?mode=REPLACE" ) ) );

    assertEquals( res.getContentAsString(), 200, res.getStatus() );
    assertEquals( "suzy\tSales\tnew", res.getContentAsString() );
    verify( target ).check( eq( "Ware/house" ), eq( "sales.daily" ), eq( Mode.REPLACE ), eq( "suzy" ) );
    ArgumentCaptor<Object> provider = ArgumentCaptor.forClass( Object.class );
    @SuppressWarnings( "unchecked" )
    ArgumentCaptor<Map<String, Object>> saved = ArgumentCaptor.forClass( Map.class );
    verify( scheduler ).createJob( eq( "Sales" ), eq( "prpt.backgroundExecution" ), saved.capture(), any( IJobTrigger.class ),
      (org.pentaho.platform.api.scheduler2.IBackgroundExecutionStreamProvider) provider.capture() );
    ConnectorOutputStreamProvider p = (ConnectorOutputStreamProvider) provider.getValue();
    assertEquals( "Ware/house", p.getConnectionId() );
    assertEquals( "sales.daily", p.getTable() );
    assertEquals( Mode.REPLACE, p.getMode() );
    assertEquals( "/public/Sales.prpt", p.getInputFilePath() );
    assertEquals( "input file = /public/Sales.prpt:outputFile = connector:Ware%2Fhouse/sales.daily?mode=REPLACE", p.toString() );
    assertEquals( "suzy", saved.getValue().get( "ActionAdapterQuartzJob-ActionUser" ) );
    assertEquals( "East", saved.getValue().get( "region" ) );
    verify( scheduler ).removeJob( "temp" );
  }

  @Test
  public void targetsReadBackAsTheyWereWritten() {
    ConnectorOutputStreamProvider.Target t = ConnectorOutputStreamProvider.parseTarget(
      ConnectorOutputStreamProvider.target( "My conn?/x", "dbo.Sales & Co", Mode.REPLACE ) );
    assertEquals( "My conn?/x", t.connectionId() );
    assertEquals( "dbo.Sales & Co", t.table() );
    assertEquals( Mode.REPLACE, t.mode() );
    assertEquals( Mode.APPEND, ConnectorOutputStreamProvider.parseTarget( "connector:a/b" ).mode() );
    assertNull( ConnectorOutputStreamProvider.parseTarget( "/home/suzy" ) );
    assertNull( ConnectorOutputStreamProvider.parseTarget( "cloud:c1/x" ) );
  }
}
