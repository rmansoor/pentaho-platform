/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.platform.pluginmgr.access;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.After;
import org.junit.Test;
import org.pentaho.helix.plugins.manifest.Manifest;
import org.pentaho.helix.plugins.manifest.ManifestReader;
import org.pentaho.platform.engine.core.system.Engines;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.context.SecurityContextHolder;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.Predicate;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;

public class PluginAccessFilterTest {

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
    new PluginAccessFilter( () -> states, () -> new PluginAccess( List::of ), () -> p -> false )
      .doFilter( req, resp, chain );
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
      assertNotNull( path, PluginAccessFilter.missing( path, none ) );
    }
  }

  @Test
  public void installedEnginesAndOtherAddressesPass() {
    List<Engines.State> all = Engines.states( List.of( "reporting", "studio-reporting", "pdi-platform-plugin",
      "studio-pipelines", "analytics-studio" ) );
    List<Engines.State> none = Engines.states( List.of() );
    assertNull( PluginAccessFilter.missing( "/api/repos/:public:a.prpt/viewer", all ) );
    assertNull( PluginAccessFilter.missing( "/kettle/status", all ) );
    // nothing to do with an engine
    assertNull( PluginAccessFilter.missing( "/api/repo/files/:public:a.prpt/download", none ) );
    assertNull( PluginAccessFilter.missing( "/api/repos/:public:notes.txt/content", none ) );
    assertNull( PluginAccessFilter.missing( "/plugin/reportingx/a", none ) );
    assertNull( PluginAccessFilter.missing( "/plugin/data-access/api/datasource/analysis/catalog", none ) );
    assertNull( PluginAccessFilter.missing( "/api/helix/bootstrap", none ) );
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
      assertNotNull( raw, PluginAccessFilter.missing( RequestPaths.normalise( raw, "" ).orElseThrow(), none ) );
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
    new PluginAccessFilter( () -> {
      throw new IllegalStateException( "no plugin manager" );
    }, () -> new PluginAccess( List::of ), () -> p -> false ).doFilter( req, new MockHttpServletResponse(), chain );
    assertNotNull( chain.getRequest() );
  }

  // CWBA-1130: the permissions plugins guard their items with

  /** A plugin guarding pipelines: its runs API, its .ktr files (use to see and run, design to edit). */
  static Manifest pipelines() throws Exception {
    String json = "{\"manifestVersion\":1,\"id\":\"studio-pipelines\",\"name\":\"Pipelines\",\"version\":\"1.0.0\","
      + "\"vendor\":\"Test\",\"kind\":\"server\",\"license\":\"none\",\"requires\":{\"helix\":\">=1.0.0 <2.0.0\"},"
      + "\"provides\":{\"contentTypes\":[{\"id\":\"ktr\",\"guards\":{\"view\":\"pipelines.use\",\"edit\":\"pipelines.design\"}}],"
      + "\"restPaths\":[{\"path\":\"/plugin/studio-pipelines/api\",\"guards\":{\"view\":\"pipelines.use\","
      + "\"run\":\"pipelines.run\"},\"methods\":{\"POST\":\"run\"}}]},"
      + "\"permissions\":[{\"id\":\"pipelines.use\",\"name\":\"Use pipelines\",\"defaultRoles\":[],"
      + "\"labels\":{\"de\":\"Pipelines verwenden\"}},"
      + "{\"id\":\"pipelines.run\",\"name\":\"Run pipelines\",\"defaultRoles\":[]},"
      + "{\"id\":\"pipelines.design\",\"name\":\"Design pipelines\",\"defaultRoles\":[]}]}";
    return ManifestReader.read( new ByteArrayInputStream( json.getBytes( StandardCharsets.UTF_8 ) ) );
  }

  private static final List<Engines.State> ALL_ENGINES = Engines.states( List.of( "reporting", "studio-reporting",
    "pdi-platform-plugin", "studio-pipelines", "analytics-studio" ) );

  private static MockHttpServletResponse as( Set<String> held, String method, String uri, MockFilterChain chain )
    throws Exception {
    signIn();
    MockHttpServletRequest req = new MockHttpServletRequest( method, "/pentaho" + uri );
    req.setContextPath( "/pentaho" );
    req.addPreferredLocale( Locale.GERMAN );
    MockHttpServletResponse resp = new MockHttpServletResponse();
    List<Manifest> loaded = List.of( pipelines() );
    Predicate<String> holds = held::contains;
    new PluginAccessFilter( () -> ALL_ENGINES, () -> new PluginAccess( () -> loaded ), () -> holds )
      .doFilter( req, resp, chain );
    return resp;
  }

  @Test
  public void aGuardedPathWithoutThePermissionAnswers403NamingIt() throws Exception {
    MockFilterChain chain = new MockFilterChain();
    MockHttpServletResponse resp = as( Set.of(), "GET", "/plugin/studio-pipelines/api/runs", chain );
    assertEquals( 403, resp.getStatus() );
    assertNull( chain.getRequest() );
    JsonNode body = JSON.readTree( resp.getContentAsString() );
    assertEquals( "permission-required", body.get( "code" ).asText() );
    assertEquals( "studio-pipelines", body.get( "plugin" ).asText() );
    assertEquals( "pipelines.use", body.get( "permission" ).asText() );
    assertEquals( "the label in the user's language", "Pipelines verwenden", body.get( "label" ).asText() );
  }

  @Test
  public void theMethodDecidesTheAction() throws Exception {
    MockFilterChain read = new MockFilterChain();
    as( Set.of( "pipelines.use" ), "GET", "/plugin/studio-pipelines/api/runs", read );
    assertNotNull( "use is enough to read", read.getRequest() );
    MockHttpServletResponse post = as( Set.of( "pipelines.use" ), "POST", "/plugin/studio-pipelines/api/runs",
      new MockFilterChain() );
    assertEquals( 403, post.getStatus() );
    assertEquals( "pipelines.run", JSON.readTree( post.getContentAsString() ).get( "permission" ).asText() );
    MockFilterChain run = new MockFilterChain();
    as( Set.of( "pipelines.use", "pipelines.run" ), "POST", "/plugin/studio-pipelines/api/runs", run );
    assertNotNull( run.getRequest() );
  }

  @Test
  public void repositoryFilesOfAGuardedType() throws Exception {
    // view: the file's content and metadata
    assertEquals( 403, as( Set.of(), "GET", "/api/repo/files/:public:load.ktr", new MockFilterChain() ).getStatus() );
    assertEquals( 403, as( Set.of(), "GET", "/api/repos/:public:load.ktr/content", new MockFilterChain() ).getStatus() );
    MockFilterChain view = new MockFilterChain();
    as( Set.of( "pipelines.use" ), "GET", "/api/repo/files/:public:load.ktr/metadata", view );
    assertNotNull( view.getRequest() );
    // edit: saving needs design, on top of use
    MockHttpServletResponse save = as( Set.of( "pipelines.use" ), "PUT", "/api/repo/files/:public:load.ktr",
      new MockFilterChain() );
    assertEquals( 403, save.getStatus() );
    assertEquals( "pipelines.design", JSON.readTree( save.getContentAsString() ).get( "permission" ).asText() );
    assertEquals( 403, as( Set.of( "pipelines.use" ), "GET", "/api/repos/:public:load.ktr/editor",
      new MockFilterChain() ).getStatus() );
    // run: viewing a run's output takes the type's run guard, inherited from view here
    MockFilterChain run = new MockFilterChain();
    as( Set.of( "pipelines.use" ), "GET", "/api/repos/:public:load.ktr/viewer", run );
    assertNotNull( run.getRequest() );
    // other types and folders are untouched
    MockFilterChain other = new MockFilterChain();
    as( Set.of(), "GET", "/api/repo/files/:public:notes.txt", other );
    assertNotNull( other.getRequest() );
    MockFilterChain folder = new MockFilterChain();
    as( Set.of(), "GET", "/api/repo/files/:public/children", folder );
    assertNotNull( folder.getRequest() );
  }

  @Test
  public void otherSpellingsOfAGuardedPathAreCaught() throws Exception {
    for ( String uri : List.of( "/plugin//studio-pipelines/api/runs", "/plugin/./studio-pipelines/api/runs",
      "/plugin/studio-pipelines;jsessionid=1/api/runs", "/plugin/%73tudio-pipelines/api/runs",
      "/x/../plugin/studio-pipelines/api", "/Plugin/Studio-Pipelines/API/runs", "/api/repo/files/:public:LOAD.KTR" ) ) {
      assertEquals( uri, 403, as( Set.of(), "GET", uri, new MockFilterChain() ).getStatus() );
    }
  }

  @Test
  public void aPathThatCantBeNormalisedIsRefused() throws Exception {
    for ( String uri : List.of( "/plugin/studio-pipelines%2Fapi", "/plugin/studio-pipelines/%2e%2e/x",
      "/plugin\\studio-pipelines", "/../../etc", "/plugin/%zz", "/plugin/%2", "/plugin/%252e%252e/x" ) ) {
      MockFilterChain chain = new MockFilterChain();
      MockHttpServletResponse resp = as( Set.of( "pipelines.use" ), "GET", uri, chain );
      if ( uri.contains( "%252e" ) ) {
        // decoded once it is "%2e%2e", a name the servlets will not decode again: it passes, as a name
        assertNotNull( uri, chain.getRequest() );
        continue;
      }
      assertEquals( uri, 400, resp.getStatus() );
      assertNull( uri, chain.getRequest() );
    }
  }

  @Test
  public void aPluginThatIsntLoadedGuardsNothing() throws Exception {
    signIn();
    MockHttpServletRequest req = new MockHttpServletRequest( "GET", "/plugin/studio-pipelines/api/runs" );
    MockFilterChain chain = new MockFilterChain();
    new PluginAccessFilter( () -> ALL_ENGINES, () -> new PluginAccess( List::of ), () -> p -> false )
      .doFilter( req, new MockHttpServletResponse(), chain );
    assertNotNull( chain.getRequest() );
  }

  @Test
  public void aCheckThatFailsRefuses() throws Exception {
    signIn();
    MockHttpServletRequest req = new MockHttpServletRequest( "GET", "/plugin/studio-pipelines/api/runs" );
    MockFilterChain chain = new MockFilterChain();
    MockHttpServletResponse resp = new MockHttpServletResponse();
    List<Manifest> loaded = List.of( pipelines() );
    new PluginAccessFilter( () -> ALL_ENGINES, () -> new PluginAccess( () -> loaded ), () -> p -> {
      throw new IllegalStateException( "no policy" );
    } ).doFilter( req, resp, chain );
    assertEquals( 403, resp.getStatus() );
    assertNull( chain.getRequest() );
  }

  @Test
  public void hiddenTypesAndTheSchedulerQuestion() throws Exception {
    List<Manifest> loaded = List.of( pipelines() );
    PluginAccess access = new PluginAccess( () -> loaded ) {
      @Override
      Set<String> heldBy( String userName ) {
        return "suzy".equals( userName ) ? Set.of( "pipelines.use" ) : "unknown".equals( userName ) ? null : Set.of();
      }
    };
    assertEquals( Set.of( "ktr" ), access.hiddenTypes( p -> false ) );
    assertEquals( Set.of(), access.hiddenTypes( Set.of( "pipelines.use" )::contains ) );
    assertEquals( java.util.Optional.empty(), access.missingToRun( "suzy", "/public/load.ktr" ) );
    assertEquals( "pipelines.use", access.missingToRun( "pat", "/public/load.ktr" ).orElseThrow().permission() );
    assertEquals( "Use pipelines", access.missingToRun( "pat", "/public/load.ktr" ).orElseThrow().name() );
    assertEquals( java.util.Optional.empty(), access.missingToRun( "pat", "/public/sales.prpt" ) );
    assertEquals( "roles that can't be read decide nothing", java.util.Optional.empty(),
      access.missingToRun( "unknown", "/public/load.ktr" ) );
  }
}
