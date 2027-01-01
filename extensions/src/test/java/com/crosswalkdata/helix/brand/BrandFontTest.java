/* SPDX-FileCopyrightText: 2027 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.helix.brand;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.Test;

/**
 * Uploaded WOFF2 fonts (CWBA-1495). The good file is Plus Jakarta Sans (SIL Open Font License 1.1, see fonts/OFL.txt
 * next to it); every bad file is made from it by changing a few bytes.
 */
public class BrandFontTest {

  static byte[] font() throws Exception {
    try ( InputStream in = BrandFontTest.class.getResourceAsStream( "fonts/plus-jakarta-sans.woff2" ) ) {
      return in.readAllBytes();
    }
  }

  /** The offset of each table directory entry's flags byte. */
  static List<Integer> entries( byte[] b ) {
    List<Integer> out = new ArrayList<>();
    int[] pos = { BrandFont.HEADER };
    int n = ( ( b[ 12 ] & 0xff ) << 8 ) | ( b[ 13 ] & 0xff );
    for ( int i = 0; i < n; i++ ) {
      out.add( pos[ 0 ] );
      int flags = b[ pos[ 0 ]++ ] & 0xff;
      int index = flags & 0x3f;
      if ( index == 63 ) {
        pos[ 0 ] += 4;
      }
      BrandFont.base128( b, pos );
      boolean glyfOrLoca = index == 10 || index == 11;
      if ( glyfOrLoca ? ( flags >> 6 ) == 0 : ( flags >> 6 ) != 0 ) {
        BrandFont.base128( b, pos );
      }
    }
    return out;
  }

  static int entryOf( byte[] b, int tagIndex ) {
    for ( int e : entries( b ) ) {
      if ( ( b[ e ] & 0x3f ) == tagIndex ) {
        return e;
      }
    }
    throw new AssertionError( "no table " + tagIndex );
  }

  static void u32( byte[] b, int o, long v ) {
    b[ o ] = (byte) ( v >> 24 );
    b[ o + 1 ] = (byte) ( v >> 16 );
    b[ o + 2 ] = (byte) ( v >> 8 );
    b[ o + 3 ] = (byte) v;
  }

  static String rule( String path, byte[] b ) {
    List<BrandProblem> p = BrandFont.check( path, b );
    return p.isEmpty() ? "ok" : p.get( 0 ).rule();
  }

  @Test
  public void aRealWoff2FontIsAccepted() throws Exception {
    byte[] f = font();
    assertTrue( BrandFont.check( "fonts/acme-sans.woff2", f ).toString(), BrandFont.check( "fonts/acme-sans.woff2", f )
      .isEmpty() );
    BrandImages.Result r = BrandImages.accept( "fonts/acme-sans.woff2", f );
    assertTrue( r.problems().toString(), r.ok() );
    assertArrayEquals( "kept as uploaded", f, r.bytes() );
    assertTrue( BrandImages.checkStored( "fonts/acme-sans.woff2", f ).isEmpty() );
    assertEquals( "woff2", BrandPack.type( f ) );
  }

