/* SPDX-FileCopyrightText: 2027 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.helix.brand;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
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
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

/**
 * The home page per role (CWBA-1497) and the navigation position (CWBA-1499): the sections and their order, the links
 * card, what the bootstrap carries for one user, and the two layout fields that are the same for everyone.
 */
public class BrandHomeTest {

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

  static ObjectNode layout( ObjectNode b ) {
    return (ObjectNode) b.path( "layout" );
  }

  static ObjectNode link( ArrayNode a, String id, String label, String url ) {
    return a.addObject().put( "id", id ).put( "label", label ).put( "url", url );
  }

  static List<BrandProblem> errors( JsonNode b ) {
    List<BrandProblem> errors = new ArrayList<>( BrandSchema.get().validate( b ) );
    BrandNav.check( b, errors, new ArrayList<>(), null );
    return errors;
  }

  static List<BrandProblem> warnings( JsonNode b ) {
    List<BrandProblem> warnings = new ArrayList<>();
    BrandNav.check( b, new ArrayList<>(), warnings, null );
    return warnings;
  }

  @SuppressWarnings( "unchecked" )
  static List<Map<String, Object>> links( Map<String, Object> home ) {
    return (List<Map<String, Object>>) home.get( "links" );
  }

  JsonNode publish( JsonNode brand ) throws Exception {
    service.importZip( new ByteArrayInputStream( BrandZipTest.zip( BrandZipTest.sampleEntries( "acme-analytics" ),
      false ) ), "admin", false );
    if ( brand != null ) {
      service.saveDraft( brand, "admin" );
    }
    service.publish( "admin", null );
    return service.published().pack().brand();
  }

  // ------------------------------------------------------------------ schema

  @Test
  public void theSampleFitsTheSchema() throws Exception {
    JsonNode l = acme().path( "layout" );
    assertTrue( l.path( "homeSections" ).isArray() );
    assertTrue( l.path( "homeLinks" ).size() >= 1 );
    assertTrue( l.path( "homeLinksTitle" ).isTextual() );
    assertEquals( List.of(), errors( acme() ) );
  }

  @Test
  public void sectionIdsAreTheFixedSetOnceEach() throws Exception {
    ObjectNode good = acme();
    layout( good ).putArray( "homeSections" ).add( "links" ).add( "recent" );
    assertEquals( List.of(), errors( good ) );
    ObjectNode none = acme();
    layout( none ).putArray( "homeSections" );
    assertEquals( "an empty list hides every section", List.of(), errors( none ) );
    for ( String bad : List.of( "news", "Recent", "", "plugin:x" ) ) {
      ObjectNode b = acme();
      layout( b ).putArray( "homeSections" ).add( "create" ).add( bad );
      assertFalse( bad, errors( b ).isEmpty() );
    }
    ObjectNode dup = acme();
    layout( dup ).putArray( "homeSections" ).add( "recent" ).add( "recent" );
    assertFalse( errors( dup ).isEmpty() );
    ObjectNode ruleDup = acme();
    ObjectNode r = layout( ruleDup ).withArray( "roles" ).addObject();
    r.putArray( "roles" ).add( "Analyst" );
    r.putArray( "homeSections" ).add( "output" ).add( "output" );
    assertFalse( errors( ruleDup ).isEmpty() );
    ObjectNode ruleBad = acme();
    ObjectNode r2 = layout( ruleBad ).withArray( "roles" ).addObject();
    r2.putArray( "roles" ).add( "Analyst" );
    r2.putArray( "homeSections" ).add( "weather" );
    assertFalse( errors( ruleBad ).isEmpty() );
  }

