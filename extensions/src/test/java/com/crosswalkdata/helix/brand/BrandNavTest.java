/* SPDX-FileCopyrightText: 2027 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.helix.brand;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.ByteArrayInputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

/**
 * Navigation rules per role (CWBA-1498): what the brand pack stores, how a user's rule is found (the first that
 * matches), the Manage Branding guard, the start page (never another site), and where the rules are (not) shown.
 */
public class BrandNavTest {

  @Rule
  public TemporaryFolder tmp = new TemporaryFolder();

  static final ObjectMapper JSON = new ObjectMapper();
  BrandService service;

  @Before
  public void setUp() throws Exception {
    BrandContractTest.load();
    service = new BrandService( tmp.getRoot().toPath().resolve( "helix-brand" ), BrandStore.DEFAULT_TENANT,
      new BrandServiceTest.TestClock(), new BrandValidator() );
  }

  static ObjectNode acme() throws Exception {
    return (ObjectNode) BrandContractTest.sample( "acme-analytics" ).deepCopy();
  }

  static ObjectNode rule( String... roles ) {
    ObjectNode r = JSON.createObjectNode();
    ArrayNode a = r.putArray( "roles" );
    for ( String s : roles ) {
      a.add( s );
    }
    return r;
  }

  static ObjectNode layout( ObjectNode brand, ObjectNode... rules ) {
    ObjectNode l = (ObjectNode) brand.path( "layout" );
    ArrayNode a = l.putArray( "roles" );
    for ( ObjectNode r : rules ) {
      a.add( r );
    }
    return l;
  }

  @SuppressWarnings( "unchecked" )
  static List<String> list( Map<String, Object> nav, String key ) {
    return (List<String>) nav.get( key );
  }

  // ------------------------------------------------------------------ the sample and the schema

  @Test
  public void theSampleHasRulesAndFitsTheSchema() throws Exception {
    JsonNode l = acme().path( "layout" );
    assertTrue( l.path( "roles" ).size() >= 2 );
    assertTrue( l.path( "navLinks" ).size() >= 1 );
    assertTrue( l.path( "startPage" ).isTextual() );
    assertEquals( List.of(), BrandSchema.get().validate( acme() ) );
  }

  @Test
  public void theSchemaRefusesBadRules() throws Exception {
    List<ObjectNode> bad = new ArrayList<>();
    bad.add( rule() ); // no roles
    ObjectNode badId = rule( "Analyst" );
    badId.putArray( "hideAreas" ).add( "Schedules Area" );
    bad.add( badId );
    ObjectNode extra = rule( "Analyst" );
    extra.put( "grant", "everything" );
    bad.add( extra );
    ObjectNode htmlLabel = rule( "Analyst" );
    htmlLabel.putArray( "navLinks" ).addObject().put( "id", "x" ).put( "label", "<b>x</b>" ).put( "url", "/x" );
    bad.add( htmlLabel );
    ObjectNode ctrlRole = rule( "Ana\nlyst" );
    bad.add( ctrlRole );
    for ( ObjectNode r : bad ) {
      ObjectNode b = acme();
      layout( b, r );
      assertFalse( r.toString(), BrandSchema.get().validate( b ).isEmpty() );
    }
  }

  // ------------------------------------------------------------------ the start page: a console path, nothing else

  static final List<String> BAD_START_PAGES = List.of( "https://evil.example", "http://evil.example/files",
    "//evil.example", "///evil.example", "/\\evil.example", "\\\\evil.example", "\\/evil.example", "javascript:alert(1)",
    "JAVASCRIPT:alert(1)", "data:text/html,x", "evil.example", "files", "", " /files", "/files\n", "/files\t",
    "/files//x", "/%2F%2Fevil.example", "/%2f/evil.example", "/%5Cevil.example", "/%5cevil.example",
    "/files?next=//evil", "/\u0000files", "/files#//evil", "/" + "x".repeat( 300 ), "/\u202efiles", "/fi les",
    "/files\"onload=x", "/files<script>", "mailto:a@b.example" );

