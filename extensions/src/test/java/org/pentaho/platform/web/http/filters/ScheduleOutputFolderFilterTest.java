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
}
