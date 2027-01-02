/* SPDX-FileCopyrightText: 2027 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.helix.brand;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.ByteArrayOutputStream;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.zip.ZipEntry;
import java.util.zip.ZipException;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

/**
 * brand-pack.zip in and out (CWBA-1481). Reading is streamed and bounded, whatever the zip's headers claim: at most
 * 5 MB read, 50 entries, 64 KB for brand.json, 512 KB per file, 8 MB unpacked in all. Entry names must be brand.json or
 * a pack path ({@link BrandPack#PATH}): no "..", no absolute paths, no backslashes, no nested zips, nothing brand.json
 * doesn't name. A zip made from a folder (every entry under one top folder) is read as if made inside it; macOS
 * Finder's __MACOSX/ and .DS_Store entries are skipped. Images are checked and re-encoded ({@link BrandImages}).
 */
public final class BrandZip {

  public static final long MAX_ZIP = 5L * 1024 * 1024;
  public static final int MAX_ENTRIES = 50;
  public static final int MAX_BRAND_JSON = 64 * 1024;
  public static final long MAX_UNPACKED = 8L * 1024 * 1024;

  private static final ObjectMapper JSON = new ObjectMapper();

  /** The pack, or null with the problems. */
  public record Result( BrandPack pack, List<BrandProblem> problems ) {
    public boolean ok() {
      return pack != null && problems.isEmpty();
    }
  }

  private BrandZip() {
  }

  /** A zip that broke a limit while being read. */
  static final class Refused extends IOException {
    final BrandProblem problem;

    Refused( String rule, String message ) {
      super( message );
      this.problem = BrandProblem.of( "zip", rule, message );
    }
  }

  /** Counts what is read from the upload and stops past {@link #MAX_ZIP}. */
  static final class Bounded extends FilterInputStream {
    long read;

    Bounded( InputStream in ) {
      super( in );
    }

    private void count( long n ) throws Refused {
      if ( n > 0 ) {
        read += n;
        if ( read > MAX_ZIP ) {
          throw new Refused( "ZIP_SIZE", "The pack is larger than 5 MB" );
        }
      }
    }

    @Override
    public int read() throws IOException {
      int b = super.read();
      count( b < 0 ? 0 : 1 );
      return b;
    }

    @Override
    public int read( byte[] b, int off, int len ) throws IOException {
      int n = super.read( b, off, len );
      count( n );
      return n;
    }

    @Override
    public long skip( long n ) throws IOException {
      long s = super.skip( n );
      count( s );
      return s;
    }
  }

  public static Result read( InputStream upload ) {
    List<BrandProblem> problems = new ArrayList<>();
    Map<String, byte[]> raw = new LinkedHashMap<>();
    try ( ZipInputStream zip = new ZipInputStream( new Bounded( upload ) ) ) {
      int entries = 0;
      long unpacked = 0;
      ZipEntry e;
      while ( ( e = zip.getNextEntry() ) != null ) {
        if ( ++entries > MAX_ENTRIES ) {
          throw new Refused( "ZIP_ENTRIES", "The pack has more than " + MAX_ENTRIES + " entries" );
        }
        String name = e.getName();
        if ( name.contains( "\\" ) || name.startsWith( "/" ) || name.matches( "^[A-Za-z]:.*" )
          || List.of( name.split( "/" ) ).contains( ".." ) || name.indexOf( '\0' ) >= 0 ) {
          throw new Refused( "ZIP_PATH", "The pack has an entry outside the pack: " + printable( name ) );
        }
        if ( name.startsWith( "__MACOSX/" ) || name.equals( ".DS_Store" ) || name.endsWith( "/.DS_Store" ) ) {
          continue;
        }
        if ( e.isDirectory() ) {
          continue;
        }
        String lower = name.toLowerCase( java.util.Locale.ROOT );
        if ( lower.endsWith( ".zip" ) || lower.endsWith( ".jar" ) || lower.endsWith( ".hpk" ) ) {
          throw new Refused( "ZIP_NESTED", "The pack has a nested archive: " + printable( name ) );
        }
        if ( raw.containsKey( name ) ) {
          throw new Refused( "ZIP_PATH", "The pack has " + printable( name ) + " twice" );
        }
        int limit = name.endsWith( "brand.json" ) ? MAX_BRAND_JSON : BrandImages.MAX_BYTES;
        byte[] bytes = readBounded( zip, limit, name );
        unpacked += bytes.length;
        if ( unpacked > MAX_UNPACKED ) {
          throw new Refused( "ZIP_SIZE", "The pack unpacks to more than 8 MB" );
        }
        if ( bytes.length >= 4 && bytes[ 0 ] == 'P' && bytes[ 1 ] == 'K' && bytes[ 2 ] == 3 && bytes[ 3 ] == 4 ) {
          throw new Refused( "ZIP_NESTED", "The pack has a nested archive: " + printable( name ) );
        }
        raw.put( name, bytes );
      }
    } catch ( Refused r ) {
      problems.add( r.problem );
      return new Result( null, problems );
    } catch ( ZipException ex ) {
      problems.add( BrandProblem.of( "zip", "ZIP_PATH", "The file is not a readable zip" ) );
      return new Result( null, problems );
    } catch ( IOException ex ) {
      problems.add( BrandProblem.of( "zip", "ZIP_PATH", "The file is not a readable zip" ) );
      return new Result( null, problems );
    }
    return unpack( strip( raw ), problems );
  }

