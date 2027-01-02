/* SPDX-FileCopyrightText: 2027 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.platform.brand;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import org.junit.After;
import org.junit.Test;

/** The read-only brand for plugins (CWBA-1509). */
public class PublishedBrandTest {

  static final byte[] PNG = { (byte) 0x89, 'P', 'N', 'G', 0x0d, 0x0a, 0x1a, 0x0a, 0, 0, 0, 13 };
  static final byte[] JPEG = { (byte) 0xff, (byte) 0xd8, (byte) 0xff, (byte) 0xe0, 0, 16 };

  @After
  public void tearDown() {
    PublishedBrand.setProvider( null );
  }

  @Test
  public void withoutABrandItIsHelix() {
    PublishedBrand.setProvider( () -> null );
    PublishedBrand b = PublishedBrand.current();
    assertTrue( b.isDefault() );
    assertEquals( "Helix", b.name() );
    assertEquals( "Helix", b.shortName() );
    assertEquals( PublishedBrand.HELIX_COLORS, b.colors() );
    assertEquals( "#3451d1", b.color( "accent" ) );
    assertEquals( List.of(), b.chart() );
    assertNull( b.font() );
    assertNull( b.wordmark() );
    assertNull( b.mark() );
  }

  @Test
  public void coreAloneFindsNoProviderAndIsHelix() {
    PublishedBrand.setProvider( null );
    assertTrue( PublishedBrand.current().isDefault() );
  }

  @Test
  public void aProviderThatFailsGivesHelix() {
    PublishedBrand.setProvider( () -> {
      throw new IllegalStateException( "no server" );
    } );
    assertSame( PublishedBrand.helix(), PublishedBrand.current() );
    PublishedBrand.setProvider( () -> {
      throw new NoClassDefFoundError( "gone" );
    } );
    assertTrue( PublishedBrand.current().isDefault() );
  }

  @Test
  public void aBrandGivesItsParts() {
    PublishedBrand b = PublishedBrand.of( "Acme Analytics", "Acme", Map.of( "accent", "#0B6E4F", "bg", "#ffffff",
        "surface", "#fafafa", "fg", "#111111", "fgMuted", "#555555", "border", "#dddddd" ),
      List.of( "#0b6e4f", "#C47F00" ), "Georgia", PublishedBrand.Logo.of( PNG ), PublishedBrand.Logo.of( JPEG ) );
    PublishedBrand.setProvider( () -> b );
    PublishedBrand c = PublishedBrand.current();
    assertFalse( c.isDefault() );
    assertEquals( "Acme Analytics", c.name() );
    assertEquals( "Acme", c.shortName() );
    assertEquals( "#0b6e4f", c.color( "accent" ) );
    assertEquals( PublishedBrand.COLOR_KEYS, List.copyOf( c.colors().keySet() ) );
    assertEquals( List.of( "#0b6e4f", "#c47f00" ), c.chart() );
    assertEquals( "Georgia", c.font() );
    assertEquals( "image/png", c.wordmark().mediaType() );
    assertArrayEquals( PNG, c.wordmark().bytes() );
    assertEquals( "image/jpeg", c.mark().mediaType() );
  }

  @Test
  public void valuesAreCheckedOnTheWayIn() {
    PublishedBrand b = PublishedBrand.of( "  Acme\r\nBcc: x ", null, Map.of( "accent", "red;}body{", "bg", "#fff",
      "fg", "rgb(1 2 3 / 0.5)" ), Arrays.asList( "#123456", "blue", null, "#12345" ), "Comic Sans MS", null, null );
    assertEquals( "Acme Bcc: x", b.name() );
    assertEquals( "Acme Bcc: x", b.shortName() );
    assertEquals( "#3451d1", b.color( "accent" ) );
    assertEquals( "#f7f8fc", b.color( "bg" ) );
    assertEquals( "#1a1d3a", b.color( "fg" ) );
    assertEquals( List.of( "#123456" ), b.chart() );
    assertNull( "not on the fixed list", b.font() );
    assertEquals( "Helix", PublishedBrand.of( " ", null, null, null, null, null, null ).name() );
  }

  @Test
  public void logosArePngOrJpegOnly() {
    assertNull( PublishedBrand.Logo.of( "<svg xmlns=\"http://www.w3.org/2000/svg\"/>".getBytes( StandardCharsets.UTF_8 ) ) );
    assertNull( PublishedBrand.Logo.of( new byte[ 0 ] ) );
    assertNull( PublishedBrand.Logo.of( null ) );
    assertNull( PublishedBrand.Logo.of( "GIF89a".getBytes( StandardCharsets.US_ASCII ) ) );
    // the caller gets a copy: changing it changes nothing
    PublishedBrand.Logo l = PublishedBrand.Logo.of( PNG );
    l.bytes()[ 0 ] = 0;
    assertArrayEquals( PNG, l.bytes() );
  }

  @Test
  public void itsCollectionsCantBeChanged() {
    PublishedBrand b = PublishedBrand.of( "A", null, null, List.of( "#123456" ), null, null, null );
    try {
      b.colors().put( "accent", "#000000" );
      throw new AssertionError( "colours changed" );
    } catch ( UnsupportedOperationException expected ) {
      // fine
    }
    try {
      b.chart().add( "#000000" );
      throw new AssertionError( "chart changed" );
    } catch ( UnsupportedOperationException expected ) {
      // fine
    }
  }

  @Test
  public void reportsGetThePdfCreatorAndTheCompanyLogo() {
    // CWBA-1493: reports.pdfCreator, else the name; reports.companyLogo, else the light word mark, else none
    PublishedBrand.Logo pdf = PublishedBrand.Logo.of( JPEG );
    PublishedBrand.Logo word = PublishedBrand.Logo.of( PNG );
    PublishedBrand b = PublishedBrand.of( "Acme Analytics", "Acme", null, null, null, word, null, " Acme\nPDF ", pdf );
    assertEquals( "Acme PDF", b.pdfCreator() );
    assertEquals( "image/jpeg", b.companyLogo().mediaType() );
    PublishedBrand fallback = PublishedBrand.of( "Acme Analytics", null, null, null, null, word, null, "  ", null );
    assertEquals( "Acme Analytics", fallback.pdfCreator() );
    assertEquals( "image/png", fallback.companyLogo().mediaType() );
    PublishedBrand bare = PublishedBrand.of( "Acme", null, null, null, null, null, null );
    assertEquals( "Acme", bare.pdfCreator() );
    assertNull( bare.companyLogo() );
    assertEquals( "Helix", PublishedBrand.helix().pdfCreator() );
    assertNull( PublishedBrand.helix().companyLogo() );
  }
}
