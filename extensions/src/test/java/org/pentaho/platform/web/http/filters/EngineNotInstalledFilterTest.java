/* Copyright (c) 2026 CrossWalk Data. All rights reserved. */

package org.pentaho.platform.web.http.filters;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.After;
import org.junit.Test;
import org.pentaho.platform.engine.core.system.Engines;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;

public class EngineNotInstalledFilterTest {

  private static final ObjectMapper JSON = new ObjectMapper();

  @After
  public void signOut() {
    SecurityContextHolder.clearContext();
  }

  private static void signIn() {
    SecurityContextHolder.getContext().setAuthentication(
      new UsernamePasswordAuthenticationToken( "suzy", "x", AuthorityUtils.createAuthorityList( "Authenticated" ) ) );
  }

  /** Only Reporting's runtime: no designer, no Pipelines, no Analysis. */
  private static List<Engines.State> reportingOnly() {
    return Engines.states( List.of( "reporting" ) );
  }

  private static MockHttpServletResponse call( String uri, List<Engines.State> states, MockFilterChain chain )
    throws Exception {
    MockHttpServletRequest req = new MockHttpServletRequest( "GET", "/pentaho" + uri );
    req.setContextPath( "/pentaho" );
    MockHttpServletResponse resp = new MockHttpServletResponse();
    new EngineNotInstalledFilter( () -> states ).doFilter( req, resp, chain );
    return resp;
  }

  @Test
  public void aMissingEnginesAddressesAnswer404WithTheCode() throws Exception {
    signIn();
    MockFilterChain chain = new MockFilterChain();
    MockHttpServletResponse resp = call( "/api/repos/:public:load.ktr/run", reportingOnly(), chain );
    assertEquals( 404, resp.getStatus() );
    assertNull( "the request goes no further", chain.getRequest() );
    JsonNode body = JSON.readTree( resp.getContentAsString() );
    assertEquals( "engine-not-installed", body.get( "code" ).asText() );
    assertEquals( "pipelines", body.get( "engine" ).asText() );
    assertEquals( "runtime", body.get( "part" ).asText() );
    assertEquals( "This needs the Pipelines plugin", body.get( "message" ).asText() );
    assertEquals( "application/json", resp.getContentType().split( ";" )[ 0 ] );
  }

  @Test
  public void everyAddressOfAMissingEngine() {
    List<Engines.State> none = Engines.states( List.of() );
    for ( String path : List.of( "/plugin/reporting/api/jobs/1", "/plugin/studio-reporting", "/api/repos/:public:a.prpt/viewer",
      "/api/repos/:home:suzy:a.xtable/report", "/plugin/pdi-platform-plugin/x", "/plugin/studio-pipelines/api/v1/runs",
      "/api/pipeline-runs/status", "/kettle/status", "/plugin/analytics-studio/api/query", "/api/repos/:a.xview/editor" ) ) {
      assertNotNull( path, EngineNotInstalledFilter.missing( path, none ) );
    }
  }

  @Test
  public void installedEnginesAndOtherAddressesPass() {
    List<Engines.State> all = Engines.states( List.of( "reporting", "studio-reporting", "pdi-platform-plugin",
      "studio-pipelines", "analytics-studio" ) );
    List<Engines.State> none = Engines.states( List.of() );
    assertNull( EngineNotInstalledFilter.missing( "/api/repos/:public:a.prpt/viewer", all ) );
    assertNull( EngineNotInstalledFilter.missing( "/kettle/status", all ) );
    // nothing to do with an engine
    assertNull( EngineNotInstalledFilter.missing( "/api/repo/files/:public:a.prpt/download", none ) );
    assertNull( EngineNotInstalledFilter.missing( "/api/repos/:public:notes.txt/content", none ) );
    assertNull( EngineNotInstalledFilter.missing( "/plugin/reportingx/a", none ) );
    assertNull( EngineNotInstalledFilter.missing( "/plugin/data-access/api/datasource/analysis/catalog", none ) );
    assertNull( EngineNotInstalledFilter.missing( "/api/helix/bootstrap", none ) );
  }

  @Test
  public void aMissingDesignerOnlyClosesTheDesigner() throws Exception {
    signIn();
    MockHttpServletResponse resp = call( "/plugin/studio-reporting/api/reports", reportingOnly(), new MockFilterChain() );
    assertEquals( 404, resp.getStatus() );
    JsonNode body = JSON.readTree( resp.getContentAsString() );
    assertEquals( "designer", body.get( "part" ).asText() );
    assertEquals( "This needs the Reporting designer plugin", body.get( "message" ).asText() );
    MockFilterChain chain = new MockFilterChain();
    call( "/api/repos/:public:a.prpt/viewer", reportingOnly(), chain );
    assertNotNull( "viewing still works", chain.getRequest() );
  }

  @Test
  public void anyPathSpellingIsCaught() {
    List<Engines.State> none = Engines.states( List.of() );
    for ( String raw : List.of( "/Plugin/Reporting/api", "/plugin//reporting/api", "/plugin/./reporting;jsessionid=1/api",
      "/plugin/%72eporting/api", "/x/../kettle/status" ) ) {
      assertNotNull( raw, EngineNotInstalledFilter.missing( ScheduleOutputFolderFilter.normalise( raw ), none ) );
    }
  }

  /** Without a sign-in nothing is said about engines: the request goes on, to be refused or served as before. */
  @Test
  public void notSignedInPassesUnchanged() throws Exception {
    MockFilterChain chain = new MockFilterChain();
    MockHttpServletResponse resp = call( "/kettle/status", Engines.states( List.of() ), chain );
    assertNotNull( chain.getRequest() );
    assertEquals( "", resp.getContentAsString() );
    SecurityContextHolder.getContext().setAuthentication( new AnonymousAuthenticationToken( "k", "anonymousUser",
      AuthorityUtils.createAuthorityList( "Anonymous" ) ) );
    MockFilterChain anon = new MockFilterChain();
    call( "/plugin/reporting/api", Engines.states( List.of() ), anon );
    assertNotNull( anon.getRequest() );
  }

  @Test
  public void stateThatCantBeReadLetsTheRequestThrough() throws Exception {
    signIn();
    MockHttpServletRequest req = new MockHttpServletRequest( "GET", "/kettle/status" );
    MockFilterChain chain = new MockFilterChain();
    new EngineNotInstalledFilter( () -> {
      throw new IllegalStateException( "no plugin manager" );
    } ).doFilter( req, new MockHttpServletResponse(), chain );
    assertNotNull( chain.getRequest() );
  }
}