  @Test
  public void homeLinksAreAtMostEightAndCheckedLikeOtherLinks() throws Exception {
    ObjectNode nine = acme();
    ArrayNode a = layout( nine ).putArray( "homeLinks" );
    for ( int i = 0; i < 9; i++ ) {
      link( a, "l" + i, "Link " + i, "/pentaho/x" + i );
    }
    assertFalse( errors( nine ).isEmpty() );
    a.remove( 8 );
    assertEquals( List.of(), errors( nine ) );

    for ( String url : List.of( "http://x.example", "javascript:alert(1)", "https://a:b@x.example", "//x.example" ) ) {
      ObjectNode b = acme();
      link( layout( b ).putArray( "homeLinks" ), "x", "X", url );
      assertFalse( url, errors( b ).isEmpty() );
      ObjectNode rb = acme();
      ObjectNode r = layout( rb ).withArray( "roles" ).addObject();
      r.putArray( "roles" ).add( "Analyst" );
      link( r.putArray( "homeLinks" ), "x", "X", url );
      assertFalse( url, errors( rb ).isEmpty() );
    }
    ObjectNode longLabel = acme();
    link( layout( longLabel ).putArray( "homeLinks" ), "x", "x".repeat( 41 ), "/x" );
    assertFalse( errors( longLabel ).isEmpty() );
    ObjectNode html = acme();
    link( layout( html ).putArray( "homeLinks" ), "x", "<i>x</i>", "/x" );
    assertFalse( errors( html ).isEmpty() );
    ObjectNode dupId = acme();
    ArrayNode d = layout( dupId ).putArray( "homeLinks" );
    link( d, "x", "X", "/x" );
    link( d, "x", "Y", "/y" );
    assertFalse( errors( dupId ).isEmpty() );
    ObjectNode title = acme();
    layout( title ).put( "homeLinksTitle", "t".repeat( 41 ) );
    assertFalse( errors( title ).isEmpty() );
  }

  // ------------------------------------------------------------------ resolve

  ObjectNode withRules() throws Exception {
    ObjectNode b = acme();
    ObjectNode l = layout( b );
    l.putArray( "homeSections" ).add( "recent" ).add( "favorites" ).add( "links" );
    ArrayNode everyone = l.putArray( "homeLinks" );
    link( everyone, "help", "Help", "https://help.acme.example" );
    l.put( "homeLinksTitle", "Useful" );
    ArrayNode rules = l.putArray( "roles" );
    ObjectNode analysts = rules.addObject();
    analysts.putArray( "roles" ).add( "Business Analyst" );
    analysts.putArray( "homeSections" ).add( "output" ).add( "links" );
    link( analysts.putArray( "homeLinks" ), "kpi", "KPI book", "https://kpi.acme.example" );
    ObjectNode all = rules.addObject();
    all.putArray( "roles" ).add( "*" );
    link( all.putArray( "homeLinks" ), "all", "All hands", "/pentaho/all" );
    return b;
  }

  @Test
  public void theFirstMatchingRulesSectionsReplaceEveryonesAndItsLinksComeAfter() throws Exception {
    Map<String, Object> home = BrandNav.home( withRules(), null, List.of( "Business Analyst", "Power User" ) );
    assertEquals( List.of( "output", "links" ), home.get( "sections" ) );
    assertEquals( List.of( "help", "kpi" ), links( home ).stream().map( m -> m.get( "id" ) ).toList() );
    assertEquals( "Useful", home.get( "linksTitle" ) );
  }

  @Test
  public void theEveryoneRuleAppliesWhenNoEarlierRuleDoes() throws Exception {
    Map<String, Object> home = BrandNav.home( withRules(), null, List.of( "Power User" ) );
    assertEquals( "no homeSections in the rule: everyone's list", List.of( "recent", "favorites", "links" ),
      home.get( "sections" ) );
    assertEquals( List.of( "help", "all" ), links( home ).stream().map( m -> m.get( "id" ) ).toList() );
  }

  @Test
  public void withoutAMatchOnlyEveryonesApply() throws Exception {
    ObjectNode b = withRules();
    ( (ArrayNode) layout( b ).path( "roles" ) ).remove( 1 );
    Map<String, Object> home = BrandNav.home( b, null, List.of( "Power User" ) );
    assertEquals( List.of( "recent", "favorites", "links" ), home.get( "sections" ) );
    assertEquals( List.of( "help" ), links( home ).stream().map( m -> m.get( "id" ) ).toList() );
  }

  @Test
  public void withoutSectionsItIsTodaysOrderWithLinksLast() throws Exception {
    Map<String, Object> home = BrandNav.home( BrandPack.helixDefault().brand(), null, List.of( "x" ) );
    assertEquals( BrandNav.HOME_SECTIONS, home.get( "sections" ) );
    assertEquals( "links", BrandNav.HOME_SECTIONS.get( BrandNav.HOME_SECTIONS.size() - 1 ) );
    assertEquals( List.of(), home.get( "links" ) );
    assertNull( home.get( "linksTitle" ) );
  }

  @Test
  public void labelsAndTitleComeInTheUsersLanguage() throws Exception {
    ObjectNode b = withRules();
    ObjectNode de = (ObjectNode) b.path( "localized" ).path( "de" );
    de.putObject( "homeLinks" ).put( "help", "Hilfe" ).put( "kpi", "Kennzahlenbuch" );
    de.put( "homeLinksTitle", "Nützlich" );
    assertEquals( List.of(), errors( b ) );
    Map<String, Object> home = BrandNav.home( b, "de-DE", List.of( "Business Analyst" ) );
    assertEquals( List.of( "Hilfe", "Kennzahlenbuch" ), links( home ).stream().map( m -> m.get( "label" ) ).toList() );
    assertEquals( "Nützlich", home.get( "linksTitle" ) );
  }

