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
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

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

  /** CWBA-1116: the runtime declares reporting.use; the designer requires it and guards its API with it. */
  static Manifest reportingRuntime() throws Exception {
    return read( "{\"manifestVersion\":1,\"id\":\"reporting\",\"name\":\"Reporting\",\"version\":\"1.0.0\","
      + "\"vendor\":\"Test\",\"kind\":\"server\",\"license\":\"none\",\"requires\":{\"helix\":\">=1.0.0 <2.0.0\"},"
      + "\"provides\":{\"contentTypes\":[{\"id\":\"prpt\",\"guards\":{\"view\":\"reporting.use\"}}]},"
      + "\"permissions\":[{\"id\":\"reporting.use\",\"name\":\"Use reports\",\"defaultRoles\":[],"
      + "\"labels\":{\"de\":\"Berichte verwenden\"}}]}" );
  }

  static Manifest reportingDesigner() throws Exception {
    return read( "{\"manifestVersion\":1,\"id\":\"studio-reporting\",\"name\":\"Studio Reporting\",\"version\":\"1.0.0\","
      + "\"vendor\":\"Test\",\"kind\":\"server\",\"license\":\"none\",\"requires\":{\"helix\":\">=1.0.0 <2.0.0\","
      + "\"plugins\":[{\"id\":\"reporting\",\"permissions\":[\"reporting.use\"]}]},"
      + "\"provides\":{\"contentTypes\":[{\"id\":\"xtable\",\"guards\":{\"view\":\"reporting.use\"}}],"
      + "\"restPaths\":[{\"path\":\"/plugin/studio-reporting/api\",\"guards\":{\"view\":\"reporting.use\"}}]}}" );
  }

  static Manifest read( String json ) throws Exception {
    return ManifestReader.read( new ByteArrayInputStream( json.getBytes( StandardCharsets.UTF_8 ) ) );
  }

  /** A request by a user holding {@code held}, with these plugins loaded. */
  private static MockHttpServletResponse with( List<Manifest> loaded, Predicate<String> held, String uri,
                                               MockFilterChain chain ) throws Exception {
    signIn();
    MockHttpServletRequest req = new MockHttpServletRequest( "GET", "/pentaho" + uri );
    req.setContextPath( "/pentaho" );
    req.addPreferredLocale( Locale.GERMAN );
    MockHttpServletResponse resp = new MockHttpServletResponse();
    new PluginAccessFilter( () -> ALL_ENGINES, () -> new PluginAccess( () -> loaded ), () -> held )
      .doFilter( req, resp, chain );
    return resp;
  }

  @Test
  public void aGuardUsingARequiredPluginsPermissionFollowsThatPermission() throws Exception {
    List<Manifest> both = List.of( reportingRuntime(), reportingDesigner() );
    MockFilterChain passed = new MockFilterChain();
    with( both, Set.of( "reporting.use" )::contains, "/plugin/studio-reporting/api/report", passed );
    assertNotNull( passed.getRequest() );

    MockFilterChain refused = new MockFilterChain();
    MockHttpServletResponse resp = with( both, p -> false, "/plugin/studio-reporting/api/report", refused );
    assertEquals( 403, resp.getStatus() );
    assertNull( refused.getRequest() );
    JsonNode body = JSON.readTree( resp.getContentAsString() );
    assertEquals( "studio-reporting", body.get( "plugin" ).asText() );
    assertEquals( "reporting.use", body.get( "permission" ).asText() );
    assertEquals( "the label comes from the plugin that declares it", "Berichte verwenden", body.get( "label" ).asText() );
  }

  @Test
  public void withTheDeclaringPluginMissingTheGuardRefusesEveryoneAdministratorsToo() throws Exception {
    // the runtime is removed or turned off: its permission isn't registered, so no role holds it. An administrator
    // holds every registered permission, which here is none of the designer's
    List<Manifest> designerOnly = List.of( reportingDesigner() );
    Set<String> registered = new java.util.HashSet<>();
    designerOnly.forEach( m -> m.permissions().forEach( p -> registered.add( p.id() ) ) );
    MockFilterChain chain = new MockFilterChain();
    MockHttpServletResponse resp = with( designerOnly, registered::contains, "/plugin/studio-reporting/api/report", chain );
    assertEquals( 403, resp.getStatus() );
    assertNull( chain.getRequest() );
    JsonNode body = JSON.readTree( resp.getContentAsString() );
    assertEquals( "reporting.use", body.get( "permission" ).asText() );
    assertEquals( "an undeclared permission shows its id", "reporting.use", body.get( "label" ).asText() );
  }

  // CWBA-1116, fail closed: a file type whose plugin is out is refused to everyone; an administrator may still manage it

  static final String ADMIN = PluginAccess.ADMINISTRATOR;

  private static MockHttpServletResponse closedCall( List<Manifest> loaded, List<Manifest> absent,
                                                     List<Engines.State> engines, Predicate<String> held,
                                                     String method, String uri, MockFilterChain chain )
    throws Exception {
    signIn();
    MockHttpServletRequest req = new MockHttpServletRequest( method, "/pentaho" + uri );
    req.setContextPath( "/pentaho" );
    MockHttpServletResponse resp = new MockHttpServletResponse();
    PluginAccess access = new PluginAccess( () -> loaded, () -> absent, () -> engines,
      new PluginRoutes( PluginAccess.NO_LOOKUP ) );
    new PluginAccessFilter( () -> engines, () -> access, () -> held ).doFilter( req, resp, chain );
    return resp;
  }

  private static void refused( MockHttpServletResponse resp, MockFilterChain chain, String code, String what ) throws Exception {
    assertEquals( what, 404, resp.getStatus() );
    assertNull( what, chain.getRequest() );
    assertEquals( what, code, JSON.readTree( resp.getContentAsString() ).get( "code" ).asText() );
  }

  @Test
  public void theFilesOfAPluginThatIsTurnedOffAreRefusedToEveryone() throws Exception {
    // studio-reporting is on the server but didn't load: .xtable falls back to nothing
    List<Manifest> absent = List.of( reportingDesigner() );
    for ( Predicate<String> who : List.<Predicate<String>>of( p -> false, Set.of( "reporting.use" )::contains,
      Set.of( ADMIN, "reporting.use" )::contains ) ) {
      for ( String[] c : new String[][] { { "GET", "/api/repo/files/:public:a.xtable" },
        { "GET", "/api/repo/files/:public:a.xtable/download" }, { "PUT", "/api/repo/files/:public:a.xtable" },
        { "GET", "/api/repos/:public:a.xtable/viewer" }, { "GET", "/api/repos/:public:a.xtable/content" } } ) {
        MockFilterChain chain = new MockFilterChain();
        MockHttpServletResponse resp = closedCall( List.of(), absent, ALL_ENGINES, who, c[0], c[1], chain );
        refused( resp, chain, PluginAccessFilter.PLUGIN_UNAVAILABLE, c[0] + " " + c[1] );
        assertEquals( "studio-reporting", JSON.readTree( resp.getContentAsString() ).get( "plugin" ).asText() );
      }
    }
  }

  @Test
  public void anAdministratorMayStillManageTheFilesOfAPluginThatIsOut() throws Exception {
    List<Manifest> absent = List.of( reportingDesigner() );
    Predicate<String> admin = Set.of( ADMIN )::contains;
    for ( String[] c : new String[][] { { "PUT", "/api/repo/files/:public:a.xtable/rename" },
      { "PUT", "/api/repo/files/:public:a.xtable/move" }, { "GET", "/api/repo/files/:public:a.xtable/properties" },
      { "GET", "/api/repo/files/:public:a.xtable/acl" }, { "PUT", "/api/repo/files/delete" },
      { "GET", "/api/repo/files/:public/download" } } ) {
      MockFilterChain chain = new MockFilterChain();
      closedCall( List.of(), absent, ALL_ENGINES, admin, c[0], c[1], chain );
      assertNotNull( c[0] + " " + c[1], chain.getRequest() );
    }
    // the same operations are refused to anyone else, who doesn't see the files at all
    MockFilterChain chain = new MockFilterChain();
    refused( closedCall( List.of(), absent, ALL_ENGINES, Set.of( "reporting.use" )::contains, "PUT",
      "/api/repo/files/:public:a.xtable/rename", chain ), chain, PluginAccessFilter.PLUGIN_UNAVAILABLE, "rename" );
    PluginAccess access = new PluginAccess( List::of, () -> absent, () -> ALL_ENGINES,
      new PluginRoutes( PluginAccess.NO_LOOKUP ) );
    assertTrue( access.hiddenTypes( p -> false ).contains( "xtable" ) );
    assertFalse( "an administrator still sees them", access.hiddenTypes( admin ).contains( "xtable" ) );
    assertTrue( "listings ask about them", access.guardedTypes().contains( "xtable" ) );
    assertEquals( "plugin:studio-reporting",
      access.missingToRunOrFail( "anyone", "/public/a.xtable" ).orElseThrow().permission() );
  }

  @Test
  public void aTypeAnotherLoadedPluginServesStaysOpen() throws Exception {
    // a plugin that is out doesn't close a type a loaded plugin declares too
    MockFilterChain chain = new MockFilterChain();
    closedCall( List.of( reportingRuntime() ), List.of( read( "{\"manifestVersion\":1,\"id\":\"old-viewer\","
      + "\"name\":\"Old\",\"version\":\"1.0.0\",\"vendor\":\"Test\",\"kind\":\"server\",\"license\":\"none\","
      + "\"requires\":{\"helix\":\">=1.0.0 <2.0.0\"},\"provides\":{\"contentTypes\":[\"prpt\"]}}" ) ),
      ALL_ENGINES, Set.of( "reporting.use" )::contains, "GET", "/api/repo/files/:public:a.prpt/download", chain );
    assertNotNull( chain.getRequest() );
  }

  @Test
  public void withTheEngineFolderGoneItsFilesAreRefusedToEveryone() throws Exception {
    // the reporting runtime's folder is gone: .prpt and .xtable are closed, even though the designer's manifest is there
    List<Engines.State> noRuntime = Engines.states( List.of( "studio-reporting", "pdi-platform-plugin",
      "studio-pipelines", "analytics-studio" ) );
    for ( Predicate<String> who : List.<Predicate<String>>of( p -> false, Set.of( ADMIN, "reporting.use" )::contains ) ) {
      for ( String uri : List.of( "/api/repo/files/:public:a.prpt/download", "/api/repo/files/:public:b.xtable",
        "/api/repos/:public:a.prpt/viewer" ) ) {
        MockFilterChain chain = new MockFilterChain();
        MockHttpServletResponse resp = closedCall( List.of(), List.of( reportingDesigner() ), noRuntime, who, "GET",
          uri, chain );
        refused( resp, chain, PluginAccessFilter.NOT_INSTALLED, uri );
        assertEquals( "reporting", JSON.readTree( resp.getContentAsString() ).get( "engine" ).asText() );
      }
    }
    MockFilterChain chain = new MockFilterChain();
    closedCall( List.of(), List.of(), noRuntime, Set.of( ADMIN )::contains, "PUT",
      "/api/repo/files/:public:a.prpt/rename", chain );
    assertNotNull( "an administrator may still rename it", chain.getRequest() );
    PluginAccess access = new PluginAccess( List::of, List::of, () -> noRuntime,
      new PluginRoutes( PluginAccess.NO_LOOKUP ) );
    assertEquals( Set.of( "prpt", "prpti", "xtable" ), access.hiddenTypes( p -> false ) );
    assertEquals( Set.of(), access.hiddenTypes( Set.of( ADMIN )::contains ) );
    // other engines' files are untouched
    MockFilterChain ktr = new MockFilterChain();
    closedCall( List.of(), List.of(), noRuntime, p -> false, "GET", "/api/repo/files/:public:a.ktr/download", ktr );
    assertNotNull( ktr.getRequest() );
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
    // the strict form, for the check before a scheduled run: can't tell is not a yes
    assertEquals( "pipelines.use", access.missingToRunOrFail( "pat", "/public/load.ktr" ).orElseThrow().permission() );
    assertEquals( java.util.Optional.empty(), access.missingToRunOrFail( "suzy", "/public/load.ktr" ) );
    assertEquals( "an unguarded type needs no roles", java.util.Optional.empty(),
      access.missingToRunOrFail( "unknown", "/public/sales.prpt" ) );
    try {
      access.missingToRunOrFail( "unknown", "/public/load.ktr" );
      org.junit.Assert.fail( "can't tell" );
    } catch ( com.crosswalkdata.platform.api.permissions.IPluginAccess.CannotCheck expected ) {
      // ask again later
    }
  }

  // CWBA-1130 review: every other route into a plugin

  /** The server as the other servlets see it: studio-pipelines serves /studio-pipelines/…, has an upload bean and a
   * GWT service; analytics-studio guards its analysis files. */
  private static final PluginRoutes ROUTES = new PluginRoutes( new PluginRoutes.Lookup() {
    @Override
    public String servicePlugin( String path ) {
      return path.startsWith( "/studio-pipelines/" ) ? "studio-pipelines" : null;
    }

    @Override
    public String beanOwner( String beanId ) {
      return beanId.equals( "pipelinesGenerator" ) || beanId.equals( "pipelineUploader" ) ? "studio-pipelines" : null;
    }

    @Override
    public String gwtServiceOwner( String serviceId ) {
      return serviceId.equals( "pipelineService" ) ? "studio-pipelines" : null;
    }

    @Override
    public boolean isPlugin( String id ) {
      return id.equals( "studio-pipelines" ) || id.equals( "analytics-studio" );
    }
  } );

  static Manifest analysis() throws Exception {
    String json = "{\"manifestVersion\":1,\"id\":\"analytics-studio\",\"name\":\"Analysis\",\"version\":\"1.0.0\","
      + "\"vendor\":\"Test\",\"kind\":\"server\",\"license\":\"none\",\"requires\":{\"helix\":\">=1.0.0 <2.0.0\"},"
      + "\"provides\":{\"contentTypes\":[{\"id\":\"xanalyzer\",\"guards\":{\"view\":\"analysis.use\"}},"
      + "{\"id\":\"xaction\",\"guards\":{\"run\":\"analysis.use\"}}]},"
      + "\"permissions\":[{\"id\":\"analysis.use\",\"name\":\"Use analysis\",\"defaultRoles\":[]}]}";
    return ManifestReader.read( new ByteArrayInputStream( json.getBytes( StandardCharsets.UTF_8 ) ) );
  }

  private static MockHttpServletResponse via( Set<String> held, String method, String uri, MockFilterChain chain,
                                              String... params ) throws Exception {
    signIn();
    MockHttpServletRequest req = new MockHttpServletRequest( method, "/pentaho" + uri );
    req.setContextPath( "/pentaho" );
    for ( int i = 0; i + 1 < params.length; i += 2 ) {
      req.addParameter( params[ i ], params[ i + 1 ] );
    }
    MockHttpServletResponse resp = new MockHttpServletResponse();
    List<Manifest> loaded = List.of( pipelines(), analysis() );
    Predicate<String> holds = held::contains;
    new PluginAccessFilter( () -> ALL_ENGINES, () -> new PluginAccess( () -> loaded, ROUTES ), () -> holds )
      .doFilter( req, resp, chain );
    return resp;
  }

  @Test
  public void aGuardedPluginThroughEachOtherRouteAnswers403() throws Exception {
    for ( String[] call : List.of(
      new String[] { "GET", "/content/studio-pipelines/api/runs" },     // GenericServlet, lines up with the guard
      new String[] { "GET", "/content/pipelinesGenerator/x" },          // a content generator of the plugin
      new String[] { "POST", "/api/repos/studio-pipelines/pipelinesGenerator" }, // RepositoryResource RPC route
      new String[] { "POST", "/webservices/plugins/studio-pipelines/runService" },
      new String[] { "POST", "/gwtrpc/studio-pipelines/pipelineService" },
      new String[] { "POST", "/upload/pipelineUploader" } ) ) {
      MockFilterChain chain = new MockFilterChain();
      MockHttpServletResponse resp = via( Set.of(), call[ 0 ], call[ 1 ], chain );
      assertEquals( call[ 1 ], 403, resp.getStatus() );
      assertNull( call[ 1 ], chain.getRequest() );
      assertEquals( call[ 1 ], "studio-pipelines", JSON.readTree( resp.getContentAsString() ).get( "plugin" ).asText() );
    }
  }

  @Test
  public void anotherRouteNeedsWhatThePluginsGuardedPathsNeed() throws Exception {
    // lines up with /plugin/studio-pipelines/api: a GET needs use only
    MockFilterChain read = new MockFilterChain();
    via( Set.of( "pipelines.use" ), "GET", "/content/studio-pipelines/api/runs", read );
    assertNotNull( read.getRequest() );
    // doesn't line up: every permission the plugin's guarded paths need for a POST (use and run)
    MockHttpServletResponse post = via( Set.of( "pipelines.use" ), "POST", "/upload/pipelineUploader",
      new MockFilterChain() );
    assertEquals( 403, post.getStatus() );
    assertEquals( "pipelines.run", JSON.readTree( post.getContentAsString() ).get( "permission" ).asText() );
    MockFilterChain both = new MockFilterChain();
    via( Set.of( "pipelines.use", "pipelines.run" ), "POST", "/upload/pipelineUploader", both );
    assertNotNull( both.getRequest() );
  }

  @Test
  public void routesThatReachNoPluginPass() throws Exception {
    for ( String uri : List.of( "/content/getImage", "/content/GetResource", "/webservices/unifiedRepository",
      "/gwtrpc/x/unknownService", "/upload/unknownBean", "/api/repos/:public:notes.txt/content", "/content" ) ) {
      MockFilterChain chain = new MockFilterChain();
      via( Set.of(), "GET", uri, chain );
      assertNotNull( uri, chain.getRequest() );
    }
  }

  @Test
  public void analysisQueriesNeedWhatRunningAnalysisNeeds() throws Exception {
    MockHttpServletResponse resp = via( Set.of(), "POST", "/Xmla", new MockFilterChain() );
    assertEquals( 403, resp.getStatus() );
    assertEquals( "analysis.use", JSON.readTree( resp.getContentAsString() ).get( "permission" ).asText() );
    MockFilterChain ok = new MockFilterChain();
    via( Set.of( "analysis.use" ), "POST", "/Xmla", ok );
    assertNotNull( ok.getRequest() );
  }

  @Test
  public void xactionServletsCheckTheFileTheyRun() throws Exception {
    for ( String servlet : List.of( "/ViewAction", "/ServiceAction", "/ServiceActionService",
      "/SolutionEngineInteractivityService" ) ) {
      assertEquals( servlet, 403, via( Set.of(), "GET", servlet, new MockFilterChain(),
        "solution", "public", "path", "x", "action", "report.xaction" ).getStatus() );
      assertEquals( servlet, 403, via( Set.of(), "GET", servlet, new MockFilterChain(),
        "path", "/public/x/report.xaction" ).getStatus() );
      MockFilterChain other = new MockFilterChain();
      via( Set.of(), "GET", servlet, other, "path", "/public/x/notes.txt" );
      assertNotNull( servlet, other.getRequest() );
    }
  }

  @Test
  public void aMissingEngineAnswers404ThroughTheOtherRoutes() throws Exception {
    List<Engines.State> none = Engines.states( List.of() );
    for ( String path : List.of( "/content/reporting/x", "/api/repos/pdi-platform-plugin/run",
      "/webservices/plugins/analytics-studio/svc" ) ) {
      assertNotNull( path, PluginAccessFilter.missing( path, none ) );
    }
    assertNull( PluginAccessFilter.missing( "/content/getImage", none ) );
    // the Analysis query service is Mondrian, which the server carries, not the Analysis plugin
    assertNull( PluginAccessFilter.missing( "/Xmla", none ) );
    assertNull( PluginAccessFilter.missing( "/Xmla", ALL_ENGINES ) );
  }

  // the CI server: no analytics-studio, but Mondrian and its query service are there

  private static MockHttpServletResponse xmla( List<Engines.State> states, boolean mondrian, Predicate<String> holds,
                                               List<Manifest> loaded, MockFilterChain chain ) throws Exception {
    MockHttpServletRequest req = new MockHttpServletRequest( "POST", "/pentaho/Xmla" );
    req.setContextPath( "/pentaho" );
    MockHttpServletResponse resp = new MockHttpServletResponse();
    new PluginAccessFilter( () -> states, () -> new PluginAccess( () -> loaded ), () -> holds, () -> mondrian )
      .doFilter( req, resp, chain );
    return resp;
  }

  @Test
  public void theQueryServiceWorksWithoutTheAnalysisPluginWhenMondrianIsThere() throws Exception {
    signIn();
    MockFilterChain chain = new MockFilterChain();
    MockHttpServletResponse resp = xmla( Engines.states( List.of() ), true, p -> false, List.of(), chain );
    assertEquals( 200, resp.getStatus() );
    assertNotNull( "it goes on to the query service", chain.getRequest() );
  }

  @Test
  public void theQueryServiceIsNotInstalledOnlyWithoutMondrian() throws Exception {
    signIn();
    MockFilterChain chain = new MockFilterChain();
    MockHttpServletResponse resp = xmla( ALL_ENGINES, false, p -> true, List.of(), chain );
    assertEquals( 404, resp.getStatus() );
    assertNull( chain.getRequest() );
    JsonNode body = JSON.readTree( resp.getContentAsString() );
    assertEquals( "engine-not-installed", body.get( "code" ).asText() );
    assertEquals( "analysis", body.get( "engine" ).asText() );
  }

  @Test
  public void theQueryServiceStillNeedsTheAnalysisRunPermissionWhenOneIsDeclared() throws Exception {
    signIn();
    List<Manifest> loaded = List.of( analysis() );
    MockFilterChain refused = new MockFilterChain();
    assertEquals( 403, xmla( ALL_ENGINES, true, p -> false, loaded, refused ).getStatus() );
    assertNull( refused.getRequest() );
    MockFilterChain allowed = new MockFilterChain();
    assertEquals( 200, xmla( ALL_ENGINES, true, Set.of( "analysis.use" )::contains, loaded, allowed ).getStatus() );
    assertNotNull( allowed.getRequest() );
  }
}
