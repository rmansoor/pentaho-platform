/* SPDX-FileCopyrightText: 2027 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.helix.brand;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.brotli.dec.BrotliInputStream;

/**
 * Uploaded fonts (CWBA-1495): WOFF2 only, at most {@link #MAX_BYTES}. The file is read the way a browser starts to
 * read it: the header, the table directory, and the Brotli stream unpacked to exactly the size the directory gives
 * (never more, so a small file can't unpack into a large one). Font collections, SVG tables and fonts without the
 * basic tables are refused. The bytes are kept as uploaded; browsers check the glyph data again before using it.
 */
public final class BrandFont {

  /** 400 KB per file (design: "WOFF2 only, max 400 KB each, 4 files"). */
  public static final int MAX_BYTES = 400 * 1024;
  /** The unpacked font may be at most this large. */
  static final long MAX_SFNT = 8L * 1024 * 1024;
  static final int MAX_TABLES = 64;
  static final int HEADER = 48;

  /** The WOFF2 table tags by their index in the flags byte (WOFF2 specification, 5.1). */
  private static final String[] KNOWN = { "cmap", "head", "hhea", "hmtx", "maxp", "name", "OS/2", "post", "cvt ",
    "fpgm", "glyf", "loca", "prep", "CFF ", "VORG", "EBDT", "EBLC", "gasp", "hdmx", "kern", "LTSH", "PCLT", "VDMX",
    "vhea", "vmtx", "BASE", "GDEF", "GPOS", "GSUB", "EBSC", "JSTF", "MATH", "CBDT", "CBLC", "COLR", "CPAL", "SVG ",
    "sbix", "acnt", "avar", "bdat", "bloc", "bsln", "cvar", "fdsc", "feat", "fmtx", "fvar", "gvar", "hsty", "just",
    "lcar", "mort", "morx", "opbd", "prop", "trak", "Zapf", "Silf", "Glat", "Gloc", "Feat", "Sill" };
  private static final List<String> REQUIRED = List.of( "cmap", "head", "hhea", "hmtx", "maxp", "name" );

  private BrandFont() {
  }

  /** True when the bytes start like a WOFF2 file. */
  public static boolean looksLikeWoff2( byte[] b ) {
    return b != null && b.length >= 4 && b[ 0 ] == 'w' && b[ 1 ] == 'O' && b[ 2 ] == 'F' && b[ 3 ] == '2';
  }

  /** The problems of one font file; empty when it may be served. */
  public static List<BrandProblem> check( String path, byte[] bytes ) {
    List<BrandProblem> problems = new ArrayList<>();
    if ( !path.startsWith( "fonts/" ) || !path.endsWith( ".woff2" ) ) {
      problems.add( BrandProblem.of( path, "FONT_TYPE", path + ": fonts go in fonts/ as .woff2 files" ) );
    } else if ( bytes == null || bytes.length > MAX_BYTES ) {
      problems.add( BrandProblem.of( path, "FONT_SIZE", path + " is larger than 400 KB" ) );
    } else if ( !looksLikeWoff2( bytes ) ) {
      problems.add( BrandProblem.of( path, "FONT_TYPE", path + " is not a WOFF2 font (TTF, OTF and WOFF 1 are not "
        + "accepted: convert it to WOFF2)" ) );
    } else {
      String why = structure( bytes );
      if ( why != null ) {
        problems.add( BrandProblem.of( path, "FONT_INVALID", path + " can't be read as a WOFF2 font: " + why ) );
      }
    }
    return problems;
  }