  @Test
  public void aSectionThatSlipsPastTheSchemaIsNeverServed() throws Exception {
    ObjectNode b = acme();
    layout( b ).putArray( "homeSections" ).add( "recent" ).add( "<script>" ).add( "recent" );
    assertEquals( List.of( "recent" ), BrandNav.home( b, null, List.of() ).get( "sections" ) );
  }

  // ------------------------------------------------------------------ navigation position (CWBA-1499)

  @Test
  public void navPositionIsSideOrTopAndAnUnknownValueOnlyWarns() throws Exception {
    for ( String ok : List.of( "side", "top" ) ) {
      ObjectNode b = acme();
      layout( b ).put( "navPosition", ok );
      assertEquals( ok, List.of(), errors( b ) );
      assertEquals( ok, List.of(), warnings( b ) );
      assertEquals( ok, BrandNav.navPosition( b ) );
    }
    ObjectNode b = acme();
    layout( b ).put( "navPosition", "bottom" );
    assertEquals( "the pack is not refused for it", List.of(), errors( b ) );
    assertTrue( warnings( b ).stream().anyMatch( p -> p.field().equals( "layout.navPosition" ) ) );
    assertEquals( "side", BrandNav.navPosition( b ) );
    layout( b ).remove( "navPosition" );
    assertEquals( "side", BrandNav.navPosition( b ) );
    assertFalse( BrandNav.railCollapsed( b.deepCopy().put( "x", 1 ) ) );
    layout( b ).put( "railCollapsed", true );
    assertTrue( BrandNav.railCollapsed( b ) );
    layout( b ).put( "railCollapsed", "yes" ); // not a boolean: not collapsed, a warning, the pack still goes
    assertFalse( BrandNav.railCollapsed( b ) );
    assertEquals( List.of(), errors( b ) );
    assertTrue( warnings( b ).stream().anyMatch( p -> p.field().equals( "layout.railCollapsed" ) ) );
  }

  // ------------------------------------------------------------------ bootstrap and public

  @Test
  public void theBootstrapCarriesOnlyTheUsersHomeAndThePublicBrandOnlyTheSharedLayout() throws Exception {
    JsonNode brand = publish( null );
    JsonNode boot = JSON.valueToTree( BrandView.bootstrapView( service.published(), service.tokenMap(), "/pentaho",
      null, false, List.of( "Business Analyst" ) ) );
    JsonNode layout = boot.path( "layout" );
    assertEquals( JSON.valueToTree( BrandNav.home( brand, null, List.of( "Business Analyst" ) ) ),
      layout.path( "home" ) );
    assertEquals( BrandNav.navPosition( brand ), layout.path( "navPosition" ).asText() );
    for ( String k : List.of( "homeSections", "homeLinks", "homeLinksTitle", "roles" ) ) {
      assertFalse( k, layout.has( k ) );
    }
    JsonNode pub = JSON.valueToTree( BrandView.publicView( service.published(), service.tokenMap(), "/pentaho",
      null ) );
    assertEquals( BrandNav.navPosition( brand ), pub.path( "layout" ).path( "navPosition" ).asText() );
    assertEquals( BrandNav.railCollapsed( brand ), pub.path( "layout" ).path( "railCollapsed" ).asBoolean() );
    List<String> keys = new ArrayList<>();
    pub.path( "layout" ).fieldNames().forEachRemaining( keys::add );
    assertEquals( List.of( "navPosition", "railCollapsed" ), keys );
    String text = JSON.writeValueAsString( pub );
    for ( String k : List.of( "homeSections", "homeLinks", "linksTitle", "\"home\"", "homeBanner", "\"nav\"" ) ) {
      assertFalse( k, text.contains( k ) );
    }
  }

  @Test
  public void theHelixDefaultIsSideAndNotCollapsed() throws Exception {
    JsonNode pub = JSON.valueToTree( BrandView.publicView( service.published(), service.tokenMap(), "/pentaho",
      null ) );
    assertEquals( "side", pub.path( "layout" ).path( "navPosition" ).asText() );
    assertFalse( pub.path( "layout" ).path( "railCollapsed" ).asBoolean( true ) );
  }
}
