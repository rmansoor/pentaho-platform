/*! ******************************************************************************
 *
 * Pentaho
 *
 * Copyright (C) 2024 - 2026 by Pentaho Canada Inc. : http://www.pentaho.com
 *
 * Use of this software is governed by the Business Source License included
 * in the LICENSE.TXT file.
 *
 * Change Date: 2030-06-15
 ******************************************************************************/



package org.pentaho.platform.plugin.services.importer;

import java.io.ByteArrayInputStream;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * A limit on the unpacked size of an imported .prpt (CWBA-528). A .prpt is a zip, and the reporting engine unpacks all
 * of it into memory before it reads the report's title and description, so it is read through once first, with the
 * same reader the engine uses. The bytes that come out are counted while reading: the sizes written in the zip's
 * headers are not trusted. The same system properties as the Studio Reports plugin set the limits:
 * <ul>
 *   <li>{@value #UNPACKED_MB}: the unpacked size of all files together, {@value #MAX_UNPACKED_MB} MB by default;</li>
 *   <li>{@value #ENTRIES}: the number of files, {@value #MAX_ENTRIES} by default;</li>
 *   <li>{@value #RATIO}: how much larger one file may get unpacked than packed, {@value #MAX_RATIO} times by default,
 *   checked once that file is over 1 MB unpacked.</li>
 * </ul>
 * Real reports are far below: 4,939 .prpt files measured (samples, engine test reports) unpack to at most 0.9 MB,
 * with at most 61 files and a ratio of 33.
 */
public final class PrptUnpackLimit {
  public static final String UNPACKED_MB = "helix.prpt.maxUnpackedMB";
  public static final String ENTRIES = "helix.prpt.maxEntries";
  public static final String RATIO = "helix.prpt.maxRatio";

  static final int MAX_UNPACKED_MB = 200;
  static final int MAX_ENTRIES = 10000;
  static final int MAX_RATIO = 100;
  static final int RATIO_FROM = 1024 * 1024;

  private PrptUnpackLimit() {
  }

  /** Reads the whole file and throws a {@link PlatformImportException} that says why as soon as it is over a limit. */
  public static void check( byte[] prpt ) throws PlatformImportException {
    long maxUnpacked = setting( UNPACKED_MB, MAX_UNPACKED_MB ) * 1024L * 1024L;
    int maxEntries = setting( ENTRIES, MAX_ENTRIES );
    int maxRatio = setting( RATIO, MAX_RATIO );
    Counting counted = new Counting( new ByteArrayInputStream( prpt ) );
    long total = 0;
    int entries = 0;
    byte[] buf = new byte[ 8192 ];
    try ( ZipInputStream in = new ZipInputStream( counted ) ) {
      for ( ZipEntry e; ( e = in.getNextEntry() ) != null; ) {
        if ( ++entries > maxEntries ) {
          throw tooLarge( "The report holds more than " + maxEntries + " files, the most a report may hold" );
        }
        long packedAt = counted.count;
        long size = 0;
        for ( int n; ( n = in.read( buf ) ) > 0; ) {
          size += n;
          total += n;
          if ( total > maxUnpacked ) {
            throw tooLarge( "The report is larger than " + maxUnpacked / ( 1024 * 1024 ) + " MB unpacked, the most a report may be" );
          }
          long packed = Math.max( 1, counted.count - packedAt );
          if ( size > RATIO_FROM && size > packed * maxRatio ) {
            throw tooLarge( "A file in the report unpacks to more than " + maxRatio
              + " times its packed size, more than a report's files do" );
          }
        }
      }
    } catch ( IOException e ) {
      // not a readable zip: the engine says so when it reads it
    }
  }

  private static PlatformImportException tooLarge( String message ) {
    return new PlatformImportException( message, PlatformImportException.PUBLISH_GENERAL_ERROR );
  }

  static int setting( String name, int fallback ) {
    String v = System.getProperty( name );
    if ( v == null || v.trim().isEmpty() ) {
      return fallback;
    }
    try {
      int n = Integer.parseInt( v.trim() );
      return n > 0 ? n : fallback;
    } catch ( NumberFormatException e ) {
      return fallback;
    }
  }

  /** Counts the bytes read from the packed file. */
  private static final class Counting extends FilterInputStream {
    long count;

    Counting( InputStream in ) {
      super( in );
    }

    @Override
    public int read() throws IOException {
      int b = super.read();
      if ( b >= 0 ) {
        count++;
      }
      return b;
    }

    @Override
    public int read( byte[] b, int off, int len ) throws IOException {
      int n = super.read( b, off, len );
      if ( n > 0 ) {
        count += n;
      }
      return n;
    }

    @Override
    public long skip( long n ) throws IOException {
      long s = super.skip( n );
      count += s;
      return s;
    }
  }
}
