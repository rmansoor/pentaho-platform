/* SPDX-FileCopyrightText: 2027 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.helix.brand;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

/** The brand service and its storage (CWBA-1480). */
public class BrandServiceTest {

  @Rule
  public TemporaryFolder tmp = new TemporaryFolder();

  static final ObjectMapper JSON = new ObjectMapper();

  /** A clock the test moves. */
  static final class TestClock extends Clock {
    Instant now = Instant.parse( "2027-01-01T10:00:00Z" );

    @Override
    public ZoneId getZone() {
      return ZoneOffset.UTC;
    }

    @Override
    public Clock withZone( ZoneId zone ) {
      return this;
    }

    @Override
    public Instant instant() {
      return now;
    }

    void pass( Duration d ) {
      now = now.plus( d );
    }
  }

  Path folder;
  TestClock clock;
  BrandService service;

  @Before
  public void setUp() throws Exception {
    BrandContractTest.load();
    folder = tmp.getRoot().toPath().resolve( "helix-brand" );
    clock = new TestClock();
    service = newService();
  }

  BrandService newService() {
    return new BrandService( folder, BrandStore.DEFAULT_TENANT, clock, new BrandValidator() );
  }

  /** Puts a sample into the draft as the Branding page would: files first, then brand.json. */
  void draftSample( BrandService s, String sample ) throws Exception {
    JsonNode brand = BrandContractTest.sample( sample );
    for ( String path : BrandPack.helixDefault().withBrand( brand ).namedFiles() ) {
      s.putDraftFile( path, Files.readAllBytes( BrandContractTest.SAMPLES.resolve( sample ).resolve( path ) ), "admin" );
    }
    s.saveDraft( brand, "admin" );
  }

  int publishSample( String sample ) throws Exception {
    draftSample( service, sample );
    return service.publish( "admin", null );
  }

  static JsonNode named( String name ) throws Exception {
    return JSON.readTree( "{\"schema\":1,\"name\":\"" + name + "\"}" );
  }

  // ------------------------------------------------------------------ default and storage

  @Test
  public void nothingPublishedIsTheHelixDefault() throws Exception {
    BrandService.Snapshot s = service.published();
    assertEquals( 0, s.revision() );
    assertEquals( BrandService.DEFAULT_HASH, s.hash() );
    assertTrue( s.isDefault() );
    assertNull( s.problem() );
    assertFalse( s.css(), s.css().contains( "--hx-" ) );
    assertFalse( "reading creates nothing", Files.exists( folder ) );
  }

  @Test
  public void theFolderIsTheEnvironmentVariableOrSystemHelixBrand() {
    Path system = tmp.getRoot().toPath().resolve( "system" );
    assertEquals( system.resolve( "helix-brand" ), BrandService.folder( system, Map.of() ) );
    assertEquals( system.resolve( "helix-brand" ), BrandService.folder( system, Map.of( BrandService.ENV, "  " ) ) );
    assertEquals( Path.of( "/data/brand" ), BrandService.folder( system, Map.of( BrandService.ENV, "/data/brand" ) ) );
  }

  @Test
  public void publishMakesRevisionOneWhichSurvivesARestart() throws Exception {
    assertEquals( 1, publishSample( "acme-analytics" ) );
    BrandService.Snapshot s = service.published();
    assertEquals( 1, s.revision() );
    assertFalse( s.isDefault() );
    assertEquals( "Acme Analytics", s.pack().brand().path( "name" ).asText() );
    assertEquals( 1, s.pack().brand().path( "revision" ).asInt() );
    assertTrue( s.css(), s.css().contains( "--hx-accent: #0b6e4f;" ) );
    assertTrue( s.asset( "logos/mark.png" ).matches( "[0-9a-f]{32}\\.png" ) );
    assertTrue( Files.isRegularFile( folder.resolve( "default/current.json" ) ) );
    assertFalse( "the draft is gone after publish", service.draft().draft() );

    BrandService restarted = newService();
    BrandService.Snapshot again = restarted.published();
    assertEquals( 1, again.revision() );
    assertEquals( s.hash(), again.hash() );
    assertEquals( s.css(), again.css() );
    assertEquals( s.assets(), again.assets() );
  }

  @Test
  public void theHashChangesWithEveryPublishEvenForTheSameContent() throws Exception {
    publishSample( "lakeside-health" );
    String first = service.published().hash();
    publishSample( "lakeside-health" );
    assertEquals( 2, service.published().revision() );
    assertFalse( first.equals( service.published().hash() ) );
  }

