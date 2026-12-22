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

import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * Limits on what a zip unpacks to, counted while reading (CWBA-528, CWBA-546): the bytes that come out of the reader
 * are counted, the sizes written in the zip's headers are not trusted. Three limits: the unpacked size of all files
 * together, the number of files, and how many times larger one file may get unpacked than packed (checked once that
 * file is over {@value #RATIO_FROM} bytes unpacked, since small files can't cost much).
 * <p>
 * {@link PrptUnpackLimit} uses it for one report, {@link SolutionImportHandler} for the import of a whole zip. Use:
 * {@link #open}, then for each entry {@link #entry} and {@link #copy} (or {@link #skip}).
 */
public final class UnpackLimit {
  static final int RATIO_FROM = 1024 * 1024;

  /** Over a limit; the message says which, for the user. */
  public static final class TooLarge extends PlatformImportException {
    private static final long serialVersionUID = 1L;

    TooLarge( String message ) {
      super( message, PlatformImportException.PUBLISH_GENERAL_ERROR );
    }
  }

  private final String what;
  private final long maxUnpacked;
  private final int maxEntries;
  private final int maxRatio;
  private Counting counted;
  private long total;
  private int entries;
  private long packedAt;
  private long size;

  /**
   * @param what what is unpacked, as the messages name it: "report" or "zip file"
   */
  UnpackLimit( String what, long maxUnpacked, int maxEntries, int maxRatio ) {
    this.what = what;
    this.maxUnpacked = maxUnpacked;
    this.maxEntries = maxEntries;
    this.maxRatio = maxRatio;
  }

  /** The limits with each one taken from a system property, or the default when it is unset or not a positive number. */
  static UnpackLimit configured( String what, String unpackedMb, int defaultMb, String entries, int defaultEntries,
                                 String ratio, int defaultRatio ) {
    return new UnpackLimit( what, setting( unpackedMb, defaultMb ) * 1024L * 1024L, setting( entries, defaultEntries ),
      setting( ratio, defaultRatio ) );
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

  long maxUnpacked() {
    return maxUnpacked;
  }

  int maxEntries() {
    return maxEntries;
  }

  int maxRatio() {
    return maxRatio;
  }

  /** The reader to use; its bytes are counted. */
  public ZipInputStream open( InputStream packed ) {
    counted = new Counting( packed );
    return new ZipInputStream( counted );
  }

  /** Call for each entry the reader returns, before reading it. */
  public void entry( ZipEntry e ) throws TooLarge {
    if ( ++entries > maxEntries ) {
      throw new TooLarge( "The " + what + " holds more than " + maxEntries + " files, the most a " + what + " may hold" );
    }
    packedAt = counted.count;
    size = 0;
  }

  /** Copies the current entry to {@code out} (null: reads it through), stopping as soon as it is over a limit. */
  public void copy( ZipInputStream in, OutputStream out ) throws IOException, TooLarge {
    byte[] buf = new byte[ 8192 ];
    for ( int n; ( n = in.read( buf ) ) > 0; ) {
      count( n );
      if ( out != null ) {
        out.write( buf, 0, n );
      }
    }
  }

  /** Reads the current entry through without keeping it; it still counts. */
  public void skip( ZipInputStream in ) throws IOException, TooLarge {
    copy( in, null );
  }

  private void count( int n ) throws TooLarge {
    size += n;
    total += n;
    if ( total > maxUnpacked ) {
      throw new TooLarge( "The " + what + " is larger than " + maxUnpacked / ( 1024 * 1024 ) + " MB unpacked, the most a "
        + what + " may be" );
    }
    // what was read from the file for this entry so far; the reader reads ahead a little, which only helps it
    long packed = Math.max( 1, counted.count - packedAt );
    if ( size > RATIO_FROM && size > packed * maxRatio ) {
      throw new TooLarge( "A file in the " + what + " unpacks to more than " + maxRatio
        + " times its packed size, more than " + ( "report".equals( what ) ? "a report's files" : "real files" ) + " do" );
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