  @Test
  public void badFontsAreRefused() throws Exception {
    byte[] good = font();
    Map<String, byte[]> bad = new LinkedHashMap<>();
    bad.put( "empty", new byte[ 0 ] );
    bad.put( "ttf", Arrays.copyOf( new byte[] { 0, 1, 0, 0, 0, 12 }, 400 ) );
    bad.put( "otf", Arrays.copyOf( "OTTO".getBytes( StandardCharsets.US_ASCII ), 400 ) );
    bad.put( "woff 1", Arrays.copyOf( "wOFF".getBytes( StandardCharsets.US_ASCII ), 400 ) );
    bad.put( "png", BrandImagesTest.png( 4, 4 ) );
    bad.put( "svg font", "<svg xmlns=\"http://www.w3.org/2000/svg\"><font/></svg>".getBytes( StandardCharsets.UTF_8 ) );
    bad.put( "header only", Arrays.copyOf( good, 20 ) );
    bad.put( "cut off", Arrays.copyOf( good, good.length - 100 ) );
    bad.put( "longer than it says", Arrays.copyOf( good, good.length + 10 ) );
    byte[] b;
    b = good.clone();
    u32( b, 4, 0x74746366L ); // ttcf
    bad.put( "collection", b );
    b = good.clone();
    u32( b, 4, 0x12345678L );
    bad.put( "unknown flavour", b );
    b = good.clone();
    b[ 12 ] = 0;
    b[ 13 ] = 0;
    bad.put( "no tables", b );
    b = good.clone();
    b[ 12 ] = 0x7f;
    bad.put( "too many tables", b );
    b = good.clone();
    b[ 15 ] = 1;
    bad.put( "reserved set", b );
    b = good.clone();
    u32( b, 16, 0x7fffffffL );
    bad.put( "unpacks to 2 GB", b );
    b = good.clone();
    u32( b, 20, 0x00ffffffL );
    bad.put( "compressed past the end", b );
    b = good.clone();
    u32( b, 28, 0x7ffffff0L );
    u32( b, 32, 100 );
    bad.put( "metadata past the end", b );
    b = good.clone();
    int first = entries( b ).get( 0 );
    int second = entries( b ).get( 1 );
    b[ second ] = b[ first ];
    bad.put( "a table twice", b );
    b = good.clone();
    b[ entryOf( b, 0 ) ] = (byte) ( ( b[ entryOf( b, 0 ) ] & 0xc0 ) | 36 ); // cmap becomes SVG
    bad.put( "svg table", b );
    b = good.clone();
    b[ entryOf( b, 5 ) ] = (byte) ( ( b[ entryOf( b, 5 ) ] & 0xc0 ) | 21 ); // name becomes PCLT
    bad.put( "no name table", b );
    b = good.clone();
    b[ entryOf( b, 0 ) + 1 ]--; // cmap one byte shorter than its data
    bad.put( "tables don't match the data", b );
    b = good.clone();
    b[ entryOf( b, 0 ) + 1 ] = (byte) 0x80; // a number with a leading zero
    bad.put( "damaged directory", b );
    b = good.clone();
    int data = entries( good ).get( entries( good ).size() - 1 ) + 8;
    for ( int i = data; i < b.length; i++ ) {
      b[ i ] = (byte) ( i * 31 );
    }
    bad.put( "garbage data", b );
    List<String> accepted = new ArrayList<>();
    for ( Map.Entry<String, byte[]> e : bad.entrySet() ) {
      List<BrandProblem> p = BrandFont.check( "fonts/x.woff2", e.getValue() );
      if ( p.isEmpty() ) {
        accepted.add( e.getKey() );
      } else {
        assertTrue( e.getKey() + ": " + p, p.get( 0 ).rule().startsWith( "FONT_" ) );
      }
      assertFalse( e.getKey(), BrandImages.accept( "fonts/x.woff2", e.getValue() ).ok() );
    }
    assertEquals( "accepted from the bad set", List.of(), accepted );
  }

  @Test
  public void theRulesNameWhatIsWrong() throws Exception {
    byte[] good = font();
    assertEquals( "FONT_TYPE", rule( "fonts/x.woff2", Arrays.copyOf( "wOFF".getBytes( StandardCharsets.US_ASCII ),
      100 ) ) );
    assertEquals( "FONT_TYPE", rule( "logos/x.woff2", good ) );
    assertEquals( "FONT_TYPE", rule( "fonts/x.ttf", good ) );
    assertEquals( "FONT_SIZE", rule( "fonts/x.woff2", Arrays.copyOf( good, BrandFont.MAX_BYTES + 1 ) ) );
    byte[] b = good.clone();
    b[ 15 ] = 1;
    assertEquals( "FONT_INVALID", rule( "fonts/x.woff2", b ) );
    assertTrue( BrandFont.check( "fonts/x.woff2", b ).get( 0 ).message().contains( "reserved" ) );
  }

  @Test
  public void base128FollowsTheSpecification() {
    assertEquals( 63, BrandFont.base128( new byte[] { 63 }, new int[] { 0 } ) );
    assertEquals( 128, BrandFont.base128( new byte[] { (byte) 0x81, 0 }, new int[] { 0 } ) );
    assertEquals( 0xffffffffL, BrandFont.base128( new byte[] { (byte) 0x8f, (byte) 0xff, (byte) 0xff, (byte) 0xff,
      0x7f }, new int[] { 0 } ) );
    assertEquals( "leading zero", -1, BrandFont.base128( new byte[] { (byte) 0x80, 1 }, new int[] { 0 } ) );
    assertEquals( "more than 32 bits", -1, BrandFont.base128( new byte[] { (byte) 0x90, (byte) 0x80, (byte) 0x80,
      (byte) 0x80, 0 }, new int[] { 0 } ) );
    assertEquals( "six bytes", -1, BrandFont.base128( new byte[] { (byte) 0x81, (byte) 0x81, (byte) 0x81, (byte) 0x81,
      (byte) 0x81, 1 }, new int[] { 0 } ) );
    assertEquals( "cut off", -1, BrandFont.base128( new byte[] { (byte) 0x81 }, new int[] { 0 } ) );
  }
}