  @Test
  public void publishNeedsADraftThatPasses() throws Exception {
    try {
      service.publish( "admin", null );
      fail();
    } catch ( BrandService.NotFoundException expected ) {
      // no draft
    }
    ObjectNode brand = (ObjectNode) BrandContractTest.sample( "lakeside-health" );
    service.saveDraft( brand, "admin" );   // names logos it doesn't have
    try {
      service.publish( "admin", null );
      fail();
    } catch ( BrandService.InvalidException expected ) {
      assertEquals( "MISSING_FILE", expected.result.errors().get( 0 ).rule() );
    }
    assertTrue( "the draft is kept", service.draft().draft() );
    assertEquals( 0, service.published().revision() );
  }

  @Test
  public void aDraftThatDoesntFitTheSchemaIsSavedButNotPublished() throws Exception {
    service.saveDraft( JSON.readTree( "{\"schema\":1,\"name\":\"<b>x</b>\"}" ), "admin" );
    BrandService.DraftView d = service.draft();
    assertTrue( d.draft() );
    assertFalse( d.validation().ok() );
    assertEquals( "name", d.validation().errors().get( 0 ).field() );
    try {
      service.publish( "admin", null );
      fail();
    } catch ( BrandService.InvalidException expected ) {
      // blocked
    }
  }

  @Test
  public void saveDraftRefusesWhatIsNotABrandJson() throws Exception {
    for ( String bad : List.of( "[1]", "{\"name\":\"x\"}", "{\"schema\":2}", "{\"schema\":\"1\"}" ) ) {
      try {
        service.saveDraft( JSON.readTree( bad ), "admin" );
        fail( bad );
      } catch ( BrandService.InvalidException expected ) {
        // refused
      }
    }
    assertFalse( service.draft().draft() );
  }

  @Test
  public void withoutADraftTheDraftIsACopyOfThePublishedPack() throws Exception {
    publishSample( "acme-analytics" );
    BrandService.DraftView d = service.draft();
    assertFalse( d.draft() );
    assertEquals( "Acme Analytics", d.pack().brand().path( "name" ).asText() );
    assertFalse( "no revision in a draft", d.pack().brand().has( "revision" ) );
    assertEquals( 1, d.meta().path( "baseRevision" ).asInt() );
    assertTrue( d.validation().ok() );
    // a change to one file starts the draft from the published pack with all its files
    service.deleteDraftFile( "logos/email.png", "suzy" );
    d = service.draft();
    assertTrue( d.draft() );
    assertTrue( d.pack().files().containsKey( "logos/mark.png" ) );
    assertFalse( d.pack().files().containsKey( "logos/email.png" ) );
    assertEquals( "suzy", d.meta().path( "savedBy" ).asText() );
    assertEquals( 1, service.published().revision() );   // nobody else sees the draft
  }

  @Test
  public void draftFilesOnlyTakePackPaths() throws Exception {
    for ( String bad : List.of( "../x.png", "logos/../../x.png", "/etc/x.png", "logos/X.png", "other/x.png",
      "signin/x.svg", "client/x.svg", "logos/x.svgz", "logos/x.png/..", "logos\\x.png" ) ) {
      try {
        service.putDraftFile( bad, new byte[] { 1 }, "admin" );
        fail( bad );
      } catch ( IllegalArgumentException expected ) {
        // refused
      }
    }
    assertFalse( Files.exists( folder.resolve( "default/draft" ) ) );
  }

  @Test
  public void discardRemovesTheDraft() throws Exception {
    service.saveDraft( named( "X" ), "admin" );
    service.discardDraft();
    assertFalse( service.draft().draft() );
    service.discardDraft();   // nothing to discard is fine
  }

  @Test
  public void expectedRevisionGuardsAgainstPublishingOverSomeoneElse() throws Exception {
    publishSample( "lakeside-health" );
    service.saveDraft( named( "Second" ), "admin" );
    try {
      service.publish( "admin", 0 );
      fail();
    } catch ( BrandStore.ConflictException expected ) {
      assertEquals( 1, expected.current );
    }
    assertEquals( 2, service.publish( "admin", 1 ) );
    try {
      service.reset( "admin", 1 );
      fail();
    } catch ( BrandStore.ConflictException expected ) {
      assertEquals( 2, expected.current );
    }
  }

  // ------------------------------------------------------------------ revisions

