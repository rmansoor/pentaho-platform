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

package org.pentaho.platform.web.http.api.resources;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.ws.rs.core.Response;
import org.junit.Before;
import org.junit.Test;
import org.pentaho.platform.api.scheduler2.ICronJobTrigger;
import org.pentaho.platform.api.scheduler2.IJob;
import org.pentaho.platform.api.scheduler2.IJobRequest;
import org.pentaho.platform.api.scheduler2.IJobScheduleParam;
import org.pentaho.platform.api.scheduler2.IJobScheduleRequest;
import org.pentaho.platform.api.scheduler2.IScheduler;
import org.pentaho.platform.api.scheduler2.ISchedulerResource;
import org.pentaho.platform.api.scheduler2.ISimpleJobTrigger;
import org.pentaho.platform.web.http.filters.ScheduleOutputFolderFilter;

import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

public class ScheduleOwnerResourceTest {

  private static final ObjectMapper JSON = new ObjectMapper();

  /** An interface as a property bag: setX stores, getX reads; what the scheduler's beans are. */
  @SuppressWarnings( "unchecked" )
  static <T> T bean( Class<T> type ) {
    Map<String, Object> values = new HashMap<>();
    return (T) Proxy.newProxyInstance( type.getClassLoader(), new Class<?>[] { type }, ( proxy, method, args ) -> {
      String name = method.getName();
      if ( name.startsWith( "set" ) && args != null && args.length == 1 ) {
        values.put( name.substring( 3 ), args[ 0 ] );
        return null;
      }
      if ( name.startsWith( "get" ) ) {
        Object v = values.get( name.substring( 3 ) );
        if ( v == null && List.class.isAssignableFrom( method.getReturnType() ) ) {
          v = new ArrayList<>();
          values.put( name.substring( 3 ), v );
        }
        if ( v == null && method.getReturnType() == long.class ) {
          return 0L;
        }
        return v;
      }
      if ( name.equals( "toString" ) ) {
        return type.getSimpleName() + values;
      }
      return null;
    } );
  }

  private final IScheduler scheduler = mock( IScheduler.class );
  private final ISchedulerResource resource = mock( ISchedulerResource.class );
  private final List<IJobScheduleRequest> created = new ArrayList<>();
  private final List<String> removed = new ArrayList<>();
  private final ISimpleJobTrigger trigger = mock( ISimpleJobTrigger.class );
  private boolean admin = true;
  private final Map<String, ScheduleOutputFolderFilter.Folder> tiffanysFolders = new HashMap<>();
  private Object schedulerAnswer = Response.ok( "tiffany\tSales\t99" ).build();
  private ScheduleOwnerResource owners;

