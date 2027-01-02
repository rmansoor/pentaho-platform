/* SPDX-FileCopyrightText: 2027 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.helix.brand;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import com.crosswalkdata.platform.brand.PublishedBrand;
import com.fasterxml.jackson.databind.JsonNode;
import java.io.ByteArrayInputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.ServiceLoader;
import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

/** The published brand for plugins (CWBA-1509), over the brand service. */
public class BrandPublishedTest {

  @Rule
  public TemporaryFolder tmp = new TemporaryFolder();

  BrandService service;
  BrandPublished provider;

  @Before
  public void setUp() throws Exception {
    BrandContractTest.load();
    service = new BrandService( tmp.getRoot().toPath().resolve( "helix-brand" ), BrandStore.DEFAULT_TENANT,
      new BrandServiceTest.TestClock(), new BrandValidator() );
    provider = new BrandPublished( () -> service );
  }

  @After
  public void tearDown() {
    PublishedBrand.setProvider( null );
  }

  void publish( String sample ) throws Exception {
    service.importZip( new ByteArrayInputStream( BrandZipTest.zip( BrandZipTest.sampleEntries( sample ), false ) ),
      "admin", false );
    service.publish( "admin", null );
  }

  @Test
  public void theDefaultIsHelix() {
    PublishedBrand b = provider.published();
    assertTrue( b.isDefault() );
    assertEquals( "Helix", b.name() );
    assertEquals( PublishedBrand.HELIX_COLORS, b.colors() );
  }

  @Test
  public void helixTokensAreTheHelixColours() {
    // the core's Helix colours are the token map's light values
    JsonNode light = service.tokenMap().path( "helix" ).path( "light" );
    BrandPublished.TOKENS.forEach( ( key, token ) ->
      assertEquals( key, light.path( token ).asText(), PublishedBrand.HELIX_COLORS.get( key ) ) );
  }

  @Test
  public void aPublishedPackGivesItsParts() throws Exception {
    publish( "acme-analytics" );
    JsonNode sample = BrandContractTest.sample( "acme-analytics" );
    PublishedBrand.setProvider( provider );
    PublishedBrand b = PublishedBrand.current();
    assertFalse( b.isDefault() );
    assertEquals( sample.path( "name" ).asText(), b.name() );
    assertEquals( sample.path( "colors" ).path( "light" ).path( "accent" ).asText().toLowerCase(), b.color( "accent" ) );
    for ( String k : PublishedBrand.COLOR_KEYS ) {
      assertTrue( k, b.color( k ).matches( "#[0-9a-f]{6}" ) );
    }
    List<String> chart = new ArrayList<>();
    sample.path( "colors" ).path( "chart" ).forEach( n -> chart.add( n.asText().toLowerCase() ) );
    assertEquals( chart, b.chart() );
    assertNull( "Plus Jakarta Sans is the product's own font, not from the list", b.font() );
    assertEquals( "image/png", b.wordmark().mediaType() );
    assertArrayEquals( service.published().pack().file( sample.path( "logos" ).path( "wordmarkLight" ).asText() ),
      b.wordmark().bytes() );
    assertEquals( "image/png", b.mark().mediaType() );
  }

  @Test
  public void aPackWithoutWordMarkOrChartGivesNone() throws Exception {
    publish( "lakeside-health" );
    PublishedBrand b = provider.published();
    assertEquals( "Lakeside Health Insights", b.name() );
    assertEquals( "Lakeside", b.shortName() );
    assertEquals( "#7a1fa2", b.color( "accent" ) );
    assertNull( b.wordmark() );
    assertEquals( List.of(), b.chart() );
  }

  @Test
  public void aBrokenServiceGivesHelix() {
    PublishedBrand.setProvider( new BrandPublished( () -> {
      throw new IllegalStateException( "no server" );
    } ) );
    assertTrue( PublishedBrand.current().isDefault() );
  }

  @Test
  public void theServerFindsIt() {
    List<String> found = new ArrayList<>();
    for ( PublishedBrand.Provider p : ServiceLoader.load( PublishedBrand.Provider.class ) ) {
      found.add( p.getClass().getName() );
    }
    assertEquals( List.of( BrandPublished.class.getName() ), found );
    PublishedBrand.setProvider( null );
    assertTrue( "outside a running server: Helix", PublishedBrand.current().isDefault() );
  }

  @Test
  public void reportsGetThePacksPdfCreatorAndCompanyLogo() throws Exception {
    // CWBA-1493
    publish( "acme-analytics" );
    JsonNode sample = BrandContractTest.sample( "acme-analytics" );
    PublishedBrand b = provider.published();
    assertEquals( sample.path( "reports" ).path( "pdfCreator" ).asText(), b.pdfCreator() );
    assertEquals( "the server stores images as PNG", "image/png", b.companyLogo().mediaType() );
    assertArrayEquals( "the pdf slot, not the word mark", service.published().pack().file( sample.path( "logos" ).path( "pdf" ).asText() ),
      b.companyLogo().bytes() );
  }

  @Test
  public void aCompanyLogoSlotAndSvgLogosGiveTheirPngDrawings() throws Exception {
    Map<String, byte[]> e = BrandZipTest.sampleEntries( "lakeside-health" );
    com.fasterxml.jackson.databind.node.ObjectNode b = (com.fasterxml.jackson.databind.node.ObjectNode)
      BrandContractTest.JSON.readTree( e.get( "brand.json" ) );
    b.with( "logos" ).put( "mark", "logos/mark.svg" ).put( "wordmarkLight", "logos/mark.svg" );
    b.with( "reports" ).put( "companyLogo", "mark" );
    b.with( "reports" ).remove( "pdfCreator" );
    e.put( "brand.json", BrandContractTest.JSON.writeValueAsBytes( b ) );
    e.put( "logos/mark.svg", BrandSvgTest.LOGO.getBytes( java.nio.charset.StandardCharsets.UTF_8 ) );
    e.keySet().removeIf( k -> k.startsWith( "logos/" ) && !b.toString().contains( k ) );
    service.importZip( new ByteArrayInputStream( BrandZipTest.zip( e, false ) ), "admin", false );
    service.publish( "admin", null );
    PublishedBrand p = provider.published();
    assertEquals( b.path( "name" ).asText(), p.pdfCreator() );
    assertEquals( "image/png", p.companyLogo().mediaType() );
    assertEquals( "image/png", p.mark().mediaType() );
    assertEquals( "image/png", p.wordmark().mediaType() );
  }
}
