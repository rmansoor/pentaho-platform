/* SPDX-FileCopyrightText: 2027 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.helix.brand;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Map;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

/** The service's uploads, import and export, and the full validation (CWBA-1481). */
public class BrandImportTest {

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

  byte[] sampleZip( String s ) throws Exception {
    return BrandZipTest.zip( BrandZipTest.sampleEntries( s ), false );
  }

  @Test
  public void anUploadThatIsNotAnImageIsNotStored() throws Exception {
    try {
      service.putDraftFile( "logos/mark.png", "<svg onload=alert(1)/>".getBytes( StandardCharsets.UTF_8 ), "admin" );
      fail();
    } catch ( BrandService.InvalidException expected ) {
      assertEquals( "IMAGE_TYPE", expected.result.errors().get( 0 ).rule() );
    }
    assertFalse( service.draft().draft() );
  }

  @Test
  public void anUploadIsStoredAsPng() throws Exception {
    byte[] jpeg = Files.readAllBytes( BrandContractTest.SAMPLES.resolve( "acme-analytics/logos/pdf.jpg" ) );
    BrandService.DraftView d = service.putDraftFile( "logos/pdf.jpg", jpeg, "admin" );
    assertEquals( "png", BrandPack.type( d.pack().file( "logos/pdf.jpg" ) ) );
  }

  @Test
  public void aDryRunChangesNothingAndSaysWhatWouldChange() throws Exception {
    BrandService.ImportResult r = service.importZip( new ByteArrayInputStream( sampleZip( "lakeside-health" ) ), "admin",
      true );
    assertFalse( r.applied() );
    assertTrue( r.validation().ok() );
    assertTrue( r.changes().toString(), r.changes().stream().anyMatch( c -> "name".equals( c.get( "field" ) ) ) );
    assertTrue( r.changes().stream().anyMatch( c -> "files.logos/mark.png".equals( c.get( "field" ) )
      && "added".equals( c.get( "to" ) ) ) );
    assertFalse( service.draft().draft() );
  }

  @Test
  public void anImportBecomesTheDraftAndIsNeverPublished() throws Exception {
    BrandService.ImportResult r = service.importZip( new ByteArrayInputStream( sampleZip( "acme-analytics" ) ), "suzy",
      false );
    assertTrue( r.applied() );
    BrandService.DraftView d = service.draft();
    assertTrue( d.draft() );
    assertEquals( "Acme Analytics", d.pack().brand().path( "name" ).asText() );
    assertEquals( "suzy", d.meta().path( "savedBy" ).asText() );
    assertEquals( 0, service.published().revision() );
    assertEquals( 1, service.publish( "suzy", 0 ) );
  }

  @Test
  public void aRefusedImportLeavesTheDraftAlone() throws Exception {
    service.saveDraft( JSON.readTree( "{\"schema\":1,\"name\":\"Mine\"}" ), "admin" );
    Map<String, byte[]> m = BrandZipTest.sampleEntries( "lakeside-health" );
    m.put( "../../evil.png", BrandImagesTest.png( 4, 4 ) );
    try {
      service.importZip( new ByteArrayInputStream( BrandZipTest.zip( m, false ) ), "admin", false );
      fail();
    } catch ( BrandService.InvalidException expected ) {
      assertEquals( "ZIP_PATH", expected.result.errors().get( 0 ).rule() );
    }
    assertEquals( "Mine", service.draft().pack().brand().path( "name" ).asText() );
  }

  @Test
  public void contrastProblemsDontRefuseAnImportButBlockPublish() throws Exception {
    Map<String, byte[]> m = Map.of( "brand.json",
      "{\"schema\":1,\"colors\":{\"light\":{\"accent\":\"#3451d1\",\"fg\":\"#bbbbbb\"}}}".getBytes( StandardCharsets.UTF_8 ) );
    BrandService.ImportResult r = service.importZip( new ByteArrayInputStream( BrandZipTest.zip( m, false ) ), "admin",
      false );
    assertTrue( r.applied() );
    assertFalse( r.validation().ok() );
    assertEquals( "CONTRAST_TEXT", r.validation().errors().get( 0 ).rule() );
    try {
      service.publish( "admin", null );
      fail();
    } catch ( BrandService.InvalidException expected ) {
      // blocked
    }
  }

  @Test
  public void exportGivesThePublishedPackTheDraftOrAKeptRevision() throws Exception {
    service.importZip( new ByteArrayInputStream( sampleZip( "acme-analytics" ) ), "admin", false );
    service.publish( "admin", null );
    service.saveDraft( JSON.readTree( "{\"schema\":1,\"name\":\"Next\"}" ), "admin" );
    assertEquals( "Acme Analytics", service.exportPack( "published", null ).get().brand().path( "name" ).asText() );
    assertEquals( "Next", service.exportPack( "draft", null ).get().brand().path( "name" ).asText() );
    assertEquals( "Acme Analytics", service.exportPack( null, 1 ).get().brand().path( "name" ).asText() );
    assertFalse( service.exportPack( null, 7 ).isPresent() );
    byte[] zip = BrandZip.write( service.exportPack( "published", null ).get() );
    BrandZip.Result back = BrandZip.read( new ByteArrayInputStream( zip ) );
    assertTrue( back.problems().toString(), back.ok() );
    assertFalse( "export then import drops the revision", back.pack().brand().has( "revision" ) );
  }

  @Test
  public void theValidatorChecksUploadedFontsAndRefusesStoredNonImages() throws Exception {
    BrandValidator v = new BrandValidator();
    BrandPack font = new BrandPack( JSON.readTree( "{\"schema\":1,\"fonts\":{\"sans\":{\"family\":\"Acme Sans\","
      + "\"licenseConfirmed\":true,\"files\":[\"fonts/acme.woff2\"]}}}" ),
      Map.of( "fonts/acme.woff2", new byte[] { 'w', 'O', 'F', '2' } ) );
    assertTrue( v.validate( font ).errors().stream().anyMatch( p -> "FONT_INVALID".equals( p.rule() ) ) );
    BrandPack realFont = new BrandPack( font.brand(), Map.of( "fonts/acme.woff2", BrandFontTest.font() ) );
    assertTrue( v.validate( realFont ).errors().toString(), v.validate( realFont ).errors().isEmpty() );
    BrandPack svg = new BrandPack( JSON.readTree( "{\"schema\":1,\"logos\":{\"mark\":\"logos/mark.png\"}}" ),
      Map.of( "logos/mark.png", "<svg/>".getBytes( StandardCharsets.UTF_8 ) ) );
    assertEquals( "IMAGE_TYPE", v.validate( svg ).errors().get( 0 ).rule() );
    BrandPack warnOnly = new BrandPack( JSON.readTree( "{\"schema\":1,\"colors\":{\"dark\":{\"accent\":\"#3a3f8f\"}}}" ),
      Map.of() );
    assertTrue( "warnings don't block", v.validate( warnOnly ).ok() );
    assertFalse( v.validate( warnOnly ).warnings().isEmpty() );
  }
}