  private static byte[] readBounded( InputStream in, int limit, String name ) throws IOException {
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    byte[] buf = new byte[ 8192 ];
    int n;
    while ( ( n = in.read( buf ) ) > 0 ) {
      if ( out.size() + n > limit ) {
        throw new Refused( "ZIP_SIZE", printable( name ) + " is larger than " + ( limit / 1024 ) + " KB" );
      }
      out.write( buf, 0, n );
    }
    return out.toByteArray();
  }

  /** Drops one top folder that every entry shares, when brand.json is right under it. */
  static Map<String, byte[]> strip( Map<String, byte[]> raw ) {
    if ( raw.containsKey( "brand.json" ) || raw.isEmpty() ) {
      return raw;
    }
    String first = raw.keySet().iterator().next();
    int slash = first.indexOf( '/' );
    if ( slash <= 0 ) {
      return raw;
    }
    String top = first.substring( 0, slash + 1 );
    if ( !raw.containsKey( top + "brand.json" ) || !raw.keySet().stream().allMatch( k -> k.startsWith( top ) ) ) {
      return raw;
    }
    Map<String, byte[]> out = new LinkedHashMap<>();
    raw.forEach( ( k, v ) -> out.put( k.substring( top.length() ), v ) );
    return out;
  }

  private static Result unpack( Map<String, byte[]> entries, List<BrandProblem> problems ) {
    byte[] json = entries.get( "brand.json" );
    if ( json == null ) {
      problems.add( BrandProblem.of( "brand.json", "SCHEMA", "The pack has no brand.json at its top" ) );
      return new Result( null, problems );
    }
    JsonNode brand;
    try {
      brand = JSON.readTree( json );
    } catch ( IOException ex ) {
      brand = null;
    }
    if ( brand == null || !brand.isObject() ) {
      problems.add( BrandProblem.of( "brand.json", "SCHEMA", "brand.json is not a JSON object" ) );
      return new Result( null, problems );
    }
    int schema = brand.path( "schema" ).canConvertToInt() ? brand.path( "schema" ).asInt() : -1;
    if ( schema > BrandSchema.VERSION ) {
      problems.add( BrandProblem.of( "schema", "SCHEMA", "The pack has brand pack schema " + schema
        + "; this server reads " + BrandSchema.VERSION + " and older" ) );
      return new Result( null, problems );
    }
    problems.addAll( BrandSchema.get().validate( brand ) );
    if ( !problems.isEmpty() ) {
      return new Result( null, problems );
    }
    BrandPack named = new BrandPack( brand, Map.of() );
    List<String> wanted = named.namedFiles();
    Map<String, byte[]> files = new TreeMap<>();
    for ( Map.Entry<String, byte[]> e : entries.entrySet() ) {
      String name = e.getKey();
      if ( "brand.json".equals( name ) ) {
        continue;
      }
      if ( !BrandPack.PATH.matcher( name ).matches() || !wanted.contains( name ) ) {
        problems.add( BrandProblem.of( name, "ZIP_UNKNOWN_FILE", printable( name )
          + " is not a file brand.json names" ) );
        continue;
      }
      BrandImages.Result r = BrandImages.accept( name, e.getValue() );
      problems.addAll( r.problems() );
      if ( r.ok() ) {
        files.put( name, r.bytes() );
      }
    }
    for ( String w : wanted ) {
      if ( !entries.containsKey( w ) ) {
        problems.add( BrandProblem.of( w, "MISSING_FILE", "brand.json names " + w + ", but the pack has no such file" ) );
      }
    }
    if ( !problems.isEmpty() ) {
      return new Result( null, problems );
    }
    com.fasterxml.jackson.databind.node.ObjectNode b = brand.deepCopy();
    b.remove( "revision" );
    return new Result( new BrandPack( b, files ), problems );
  }

  /** brand-pack.zip of a pack: brand.json first, then the files. */
  public static byte[] write( BrandPack pack ) throws IOException {
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    try ( ZipOutputStream zip = new ZipOutputStream( out ) ) {
      zip.putNextEntry( new ZipEntry( "brand.json" ) );
      zip.write( JSON.writerWithDefaultPrettyPrinter().writeValueAsBytes( pack.brand() ) );
      zip.closeEntry();
      for ( Map.Entry<String, byte[]> e : pack.files().entrySet() ) {
        zip.putNextEntry( new ZipEntry( e.getKey() ) );
        zip.write( e.getValue() );
        zip.closeEntry();
      }
    }
    return out.toByteArray();
  }

  private static String printable( String name ) {
    String s = name.replaceAll( "[\\p{Cntrl}]", "?" );
    return s.length() > 120 ? s.substring( 0, 120 ) + "..." : s;
  }
}
