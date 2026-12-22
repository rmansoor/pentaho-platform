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
import java.io.IOException;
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

  private PrptUnpackLimit() {
  }

  /** Reads the whole file and throws a {@link PlatformImportException} that says why as soon as it is over a limit. */
  public static void check( byte[] prpt ) throws PlatformImportException {
    UnpackLimit limit = limits();
    try ( ZipInputStream in = limit.open( new ByteArrayInputStream( prpt ) ) ) {
      for ( ZipEntry e; ( e = in.getNextEntry() ) != null; ) {
        limit.entry( e );
        limit.skip( in );
      }
    } catch ( IOException e ) {
      // not a readable zip: the engine says so when it reads it
    }
  }

  /** The limits as set now. */
  static UnpackLimit limits() {
    return UnpackLimit.configured( "report", UNPACKED_MB, MAX_UNPACKED_MB, ENTRIES, MAX_ENTRIES, RATIO, MAX_RATIO );
  }

  static int setting( String name, int fallback ) {
    return UnpackLimit.setting( name, fallback );
  }
}