  @Test
  public void theStartPageIsOnlyEverAConsolePath() throws Exception {
    for ( String ok : List.of( "/home", "/files", "/files?path=%2Fpublic%2FQuarterly", "/schedules", "/datasets",
      "/p/acme-dashboards", "/admin?tab=branding" ) ) {
      assertNull( ok, BrandNav.startPageProblem( ok ) );
      ObjectNode b = acme();
      ( (ObjectNode) b.path( "layout" ) ).put( "startPage", ok );
      assertEquals( ok, List.of(), BrandSchema.get().validate( b ) );
    }
    for ( String bad : BAD_START_PAGES ) {
      assertNotNull( bad, BrandNav.startPageProblem( bad ) );
      // refused by the schema and by the check, for everyone's start page and a rule's
      ObjectNode b = acme();
      ( (ObjectNode) b.path( "layout" ) ).put( "startPage", bad );
      assertFalse( bad, BrandSchema.get().validate( b ).isEmpty() && noErrors( b ) );
      ObjectNode r = acme();
      layout( r, rule( "Analyst" ).put( "startPage", bad ) );
      assertFalse( bad, BrandSchema.get().validate( r ).isEmpty() && noErrors( r ) );
    }
  }

  private static boolean noErrors( JsonNode brand ) {
    List<BrandProblem> errors = new ArrayList<>();
    BrandNav.check( brand, errors, new ArrayList<>(), null );
    return errors.isEmpty();
  }

  @Test
  public void aStartPageThatSlipsPastTheSchemaIsNeverServed() throws Exception {
    // even a brand.json written by hand into the folder can't make the bootstrap send a user elsewhere
    for ( String bad : BAD_START_PAGES ) {
      ObjectNode b = acme();
      ( (ObjectNode) b.path( "layout" ) ).put( "startPage", bad );
      layout( b, rule( "*" ).put( "startPage", bad ) );
      assertNull( bad, BrandNav.resolve( b, null, List.of( "Analyst" ), false ).get( "startPage" ) );
    }
  }

  // ------------------------------------------------------------------ which rule a user gets

  @Test
  public void theFirstRuleThatMatchesOneOfTheUsersRolesWins() throws Exception {
    ObjectNode b = acme();
    ObjectNode analysts = rule( "Business Analyst" ).put( "startPage", "/files" );
    analysts.putArray( "hideAreas" ).add( "schedules" );
    ObjectNode authors = rule( "Report Author", "Business Analyst" ).put( "startPage", "/home" );
    authors.putArray( "hideAreas" ).add( "datasets" );
    ObjectNode everyone = rule( "*" ).put( "startPage", "/schedules" );
    everyone.putArray( "hideNewItems" ).add( "upload" );
    layout( b, analysts, authors, everyone );

    Map<String, Object> both = BrandNav.resolve( b, null, List.of( "Report Author", "Business Analyst" ), false );
    assertEquals( 0, both.get( "rule" ) );
    assertEquals( List.of( "schedules" ), list( both, "hideAreas" ) );
    assertEquals( "/files", both.get( "startPage" ) );

    Map<String, Object> author = BrandNav.resolve( b, null, List.of( "Report Author" ), false );
    assertEquals( 1, author.get( "rule" ) );
    assertEquals( List.of( "datasets" ), list( author, "hideAreas" ) );

    Map<String, Object> other = BrandNav.resolve( b, null, List.of( "Power User" ), false );
    assertEquals( 2, other.get( "rule" ) );
    assertEquals( List.of( "upload" ), list( other, "hideNewItems" ) );
    assertEquals( "/schedules", other.get( "startPage" ) );
  }

  @Test
  public void withoutAMatchingRuleOnlyTheGlobalLinksAndStartPageApply() throws Exception {
    ObjectNode b = acme();
    ObjectNode l = layout( b, rule( "Business Analyst" ).put( "startPage", "/files" ) );
    l.put( "startPage", "/home" );
    Map<String, Object> nav = BrandNav.resolve( b, null, List.of( "Power User" ), false );
    assertNull( nav.get( "rule" ) );
    assertEquals( List.of(), list( nav, "hideAreas" ) );
    assertEquals( List.of(), list( nav, "hideNewItems" ) );
    assertEquals( List.of(), list( nav, "hideAdminTabs" ) );
    assertEquals( "/home", nav.get( "startPage" ) );
    assertEquals( l.path( "navLinks" ).size(), ( (List<?>) nav.get( "navLinks" ) ).size() );
  }

  @Test
  public void aPackWithoutRulesHidesNothing() throws Exception {
    Map<String, Object> nav = BrandNav.resolve( BrandPack.helixDefault().brand(), null, List.of( "Admin" ), true );
    assertEquals( List.of(), list( nav, "hideAreas" ) );
    assertEquals( List.of(), nav.get( "navLinks" ) );
    assertNull( nav.get( "startPage" ) );
    assertNull( nav.get( "rule" ) );
  }

