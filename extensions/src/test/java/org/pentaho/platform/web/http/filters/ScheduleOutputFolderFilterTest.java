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

package org.pentaho.platform.web.http.filters;

import org.junit.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class ScheduleOutputFolderFilterTest {

  private static final Map<String, ScheduleOutputFolderFilter.Folder> FOLDERS = Map.of(
    "/home/suzy", ScheduleOutputFolderFilter.Folder.WRITABLE,
    "/public/Team Reports", ScheduleOutputFolderFilter.Folder.WRITABLE,
    "/public", ScheduleOutputFolderFilter.Folder.READ_ONLY );

  private final List<String> asked = new ArrayList<>();
  private final ScheduleOutputFolderFilter filter = new ScheduleOutputFolderFilter( path -> {
    asked.add( path );
    return FOLDERS.getOrDefault( path, ScheduleOutputFolderFilter.Folder.MISSING );
  } );

  private static MockHttpServletRequest post( String json ) {
    MockHttpServletRequest req = new MockHttpServletRequest( "POST", "/pentaho/plugin/scheduler-plugin/api/scheduler/job" );
    req.setContextPath( "/pentaho" );
    req.setContentType( "application/json" );
    req.setContent( json.getBytes( StandardCharsets.UTF_8 ) );
    return req;
  }

  private static String passedBody( MockFilterChain chain ) throws Exception {
    return new String( chain.getRequest().getInputStream().readAllBytes(), StandardCharsets.UTF_8 );
  }

  @Test
  public void aWritableFolderPassesWithTheBodyIntact() throws Exception {
    String json = "{\"jobName\":\"Sales\",\"inputFile\":\"/public/a.prpt\",\"outputFile\":\"/public/Team Reports\"}";
    MockFilterChain chain = new MockFilterChain();
    filter.doFilter( post( json ), new MockHttpServletResponse(), chain );
    assertNotNull( "the plugin is called", chain.getRequest() );
    assertEquals( json, passedBody( chain ) );
    assertEquals( List.of( "/public/Team Reports" ), asked );
  }

  /** CWBA-832: a Report Designer draft is its author's unsaved report: it is saved in a folder before it is scheduled. */
  @Test
  public void aReportDesignerDraftIsNotScheduled() throws Exception {
    String draft = "/home/suzy/.drafts/0f8fad5b-d9cb-469f-a165-70867728950e.prpt";
    MockHttpServletRequest update = at( "/pentaho/plugin/scheduler-plugin/api/scheduler/job/update", "application/json",
      "{\"jobId\":\"suzy\\tSales\\t1\",\"inputFile\":\"" + draft + "\",\"outputFile\":\"/home/suzy\"}" );
    for ( MockHttpServletRequest req : List.of(
      post( "{\"jobName\":\"Sales\",\"inputFile\":\"" + draft + "\",\"outputFile\":\"/home/suzy\"}" ),
      post( "{\"jobName\":\"Sales\",\"inputFile\":\"//home/suzy/./.drafts/0f8fad5b-d9cb-469f-a165-70867728950e.prpt\",\"outputFile\":\"/home/suzy\"}" ),
      update ) ) {
      MockHttpServletResponse res = refused( filter, req );
      assertEquals( 400, res.getStatus() );
      assertTrue( res.getContentAsString(), res.getContentAsString().contains( "unsaved report" ) );
    }
    // a saved report, and names that only look like a draft, are scheduled as before
    for ( String input : List.of( "/home/suzy/Sales.prpt", "/home/suzy/.drafts/Sales.prpt",
      "/home/suzy/.drafts/0F8FAD5B-D9CB-469F-A165-70867728950E.prpt" ) ) {
      MockFilterChain chain = new MockFilterChain();
      filter.doFilter( post( "{\"jobName\":\"Sales\",\"inputFile\":\"" + input + "\",\"outputFile\":\"/home/suzy\"}" ),
        new MockHttpServletResponse(), chain );
      assertNotNull( input, chain.getRequest() );
    }
  }

  @Test
  public void aFolderTheUserCantWriteToIsRefusedAndThePluginNotCalled() throws Exception {
    MockFilterChain chain = new MockFilterChain();
    MockHttpServletResponse res = new MockHttpServletResponse();
    filter.doFilter( post( "{\"jobName\":\"Sales\",\"outputFile\":\"/public/\"}" ), res, chain );
    assertNull( chain.getRequest() );
    assertEquals( 403, res.getStatus() );
    assertTrue( res.getContentAsString(), res.getContentAsString().contains( "You can't save output in /public" ) );
  }

  @Test
  public void aFolderThatDoesntExistIsABadRequest() throws Exception {
    MockFilterChain chain = new MockFilterChain();
    MockHttpServletResponse res = new MockHttpServletResponse();
    filter.doFilter( post( "{\"outputFile\":\"/public/Gone\"}" ), res, chain );
    assertNull( chain.getRequest() );
    assertEquals( 400, res.getStatus() );
    assertTrue( res.getContentAsString().contains( "/public/Gone doesn't exist" ) );
  }

  @Test
  public void aFullOutputPathIsCheckedByItsFolder() {
    assertEquals( "/home/suzy", ScheduleOutputFolderFilter.outputFolder( "{\"outputFile\":\"/home/suzy/Sales.*\"}".getBytes() ) );
    assertEquals( "/", ScheduleOutputFolderFilter.outputFolder( "{\"outputFile\":\"/\"}".getBytes() ) );
  }

  @Test
  public void requestsWithoutAnOutputFolderReadsAndOtherPluginsPassUnchecked() throws Exception {
    MockHttpServletRequest otherPlugin = at( "/pentaho/plugin/reporting/api/x", "application/xml", "<x/>" );
    MockHttpServletRequest pause = at( "/pentaho/plugin/scheduler-plugin/api/scheduler/pause", null, "" );
    for ( MockHttpServletRequest req : List.of(
      post( "{\"jobName\":\"Run once\"}" ),
      new MockHttpServletRequest( "GET", "/pentaho/plugin/scheduler-plugin/api/scheduler/job" ),
      otherPlugin, pause ) ) {
      MockFilterChain chain = new MockFilterChain();
      filter.doFilter( req, new MockHttpServletResponse(), chain );
      assertNotNull( req.getRequestURI(), chain.getRequest() );
    }
    assertTrue( asked.isEmpty() );
  }

  @Test
  public void thePluginReadsTheBodyOnceHoweverOftenItAsksForTheStream() throws Exception {
    String body = "{\"jobName\":\"check\",\"jobParameters\":[]}";
    MockFilterChain chain = new MockFilterChain();
    filter.doFilter( post( body ), new MockHttpServletResponse(), chain );
    jakarta.servlet.ServletRequest passed = chain.getRequest();
    // a JAX-RS stack may peek through one call and read through the next: together, the body once
    int first = passed.getInputStream().read();
    String rest = new String( passed.getInputStream().readAllBytes(), StandardCharsets.UTF_8 );
    assertEquals( body, (char) first + rest );
    assertEquals( -1, passed.getInputStream().read() );
  }

  // --- fails closed (review of #107) ---

  private static MockHttpServletResponse refused( ScheduleOutputFolderFilter f, MockHttpServletRequest req ) throws Exception {
    MockFilterChain chain = new MockFilterChain();
    MockHttpServletResponse res = new MockHttpServletResponse();
    f.doFilter( req, res, chain );
    assertNull( "the scheduler must not see it: " + req.getRequestURI(), chain.getRequest() );
    return res;
  }

  private static MockHttpServletRequest at( String uri, String type, String body ) {
    MockHttpServletRequest req = new MockHttpServletRequest( "POST", uri );
    req.setContextPath( "/pentaho" );
    if ( type != null ) {
      req.setContentType( type );
    }
    req.setContent( body.getBytes( StandardCharsets.UTF_8 ) );
    return req;
  }

  @Test
  public void xmlAndOtherNonJsonBodiesAreRefused() throws Exception {
    String xml = "<jobScheduleRequest><jobParameters><name>ActionAdapterQuartzJob-ActionUser</name>"
      + "<stringValue>admin</stringValue></jobParameters></jobScheduleRequest>";
    for ( String type : new String[] { "application/xml", "text/xml", "text/plain", null, "application/x-www-form-urlencoded",
      "application/jsonp", "text/json-ish" } ) {
      MockHttpServletResponse res = refused( filter, at( "/pentaho/plugin/scheduler-plugin/api/scheduler/job", type, xml ) );
      assertEquals( String.valueOf( type ), 415, res.getStatus() );
    }
    // JSON, with a charset or a +json subtype, is read
    MockFilterChain chain = new MockFilterChain();
    filter.doFilter( at( "/pentaho/plugin/scheduler-plugin/api/scheduler/job", "application/vnd.x+json; charset=UTF-8",
      "{\"jobName\":\"x\"}" ), new MockHttpServletResponse(), chain );
    assertNotNull( chain.getRequest() );
  }

  @Test
  public void oversizedAndUnparseableBodiesAreRefused() throws Exception {
    StringBuilder big = new StringBuilder( "{\"jobName\":\"" );
    while ( big.length() <= ScheduleOutputFolderFilter.MAX_BODY ) {
      big.append( "xxxxxxxxxxxxxxxx" );
    }
    big.append( "\",\"jobParameters\":[{\"name\":\"ActionAdapterQuartzJob-ActionUser\",\"stringValue\":[\"admin\"]}]}" );
    assertEquals( 413, refused( filter, post( big.toString() ) ).getStatus() );
    for ( String body : new String[] { "not json", "{\"jobName\":", "[1,2]", "\"admin\"", "{} {\"x\":1}",
      "{\"jobParameters\":[],\"jobParameters\":[{\"name\":\"ActionAdapterQuartzJob-ActionUser\",\"stringValue\":[\"admin\"]}]}" } ) {
      assertEquals( body, 400, refused( filter, post( body ) ).getStatus() );
    }
  }

  @Test
  public void anOwnerThatCouldBeReadTwoWaysIsRefused() throws Exception {
    ScheduleOutputFolderFilter admin = asUser( "admin", true, Map.of(), new ArrayList<>() );
    String p = "{\"name\":\"ActionAdapterQuartzJob-ActionUser\",\"stringValue\":";
    for ( String body : new String[] {
      "{\"jobParameters\":[" + p + "[\"suzy\"]}," + p + "[\"admin\"]}]}",           // two entries
      "{\"jobParameters\":[" + p + "[\"suzy\",\"admin\"]}]}",                        // two values
      "{\"jobParameters\":[" + p + "[]}]}",                                             // none
      "{\"jobParameters\":[" + p + "[1]}]}",                                            // not a name
      "{\"jobParameters\":[{\"name\":\"actionadapterquartzjob-actionuser\",\"stringValue\":[\"admin\"]}]}", // case
      "{\"jobParameters\":[{\"name\":\" ActionAdapterQuartzJob-ActionUser\",\"stringValue\":[\"admin\"]}]}", // spaced
      "{\"JobParameters\":[" + p + "[\"admin\"]}]}",                                   // key case
      "{\"jobParameters\":\"admin\"}" } ) {
      assertEquals( body, 400, refused( filter, post( body ) ).getStatus() );
      assertEquals( "an administrator too: " + body, 400, refused( admin, post( body ) ).getStatus() );
    }
    // a single parameter object, as some writers send it, is still read: suzy can't name admin that way either
    assertEquals( 403, refused( filter, post( "{\"jobParameters\":" + p + "[\"admin\"]}}" ) ).getStatus() );
  }

  @Test
  public void everySpellingOfTheSchedulersPathIsChecked() throws Exception {
    String body = runAs( "admin", "/public" );
    for ( String uri : new String[] {
      "/pentaho/plugin/scheduler-plugin/api/scheduler/job/",
      "/pentaho/plugin/scheduler-plugin/api/scheduler/job;jsessionid=ABC",
      "/pentaho/plugin/scheduler-plugin;x=1/api/scheduler/job",
      "/pentaho/plugin//scheduler-plugin/api/scheduler//job",
      "/pentaho/plugin/scheduler-plugin/api/./scheduler/job",
      "/pentaho/plugin/x/../scheduler-plugin/api/scheduler/job",
      "/pentaho/plugin/Scheduler-Plugin/API/scheduler/JOB",
      "/pentaho/plugin/scheduler-plugin/api/scheduler/%6aob",
      "/pentaho/plugin/scheduler%2Dplugin/api/scheduler/job",
      "/pentaho/plugin/scheduler-plugin/api/scheduler/%252e%252e/scheduler/job",
      "/pentaho/plugin/scheduler-plugin/api/scheduler/job/update",
      "/pentaho/plugin/scheduler-plugin/api/scheduler/somethingNew" } ) {
      assertEquals( uri, 403, refused( filter, at( uri, "application/json", body ) ).getStatus() );
    }
    for ( String method : new String[] { "PUT", "DELETE", "PATCH" } ) {
      MockHttpServletRequest req = at( "/pentaho/plugin/scheduler-plugin/api/scheduler/job", "application/json", body );
      req.setMethod( method );
      assertEquals( method, 403, refused( filter, req ).getStatus() );
    }
    assertEquals( "/plugin/scheduler-plugin/api/scheduler/job", ScheduleOutputFolderFilter.normalise( "/plugin//x/..\\Scheduler-Plugin/api/;a=b/scheduler/./job/" ) );
  }

  // --- who the schedule runs as (CWBA-373) ---

  private static ScheduleOutputFolderFilter asUser( String me, boolean admin, Map<String, ScheduleOutputFolderFilter.Folder> tiffanysFolders,
                                                    List<String> askedAs ) {
    return new ScheduleOutputFolderFilter( new ScheduleOutputFolderFilter.Platform() {
      @Override
      public ScheduleOutputFolderFilter.Folder folder( String path, String user ) {
        askedAs.add( path + " as " + user );
        return user == null ? ScheduleOutputFolderFilter.Folder.WRITABLE
          : tiffanysFolders.getOrDefault( path, ScheduleOutputFolderFilter.Folder.MISSING );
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
        return !"nobody".equals( user );
      }

      @Override
      public boolean isServiceIdentity( String user ) {
        return "kiosk".equals( user );
      }
    } );
  }

  @Test
  public void noScheduleRunsAsAServiceIdentity() throws Exception {
    // CWBA-819: a service identity only shows embedded dashboards; even an administrator can't make it own a schedule
    List<String> askedAs = new ArrayList<>();
    MockFilterChain chain = new MockFilterChain();
    MockHttpServletResponse res = new MockHttpServletResponse();
    asUser( "admin", true, Map.of( "/home/kiosk", ScheduleOutputFolderFilter.Folder.WRITABLE ), askedAs )
      .doFilter( post( runAs( "kiosk", "/home/kiosk" ) ), res, chain );
    assertNull( chain.getRequest() );
    assertEquals( 400, res.getStatus() );
    assertEquals( "kiosk is a service identity, so no schedule can run as them.", res.getContentAsString() );

    // anyone else still can
    chain = new MockFilterChain();
    asUser( "admin", true, Map.of( "/home/tiffany", ScheduleOutputFolderFilter.Folder.WRITABLE ), askedAs )
      .doFilter( post( runAs( "tiffany", "/home/tiffany" ) ), new MockHttpServletResponse(), chain );
    assertNotNull( chain.getRequest() );
  }

  private static String runAs( String owner, String folder ) {
    return "{\"jobName\":\"Sales\",\"outputFile\":\"" + folder + "\",\"jobParameters\":[{\"name\":\"ActionAdapterQuartzJob-ActionUser\","
      + "\"type\":\"string\",\"stringValue\":[\"" + owner + "\"]}]}";
  }

  @Test
  public void onlyAnAdministratorMayMakeAScheduleRunAsSomeoneElse() throws Exception {
    List<String> askedAs = new ArrayList<>();
    MockFilterChain chain = new MockFilterChain();
    MockHttpServletResponse res = new MockHttpServletResponse();
    asUser( "suzy", false, Map.of(), askedAs ).doFilter( post( runAs( "tiffany", "/home/suzy" ) ), res, chain );
    assertNull( chain.getRequest() );
    assertEquals( 403, res.getStatus() );
    assertEquals( "Only an administrator can make a schedule run as another user.", res.getContentAsString() );

    // naming yourself is what the console always does
    chain = new MockFilterChain();
    asUser( "suzy", false, Map.of(), askedAs ).doFilter( post( runAs( "suzy", "/home/suzy" ) ), new MockHttpServletResponse(), chain );
    assertNotNull( chain.getRequest() );
  }

  @Test
  public void anAdministratorNamesAnExistingUserWhoCanWriteTheOutputFolder() throws Exception {
    List<String> askedAs = new ArrayList<>();
    Map<String, ScheduleOutputFolderFilter.Folder> tiffany = Map.of(
      "/home/tiffany", ScheduleOutputFolderFilter.Folder.WRITABLE, "/public", ScheduleOutputFolderFilter.Folder.READ_ONLY,
      "/public/Handover", ScheduleOutputFolderFilter.Folder.CANT_CREATE );
    ScheduleOutputFolderFilter admin = asUser( "admin", true, tiffany, askedAs );

    MockFilterChain chain = new MockFilterChain();
    admin.doFilter( post( runAs( "tiffany", "/home/tiffany" ) ), new MockHttpServletResponse(), chain );
    assertNotNull( chain.getRequest() );
    assertEquals( "the folder is checked as the new owner", List.of( "/home/tiffany as tiffany" ), askedAs );

    MockHttpServletResponse res = new MockHttpServletResponse();
    chain = new MockFilterChain();
    admin.doFilter( post( runAs( "tiffany", "/public" ) ), res, chain );
    assertNull( chain.getRequest() );
    assertEquals( 403, res.getStatus() );
    assertTrue( res.getContentAsString(), res.getContentAsString().startsWith( "tiffany can't save output in /public" ) );

    res = new MockHttpServletResponse();
    chain = new MockFilterChain();
    admin.doFilter( post( runAs( "nobody", "/home/tiffany" ) ), res, chain );
    assertNull( chain.getRequest() );
    assertEquals( 400, res.getStatus() );
    assertEquals( "There is no user nobody.", res.getContentAsString() );

    // a folder the owner can't even see (the administrator's home) is one they can't write to, not a missing one
    res = new MockHttpServletResponse();
    chain = new MockFilterChain();
    admin.doFilter( post( runAs( "tiffany", "/home/admin" ) ), res, chain );
    assertNull( chain.getRequest() );
    assertEquals( 403, res.getStatus() );
    assertTrue( res.getContentAsString(), res.getContentAsString().startsWith( "tiffany can't save output in /home/admin" ) );

    // a folder she may write to is no use if she may not create content: every run would fail
    res = new MockHttpServletResponse();
    chain = new MockFilterChain();
    admin.doFilter( post( runAs( "tiffany", "/public/Handover" ) ), res, chain );
    assertNull( chain.getRequest() );
    assertEquals( 403, res.getStatus() );
    assertEquals( "tiffany isn't allowed to create content, so the schedule couldn't save its output.", res.getContentAsString() );
  }

  // CWBA-479: a past start moves to its next due time before the plugin sees it

  private static final String HOURLY_FROM_14_NEW_YORK = "{\"jobName\":\"Sales\",\"outputFile\":\"/home/suzy\","
    + "\"timeZone\":\"America/New_York\",\"simpleJobTrigger\":{\"uiPassParam\":\"HOURS\",\"repeatInterval\":3600,"
    + "\"repeatCount\":-1,\"startHour\":14,\"startMin\":0,\"startYear\":126,\"startMonth\":11,\"startDay\":17}}";

  @Test
  public void aPastStartReachesThePluginAsItsNextDueTime() throws Exception {
    filter.clock = Clock.fixed( Instant.parse( "2026-12-17T19:10:00Z" ), ZoneOffset.UTC ); // 14:10 New York
    for ( String uri : List.of( "/pentaho/plugin/scheduler-plugin/api/scheduler/job",
      "/pentaho/plugin/scheduler-plugin/api/scheduler/job/update" ) ) {
      MockFilterChain chain = new MockFilterChain();
      filter.doFilter( at( uri, "application/json", HOURLY_FROM_14_NEW_YORK ), new MockHttpServletResponse(), chain );
      assertNotNull( uri, chain.getRequest() );
      String body = passedBody( chain );
      JsonNode trigger = new ObjectMapper().readTree( body ).get( "simpleJobTrigger" );
      assertEquals( uri, -1, trigger.get( "startHour" ).asInt() );
      assertEquals( uri, Instant.parse( "2026-12-17T20:00:00Z" ), ScheduleStartTimes.instantOf( trigger.get( "startTime" ) ) );
      int length = body.getBytes( StandardCharsets.UTF_8 ).length;
      assertEquals( uri, length, chain.getRequest().getContentLength() );
      assertEquals( uri, String.valueOf( length ), ( (jakarta.servlet.http.HttpServletRequest) chain.getRequest() ).getHeader( "Content-Length" ) );
    }
  }

  @Test
  public void aStartInTheFutureReachesThePluginByteForByte() throws Exception {
    filter.clock = Clock.fixed( Instant.parse( "2026-12-17T18:00:00Z" ), ZoneOffset.UTC ); // 13:00 New York
    MockFilterChain chain = new MockFilterChain();
    filter.doFilter( post( HOURLY_FROM_14_NEW_YORK ), new MockHttpServletResponse(), chain );
    assertEquals( HOURLY_FROM_14_NEW_YORK, passedBody( chain ) );
  }
}
