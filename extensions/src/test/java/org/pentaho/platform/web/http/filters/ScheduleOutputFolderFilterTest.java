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

import java.nio.charset.StandardCharsets;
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
  public void requestsWithoutAnOutputFolderOrNotJsonPassUnchecked() throws Exception {
    for ( MockHttpServletRequest req : List.of(
      post( "{\"jobName\":\"Run once\"}" ),
      post( "not json" ),
      new MockHttpServletRequest( "GET", "/pentaho/plugin/scheduler-plugin/api/scheduler/job" ) ) ) {
      MockFilterChain chain = new MockFilterChain();
      filter.doFilter( req, new MockHttpServletResponse(), chain );
      assertNotNull( chain.getRequest() );
    }
    MockHttpServletRequest xml = new MockHttpServletRequest( "POST", "/x" );
    xml.setContentType( "application/xml" );
    xml.setContent( "<jobScheduleRequest><outputFile>/public</outputFile></jobScheduleRequest>".getBytes() );
    MockFilterChain chain = new MockFilterChain();
    filter.doFilter( xml, new MockHttpServletResponse(), chain );
    assertNotNull( "only JSON is checked here; the run still refuses", chain.getRequest() );
    assertTrue( asked.isEmpty() );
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
    } );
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
      "/home/tiffany", ScheduleOutputFolderFilter.Folder.WRITABLE, "/public", ScheduleOutputFolderFilter.Folder.READ_ONLY );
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
  }
}