  @Test
  public void roleNamesMatchExactly() throws Exception {
    ObjectNode b = acme();
    ObjectNode r = rule( "Analyst" );
    r.putArray( "hideAreas" ).add( "files" );
    layout( b, r );
    assertNull( BrandNav.resolve( b, null, List.of( "analyst" ), false ).get( "rule" ) );
    assertNull( BrandNav.resolve( b, null, List.of( "Analyst " ), false ).get( "rule" ) );
    assertEquals( 0, BrandNav.resolve( b, null, List.of( "Analyst" ), false ).get( "rule" ) );
  }

  @Test
  public void linksAreTheGlobalOnesThenTheRulesInTheirLanguage() throws Exception {
    ObjectNode b = acme();
    ObjectNode r = rule( "*" );
    r.putArray( "navLinks" ).addObject().put( "id", "wiki" ).put( "label", "Team wiki" )
      .put( "url", "https://wiki.acme.example" );
    layout( b, r );
    ( (ObjectNode) b.path( "localized" ).path( "de" ) ).putObject( "navLinks" ).put( "wiki", "Team-Wiki" );
    @SuppressWarnings( "unchecked" )
    List<Map<String, Object>> en = (List<Map<String, Object>>) BrandNav.resolve( b, null, List.of( "x" ), false )
      .get( "navLinks" );
    @SuppressWarnings( "unchecked" )
    List<Map<String, Object>> de = (List<Map<String, Object>>) BrandNav.resolve( b, "de", List.of( "x" ), false )
      .get( "navLinks" );
    int global = b.path( "layout" ).path( "navLinks" ).size();
    assertEquals( global + 1, en.size() );
    assertEquals( "wiki", en.get( global ).get( "id" ) );
    assertEquals( "Team wiki", en.get( global ).get( "label" ) );
    assertEquals( "Team-Wiki", de.get( global ).get( "label" ) );
    assertEquals( "https://wiki.acme.example", de.get( global ).get( "url" ) );
  }

  // ------------------------------------------------------------------ nobody locks themselves out

  @Test
  public void aRuleNeverHidesBrandingFromSomeoneWhoManagesIt() throws Exception {
    ObjectNode b = acme();
    ObjectNode r = rule( "*" );
    r.putArray( "hideAreas" ).add( "admin" ).add( "schedules" );
    r.putArray( "hideAdminTabs" ).add( "branding" ).add( "mail" );
    layout( b, r );
    Map<String, Object> manager = BrandNav.resolve( b, null, List.of( "Administrator" ), true );
    assertEquals( List.of( "schedules" ), list( manager, "hideAreas" ) );
    assertEquals( List.of( "mail" ), list( manager, "hideAdminTabs" ) );
    Map<String, Object> user = BrandNav.resolve( b, null, List.of( "Analyst" ), false );
    assertEquals( List.of( "admin", "schedules" ), list( user, "hideAreas" ) );
    assertEquals( List.of( "branding", "mail" ), list( user, "hideAdminTabs" ) );
  }

  // ------------------------------------------------------------------ checks

  @Test
  public void linksAreCheckedLikeTheOtherBrandLinks() throws Exception {
    ObjectNode b = acme();
    ObjectNode r = rule( "*" );
    r.putArray( "navLinks" ).addObject().put( "id", "x" ).put( "label", "X" ).put( "url", "https://a:b@x.example" );
    layout( b, r );
    List<BrandProblem> errors = new ArrayList<>();
    BrandNav.check( b, errors, new ArrayList<>(), null );
    assertEquals( errors.toString(), 1, errors.size() );
    assertEquals( "layout.roles[0].navLinks[0].url", errors.get( 0 ).field() );
  }