  @Test
  public void theLastTenRevisionsAreKeptBesidesThePublishedOne() throws Exception {
    for ( int i = 1; i <= 13; i++ ) {
      service.saveDraft( named( "Brand " + i ), "admin" );
      assertEquals( i, service.publish( "admin", null ) );
    }
    List<JsonNode> revs = service.revisions();
    assertEquals( 11, revs.size() );
    assertEquals( 13, revs.get( 0 ).path( "revision" ).asInt() );
    assertTrue( revs.get( 0 ).path( "current" ).asBoolean() );
    assertEquals( "Brand 13", revs.get( 0 ).path( "name" ).asText() );
    assertEquals( "publish", revs.get( 0 ).path( "action" ).asText() );
    assertEquals( "admin", revs.get( 0 ).path( "by" ).asText() );
    assertEquals( 3, revs.get( 10 ).path( "revision" ).asInt() );
    assertFalse( Files.exists( folder.resolve( "default/revisions/2" ) ) );
  }

  @Test
  public void revertPublishesACopyOfAnEarlierRevision() throws Exception {
    publishSample( "acme-analytics" );
    publishSample( "lakeside-health" );
    assertEquals( 3, service.revert( 1, "suzy", 2 ) );
    BrandService.Snapshot s = service.published();
    assertEquals( "Acme Analytics", s.pack().brand().path( "name" ).asText() );
    assertEquals( 3, s.pack().brand().path( "revision" ).asInt() );
    JsonNode meta = service.revisions().get( 0 );
    assertEquals( "revert", meta.path( "action" ).asText() );
    assertEquals( 1, meta.path( "from" ).asInt() );
    assertEquals( "suzy", meta.path( "by" ).asText() );
    try {
      service.revert( 99, "suzy", null );
      fail();
    } catch ( BrandService.NotFoundException expected ) {
      // not kept
    }
  }

  @Test
  public void resetPublishesTheHelixDefaultAndCanBeReverted() throws Exception {
    publishSample( "acme-analytics" );
    service.saveDraft( named( "Work in progress" ), "admin" );
    assertEquals( 2, service.reset( "admin", null ) );
    BrandService.Snapshot s = service.published();
    assertTrue( s.isDefault() );
    assertEquals( 2, s.revision() );
    assertFalse( s.css().contains( "--hx-" ) );
    assertTrue( "reset keeps the draft", service.draft().draft() );
    assertEquals( 3, service.revert( 1, "admin", null ) );
    assertFalse( service.published().isDefault() );
  }

  // ------------------------------------------------------------------ broken packs

  void publishThenBreak( String file, String content ) throws Exception {
    publishSample( "lakeside-health" );
    Files.writeString( folder.resolve( "default" ).resolve( file ), content );
    service.refresh();
  }

  void assertDefaultWithProblem( String problem ) {
    BrandService.Snapshot s = service.published();
    assertTrue( s.isDefault() );
    assertEquals( 0, s.revision() );
    assertEquals( BrandService.DEFAULT_HASH, s.hash() );
    assertEquals( problem, s.problem() );
    assertTrue( s.problemMessage() != null && !s.problemMessage().isEmpty() );
    assertFalse( s.css().contains( "--hx-" ) );
  }

  @Test
  public void anUnreadableBrandJsonGivesTheDefaultAndAProblem() throws Exception {
    publishThenBreak( "revisions/1/brand.json", "{not json" );
    assertDefaultWithProblem( BrandService.UNREADABLE );
  }

  @Test
  public void anUnreadablePointerGivesTheDefaultAndAProblem() throws Exception {
    publishThenBreak( "current.json", "garbage" );
    assertDefaultWithProblem( BrandService.UNREADABLE );
    publishThenBreak( "current.json", "{\"revision\":7}" );
    assertDefaultWithProblem( BrandService.UNREADABLE );
  }

  @Test
  public void aNewerSchemaGivesTheDefaultAndSaysSo() throws Exception {
    publishThenBreak( "revisions/1/brand.json", "{\"schema\":2,\"name\":\"From the future\"}" );
    assertDefaultWithProblem( BrandService.NEWER_SCHEMA );
    assertTrue( service.published().problemMessage().contains( "schema 2" ) );
  }

  @Test
  public void anInvalidPackGivesTheDefaultAndAProblem() throws Exception {
    publishThenBreak( "revisions/1/brand.json", "{\"schema\":1,\"name\":\"x\",\"script\":\"alert(1)\"}" );
    assertDefaultWithProblem( BrandService.INVALID );
    publishThenBreak( "revisions/2/logos/mark.png", "x" );
    Files.delete( folder.resolve( "default/revisions/2/logos/mark.png" ) );
    service.refresh();
    assertDefaultWithProblem( BrandService.INVALID );
  }

  @Test
  public void aBrokenPackCanBeFixedByPublishingOrReset() throws Exception {
    publishThenBreak( "revisions/1/brand.json", "{not json" );
    assertEquals( BrandService.UNREADABLE, service.status().get( "problem" ) );
    service.reset( "admin", null );
    assertNull( service.published().problem() );
    assertEquals( 2, service.published().revision() );
  }