  @Before
  public void setUp() throws Exception {
    when( scheduler.createJobScheduleRequest() ).thenAnswer( i -> bean( IJobScheduleRequest.class ) );
    when( scheduler.createJobScheduleParam() ).thenAnswer( i -> bean( IJobScheduleParam.class ) );
    when( scheduler.createJobRequest() ).thenAnswer( i -> bean( IJobRequest.class ) );
    when( scheduler.createCronJobTrigger() ).thenAnswer( i -> bean( ICronJobTrigger.class ) );
    when( scheduler.createSchedulerResource() ).thenReturn( resource );
    when( resource.createJob( any() ) ).thenAnswer( i -> {
      created.add( i.getArgument( 0 ) );
      return schedulerAnswer;
    } );
    org.mockito.Mockito.doAnswer( i -> {
      removed.add( ( (IJobRequest) i.getArgument( 0 ) ).getJobId() );
      return null;
    } ).when( resource ).removeJob( any() );

    IJob job = mock( IJob.class );
    when( job.getJobName() ).thenReturn( "Sales" );
    when( job.getUserName() ).thenReturn( "suzy" );
    when( job.getJobTrigger() ).thenReturn( trigger );
    Map<String, Object> params = new HashMap<>();
    params.put( IScheduler.RESERVEDMAPKEY_STREAMPROVIDER,
      new RepositoryFileStreamProvider( "/public/Sales.prpt", "/public/Team Reports/Sales.*", true ) );
    params.put( IScheduler.RESERVEDMAPKEY_ACTIONUSER, "suzy" );
    params.put( "ActionAdapterQuartzJob-ActionId", "prpt.backgroundExecution" );
    params.put( "lineage-id", "L-1" );
    params.put( "REGION", List.of( "East", "West" ) );
    params.put( "appendDateFormat", "yyyy-MM-dd" );
    when( job.getJobParams() ).thenReturn( params );
    when( scheduler.getJob( "suzy\tSales\t1" ) ).thenReturn( job );

    tiffanysFolders.put( "/public/Team Reports", ScheduleOutputFolderFilter.Folder.WRITABLE );
    owners = new ScheduleOwnerResource( new ScheduleOwnerResource.Platform() {
      @Override
      public String currentUser() {
        return "admin";
      }

      @Override
      public boolean isAdministrator() {
        return admin;
      }

      @Override
      public boolean userExists( String user ) {
        return !"nobody".equals( user );
      }

      @Override
      public ScheduleOutputFolderFilter.Folder folder( String path, String user ) {
        return "tiffany".equals( user ) ? tiffanysFolders.getOrDefault( path, ScheduleOutputFolderFilter.Folder.MISSING )
          : ScheduleOutputFolderFilter.Folder.WRITABLE;
      }

      @Override
      public IScheduler scheduler() {
        return scheduler;
      }
    } );
  }

  private JsonNode change( String owner ) throws Exception {
    Response r = owners.changeOwner( "{\"jobIds\":[\"suzy\\tSales\\t1\"],\"owner\":\"" + owner + "\"}" );
    assertEquals( 200, r.getStatus() );
    return JSON.readTree( (String) r.getEntity() ).path( "results" ).get( 0 );
  }

  private static Map<String, List<String>> params( IJobScheduleRequest request ) {
    Map<String, List<String>> out = new HashMap<>();
    for ( IJobScheduleParam p : request.getJobParameters() ) {
      out.put( p.getName(), p.getStringValue() );
    }
    return out;
  }

  @Test
  public void anAdministratorHandsAScheduleToAnotherUserKeepingEverythingElse() throws Exception {
    JsonNode result = change( "tiffany" );
    assertTrue( result.toString(), result.path( "ok" ).asBoolean() );
    assertEquals( "tiffany\tSales\t99", result.path( "newJobId" ).asText() );

    assertEquals( 1, created.size() );
    IJobScheduleRequest request = created.get( 0 );
    assertEquals( "Sales", request.getJobName() );
    assertEquals( "/public/Sales.prpt", request.getInputFile() );
    assertEquals( "/public/Team Reports/Sales.*", request.getOutputFile() );
    Map<String, List<String>> params = params( request );
    assertEquals( List.of( "tiffany" ), params.get( IScheduler.RESERVEDMAPKEY_ACTIONUSER ) );
    assertEquals( List.of( "L-1" ), params.get( "lineage-id" ) );
    assertEquals( List.of( "East", "West" ), params.get( "REGION" ) );
    assertEquals( List.of( "yyyy-MM-dd" ), params.get( "appendDateFormat" ) );
    assertEquals( List.of( "prpt.backgroundExecution" ), params.get( "ActionAdapterQuartzJob-ActionId" ) );
    assertFalse( "the stream provider object isn't a parameter", params.containsKey( IScheduler.RESERVEDMAPKEY_STREAMPROVIDER ) );
    assertEquals( 1, request.getJobParameters().stream().filter( p -> p.getName().equals( IScheduler.RESERVEDMAPKEY_ACTIONUSER ) ).count() );

    // the old one goes, after the new one exists
    assertEquals( List.of( "suzy\tSales\t1" ), removed );
  }