  @Test
  public void duplicatesAreErrors() throws Exception {
    ObjectNode b = acme();
    ObjectNode r = rule( "Analyst", "Analyst" );
    r.putArray( "hideAreas" ).add( "files" ).add( "files" );
    r.putArray( "navLinks" ).addObject().put( "id", "x" ).put( "label", "X" ).put( "url", "/x" );
    ( (ArrayNode) r.path( "navLinks" ) ).addObject().put( "id", "x" ).put( "label", "Y" ).put( "url", "/y" );
    layout( b, r );
    List<BrandProblem> errors = new ArrayList<>();
    BrandNav.check( b, errors, new ArrayList<>(), null );
    List<String> fields = errors.stream().map( BrandProblem::field ).toList();
    assertTrue( fields.toString(), fields.contains( "layout.roles[0].roles" ) );
    assertTrue( fields.toString(), fields.contains( "layout.roles[0].hideAreas" ) );
    assertTrue( fields.toString(), fields.contains( "layout.roles[0].navLinks" ) );
  }

  @Test
  public void theOrderProblemsAndUnknownRolesAreWarnings() throws Exception {
    ObjectNode b = acme();
    layout( b, rule( "*" ), rule( "Analyst" ), rule( "Analyst", "Ghost" ) );
    List<BrandProblem> errors = new ArrayList<>();
    List<BrandProblem> warnings = new ArrayList<>();
    BrandNav.check( b, errors, warnings, Set.of( "Analyst", "Administrator" ) );
    assertEquals( List.of(), errors );
    List<String> codes = warnings.stream().map( BrandProblem::rule ).toList();
    assertTrue( codes.toString(), codes.contains( "NAV_RULE_UNREACHABLE" ) ); // after "*", nothing applies
    assertTrue( codes.toString(), codes.contains( "NAV_ROLE_UNKNOWN" ) ); // Ghost
    // without a role list (LDAP down, tests) nothing is said about roles
    List<BrandProblem> quiet = new ArrayList<>();
    BrandNav.check( b, new ArrayList<>(), quiet, null );
    assertFalse( quiet.stream().anyMatch( p -> p.rule().equals( "NAV_ROLE_UNKNOWN" ) ) );
  }

  @Test
  public void theValidatorRunsTheChecks() throws Exception {
    ObjectNode b = acme();
    ObjectNode r = rule( "*" );
    r.putArray( "navLinks" ).addObject().put( "id", "x" ).put( "label", "X" ).put( "url", "https://a:b@x.example" );
    layout( b, r );
    BrandValidator.Result res = new BrandValidator().validate( new BrandPack( b, service.published().pack()
      .files() ) );
    assertTrue( res.errors().toString(), res.errors().stream().anyMatch( p -> p.field().startsWith( "layout.roles" ) ) );
  }

  // ------------------------------------------------------------------ where the rules are shown

  @Test
  public void thePublicBrandHasNoRulesAndTheBootstrapHasOnlyTheUsers() throws Exception {
    service.importZip( new ByteArrayInputStream( BrandZipTest.zip( BrandZipTest.sampleEntries( "acme-analytics" ),
      false ) ), "admin", false );
    service.publish( "admin", null );
    String pub = JSON.writeValueAsString( BrandView.publicView( service.published(), service.tokenMap(), "/pentaho",
      null ) );
    JsonNode sample = BrandContractTest.sample( "acme-analytics" );
    for ( JsonNode rule : sample.path( "layout" ).path( "roles" ) ) {
      for ( JsonNode role : rule.path( "roles" ) ) {
        if ( !"*".equals( role.asText() ) ) {
          assertFalse( role.asText(), pub.contains( role.asText() ) );
        }
      }
    }
    assertFalse( pub.contains( "navLinks" ) );
    assertFalse( pub.contains( "startPage" ) );
    assertFalse( pub.contains( "hideAreas" ) );

    JsonNode boot = JSON.valueToTree( BrandView.bootstrapView( service.published(), service.tokenMap(), "/pentaho",
      null, false, List.of( "Business Analyst" ) ) );
    assertFalse( boot.path( "layout" ).has( "roles" ) );
    JsonNode nav = boot.path( "layout" ).path( "nav" );
    assertEquals( JSON.valueToTree( BrandNav.resolve( sample, null, List.of( "Business Analyst" ), false ) ), nav );
    assertFalse( JSON.writeValueAsString( boot ).contains( "\"roles\"" ) );
  }

  @Test
  public void revisionsAndExportsKeepTheRules() throws Exception {
    service.importZip( new ByteArrayInputStream( BrandZipTest.zip( BrandZipTest.sampleEntries( "acme-analytics" ),
      false ) ), "admin", false );
    service.publish( "admin", null );
    assertEquals( BrandContractTest.sample( "acme-analytics" ).path( "layout" ),
      service.published().pack().brand().path( "layout" ) );
  }
}