  @Test
  public void filesThatAreNotPackPathsAndLinksAreIgnored() throws Exception {
    publishSample( "lakeside-health" );
    Path rev = folder.resolve( "default/revisions/1" );
    Files.writeString( rev.resolve( "logos/evil.sh" ), "rm -rf /" );
    Files.writeString( rev.resolve( "notes.txt" ), "x" );
    Path outside = tmp.newFile( "secret.png" ).toPath();
    Files.writeString( outside, "secret" );
    Files.createSymbolicLink( rev.resolve( "logos/link.png" ), outside );
    service.refresh();
    BrandService.Snapshot s = service.published();
    assertNull( s.problem() );
    assertEquals( List.of( "logos/favicon.png", "logos/mark.png" ), List.copyOf( s.pack().files().keySet() ) );
  }

  // ------------------------------------------------------------------ cache and assets

  @Test
  public void theCacheIsReusedAndSeesAnotherNodesPublishAfterTheRecheck() throws Exception {
    publishSample( "lakeside-health" );
    BrandService.Snapshot s = service.published();
    assertSame( s, service.published() );
    BrandService otherNode = newService();
    otherNode.saveDraft( named( "From node 2" ), "admin" );
    otherNode.publish( "admin", null );
    assertSame( "within the recheck time", s, service.published() );
    clock.pass( BrandService.RECHECK );
    assertEquals( 2, service.published().revision() );
    assertEquals( "From node 2", service.published().pack().brand().path( "name" ).asText() );
  }

  @Test
  public void assetsAreServedByHashAlsoFromKeptRevisions() throws Exception {
    publishSample( "acme-analytics" );
    BrandService.Snapshot first = service.published();
    String mark = first.asset( "logos/mark.png" );
    assertArrayEquals( first.pack().file( "logos/mark.png" ), service.asset( mark ).get().bytes() );
    assertEquals( "png", service.asset( mark ).get().type() );
    // uploads are stored re-encoded as PNG (CWBA-1481), whatever their name says
    assertEquals( "png", service.asset( first.asset( "logos/pdf.jpg" ) ).get().type() );

    publishSample( "lakeside-health" );
    assertFalse( service.published().assets().containsValue( mark ) );
    assertTrue( "an old page may still ask for the old logo", service.asset( mark ).isPresent() );

    for ( String bad : List.of( "../current.json", "logos/mark.png", mark.toUpperCase(), mark + "x",
      "00000000000000000000000000000000.png", "" ) ) {
      assertFalse( bad, service.asset( bad ).isPresent() );
    }
    assertFalse( service.asset( null ).isPresent() );
  }

  @Test
  public void statusSaysWhatTheBannerNeeds() throws Exception {
    Map<String, Object> st = service.status();
    assertEquals( "default", st.get( "tenant" ) );
    assertEquals( 0, st.get( "revision" ) );
    assertEquals( true, st.get( "isDefault" ) );
    assertEquals( false, st.get( "draft" ) );
    assertNull( st.get( "problem" ) );
    publishSample( "acme-analytics" );
    service.saveDraft( named( "Next" ), "suzy" );
    st = service.status();
    assertEquals( 1, st.get( "revision" ) );
    assertEquals( true, st.get( "draft" ) );
    assertEquals( "suzy", st.get( "draftSavedBy" ) );
    assertEquals( "admin", st.get( "publishedBy" ) );
    assertEquals( "2027-01-01T10:00:00Z", st.get( "publishedAt" ) );
  }

  @Test
  public void draftCssIsForThePreviewOnly() throws Exception {
    service.saveDraft( JSON.readTree( "{\"schema\":1,\"colors\":{\"light\":{\"accent\":\"#7a1fa2\"}}}" ), "admin" );
    assertTrue( service.draftCss().contains( "--hx-accent: #7a1fa2;" ) );
    assertFalse( service.published().css().contains( "#7a1fa2" ) );
    service.saveDraft( JSON.readTree( "{\"schema\":1,\"colors\":{\"light\":{\"accent\":\"red\"}}}" ), "admin" );
    assertFalse( "a draft that doesn't fit writes no tokens", service.draftCss().contains( "--hx-" ) );
  }

  @Test
  public void tenantsAreSeparateFolders() throws Exception {
    publishSample( "acme-analytics" );
    BrandService other = new BrandService( folder, "tenant-b", clock, new BrandValidator() );
    assertTrue( other.published().isDefault() );
    try {
      new BrandStore( folder, "../default" );
      fail();
    } catch ( IllegalArgumentException expected ) {
      // not a tenant key
    }
  }
}