  /** Why the file is not a usable WOFF2 font, or null. */
  static String structure( byte[] b ) {
    if ( b.length < HEADER ) {
      return "too short";
    }
    long flavor = u32( b, 4 );
    if ( flavor == 0x74746366L ) { // ttcf
      return "font collections are not accepted";
    }
    if ( flavor != 0x00010000L && flavor != 0x4F54544FL && flavor != 0x74727565L ) { // TrueType, OTTO, true
      return "unknown font flavour";
    }
    if ( u32( b, 8 ) != b.length ) {
      return "the length in the header is not the file's length";
    }
    int numTables = u16( b, 12 );
    if ( numTables < 1 || numTables > MAX_TABLES ) {
      return "it has " + numTables + " tables";
    }
    if ( u16( b, 14 ) != 0 ) {
      return "reserved header field is set";
    }
    long totalSfnt = u32( b, 16 );
    long compressed = u32( b, 20 );
    if ( totalSfnt < 12 || totalSfnt > MAX_SFNT ) {
      return "the unpacked size is out of range";
    }
    if ( !inFile( b, u32( b, 28 ), u32( b, 32 ) ) || !inFile( b, u32( b, 40 ), u32( b, 44 ) ) ) {
      return "metadata or private data lies outside the file";
    }
    int[] pos = { HEADER };
    Set<String> tags = new HashSet<>();
    long unpacked = 0;
    long declared = 0;
    for ( int i = 0; i < numTables; i++ ) {
      if ( pos[ 0 ] >= b.length ) {
        return "the table directory is cut off";
      }
      int flags = b[ pos[ 0 ]++ ] & 0xff;
      int index = flags & 0x3f;
      int transform = flags >> 6;
      String tag;
      if ( index == 63 ) {
        if ( pos[ 0 ] + 4 > b.length ) {
          return "the table directory is cut off";
        }
        tag = new String( b, pos[ 0 ], 4, java.nio.charset.StandardCharsets.ISO_8859_1 );
        pos[ 0 ] += 4;
      } else {
        tag = KNOWN[ index ];
      }
      if ( !tags.add( tag ) ) {
        return "the table " + tag.trim() + " appears twice";
      }
      if ( "SVG ".equals( tag ) ) {
        return "SVG glyph tables are not accepted";
      }
      long orig = base128( b, pos );
      if ( orig < 0 ) {
        return "the table directory is damaged";
      }
      boolean glyfOrLoca = "glyf".equals( tag ) || "loca".equals( tag );
      boolean transformed = glyfOrLoca ? transform == 0 : transform != 0;
      long length = orig;
      if ( transformed ) {
        length = base128( b, pos );
        if ( length < 0 ) {
          return "the table directory is damaged";
        }
        if ( "loca".equals( tag ) && length != 0 ) {
          return "the loca table is damaged";
        }
      }
      unpacked += length;
      declared += orig;
      if ( unpacked > MAX_SFNT || declared > MAX_SFNT ) {
        return "the unpacked size is out of range";
      }
    }
    for ( String t : REQUIRED ) {
      if ( !tags.contains( t ) ) {
        return "the " + t + " table is missing";
      }
    }
    if ( !tags.contains( "glyf" ) && !tags.contains( "CFF " ) && !tags.contains( "CFF2" ) ) {
      return "it has no glyphs";
    }
    if ( compressed < 1 || pos[ 0 ] + compressed > b.length ) {
      return "the compressed data lies outside the file";
    }
    try {
      if ( unpack( b, pos[ 0 ], (int) compressed ) != unpacked ) {
        return "the compressed data does not unpack to the tables' size";
      }
    } catch ( IOException | RuntimeException e ) {
      return "the compressed data can't be unpacked";
    }
    return null;
  }

  /** Unpacks at most one byte more than expected, and says how many it got. */
  private static long unpack( byte[] b, int offset, int length ) throws IOException {
    long n = 0;
    byte[] buf = new byte[ 8192 ];
    try ( InputStream in = new BrotliInputStream( new ByteArrayInputStream( b, offset, length ) ) ) {
      int r;
      while ( ( r = in.read( buf ) ) > 0 ) {
        n += r;
        if ( n > MAX_SFNT ) {
          break;
        }
      }
    }
    return n;
  }

  private static boolean inFile( byte[] b, long offset, long length ) {
    return offset == 0 && length == 0 || offset >= HEADER && length >= 0 && offset + length <= b.length;
  }

  /** A UIntBase128 (WOFF2 specification, 4.1), or -1 when it is not valid. */
  static long base128( byte[] b, int[] pos ) {
    long v = 0;
    for ( int i = 0; i < 5; i++ ) {
      if ( pos[ 0 ] >= b.length ) {
        return -1;
      }
      int d = b[ pos[ 0 ]++ ] & 0xff;
      if ( i == 0 && d == 0x80 ) {
        return -1; // leading zeros
      }
      if ( ( v & 0xFE000000L ) != 0 ) {
        return -1; // overflows 32 bits
      }
      v = ( v << 7 ) | ( d & 0x7f );
      if ( ( d & 0x80 ) == 0 ) {
        return v;
      }
    }
    return -1;
  }

  private static int u16( byte[] b, int o ) {
    return ( ( b[ o ] & 0xff ) << 8 ) | ( b[ o + 1 ] & 0xff );
  }

  private static long u32( byte[] b, int o ) {
    return ( (long) ( b[ o ] & 0xff ) << 24 ) | ( ( b[ o + 1 ] & 0xff ) << 16 ) | ( ( b[ o + 2 ] & 0xff ) << 8 )
      | ( b[ o + 3 ] & 0xff );
  }
}