  @Test
  public void aNewOwnerWhoCantWriteTheOutputFolderLeavesTheScheduleAsItWas() throws Exception {
    tiffanysFolders.put( "/public/Team Reports", ScheduleOutputFolderFilter.Folder.READ_ONLY );
    JsonNode result = change( "tiffany" );
    assertFalse( result.path( "ok" ).asBoolean() );
    assertEquals( "tiffany can't save output in /public/Team Reports: choose a folder they can write to first.",
      result.path( "problem" ).asText() );
    assertTrue( created.isEmpty() );
    assertTrue( removed.isEmpty() );

    // a folder tiffany can't even see reads as one she can't write to, not as a missing folder
    tiffanysFolders.remove( "/public/Team Reports" );
    result = change( "tiffany" );
    assertEquals( "tiffany can't save output in /public/Team Reports: choose a folder they can write to first.",
      result.path( "problem" ).asText() );
    assertTrue( created.isEmpty() );

    // nor one who may not create content at all
    tiffanysFolders.put( "/public/Team Reports", ScheduleOutputFolderFilter.Folder.CANT_CREATE );
    result = change( "tiffany" );
    assertEquals( "tiffany isn't allowed to create content, so the schedule couldn't save its output: choose someone who is.",
      result.path( "problem" ).asText() );
    assertTrue( created.isEmpty() );
  }

  @Test
  public void aDateParameterIsWrittenAsTheSchedulerReadsIt() throws Exception {
    java.util.Date ran = new java.util.Date( 1797191287054L );
    IJobScheduleParam p = ScheduleOwnerResource.typed( scheduler, "QuartzScheduler-LastExecutionTime", ran );
    assertEquals( "date", p.getType() );
    // JobScheduleParam (scheduler plugin) parses with this exact pattern: "-05:00" would be refused
    String written = p.getStringValue().get( 0 );
    assertEquals( ran, new java.text.SimpleDateFormat( "yyyy-MM-dd'T'HH:mm:ss.SSSZZZ" ).parse( written ) );
    assertFalse( written, written.matches( ".*[+-]\\d\\d:\\d\\d$" ) );
  }

  @Test
  public void aRefusalFromTheSchedulerKeepsTheOldSchedule() throws Exception {
    schedulerAnswer = Response.status( 403 ).entity( "no" ).build();
    JsonNode result = change( "tiffany" );
    assertFalse( result.path( "ok" ).asBoolean() );
    assertTrue( result.path( "problem" ).asText(), result.path( "problem" ).asText().contains( "refused it (403)" ) );
    assertTrue( removed.isEmpty() );
  }

  @Test
  public void onlyAdministratorsAndOnlyExistingUsers() throws Exception {
    admin = false;
    Response r = owners.changeOwner( "{\"jobIds\":[\"suzy\\tSales\\t1\"],\"owner\":\"tiffany\"}" );
    assertEquals( 403, r.getStatus() );
    verify( resource, never() ).createJob( any() );

    admin = true;
    r = owners.changeOwner( "{\"jobIds\":[\"suzy\\tSales\\t1\"],\"owner\":\"nobody\"}" );
    assertEquals( 400, r.getStatus() );
    assertEquals( "There is no user nobody.", r.getEntity() );
    assertEquals( 400, owners.changeOwner( "{\"owner\":\"tiffany\"}" ).getStatus() );
  }

  @Test
  public void anUnknownScheduleOrTheSameOwnerChangesNothing() throws Exception {
    Response r = owners.changeOwner( "{\"jobIds\":[\"gone\",\"suzy\\tSales\\t1\"],\"owner\":\"suzy\"}" );
    JsonNode results = JSON.readTree( (String) r.getEntity() ).path( "results" );
    assertEquals( "There is no schedule gone.", results.get( 0 ).path( "problem" ).asText() );
    assertEquals( "suzy\tSales\t1", results.get( 1 ).path( "newJobId" ).asText() );
    assertTrue( created.isEmpty() );
  }

  @Test
  public void outputFolders() {
    assertEquals( "/public/Team Reports", ScheduleOwnerResource.outputFolder( "/public/Team Reports/Sales.*" ) );
    assertEquals( "/home/suzy", ScheduleOwnerResource.outputFolder( "/home/suzy" ) );
    assertNull( ScheduleOwnerResource.outputFolder( " " ) );
  }
}
