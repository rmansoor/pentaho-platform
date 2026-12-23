/*! ******************************************************************************
 *
 * Pentaho
 *
 * Copyright (C) 2026 by Pentaho Canada Inc. : http://www.pentaho.com
 *
 * Use of this software is governed by the Business Source License included
 * in the LICENSE.TXT file.
 *
 * Change Date: 2030-06-15
 ******************************************************************************/

package org.pentaho.platform.tray.launcher;

import java.io.IOException;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Properties;

/**
 * tray/bundled.properties: whether Tray and the worker start with the server, and how big they are.
 *
 * @param mode bundled (start them), external (an existing Tray is used; nothing starts here) or off
 */
record BundledSettings( Mode mode, int trayPort, int workerPort, String trayHeap, String workerHeap, int workerSlots,
                        int workerStopWaitSeconds, int trayStartWaitSeconds, int workerConnectorRescanSeconds,
                        String databaseUrl,
                        String databaseUser, List<String> problems ) {

  enum Mode { BUNDLED, EXTERNAL, OFF }

  static BundledSettings read( Path file ) throws IOException {
    Properties p = new Properties();
    if ( Files.isRegularFile( file ) ) {
      try ( Reader r = Files.newBufferedReader( file, StandardCharsets.UTF_8 ) ) {
        p.load( r );
      }
    }
    return from( p );
  }

  static BundledSettings from( Properties p ) {
    List<String> problems = new ArrayList<>();
    String m = p.getProperty( "mode", "bundled" ).trim().toLowerCase( Locale.ROOT );
    Mode mode;
    switch ( m ) {
      case "bundled":
        mode = Mode.BUNDLED;
        break;
      case "external":
        mode = Mode.EXTERNAL;
        break;
      case "off":
        mode = Mode.OFF;
        break;
      default:
        problems.add( "mode must be bundled, external or off, not '" + m + "'" );
        mode = Mode.OFF;
    }
    int trayPort = number( p, "tray.port", 8099, 1024, 65535, problems );
    int workerPort = number( p, "worker.port", 8098, 1024, 65535, problems );
    if ( trayPort == workerPort ) {
      problems.add( "tray.port and worker.port must differ" );
    }
    return new BundledSettings( mode, trayPort, workerPort, heap( p, "tray.heap", "256m", problems ),
      heap( p, "worker.heap", "2g", problems ), number( p, "worker.slots", 3, 1, 64, problems ),
      number( p, "worker.stop-wait-seconds", 60, 0, 3600, problems ),
      number( p, "tray.start-wait-seconds", 30, 5, 600, problems ),
      number( p, "worker.connector-rescan-seconds", 30, 0, 3600, problems ),
      p.getProperty( "tray.database.url", "" ).trim(), p.getProperty( "tray.database.username", "" ).trim(),
      List.copyOf( problems ) );
  }

  private static int number( Properties p, String key, int fallback, int min, int max, List<String> problems ) {
    String v = p.getProperty( key );
    if ( v == null || v.isBlank() ) {
      return fallback;
    }
    try {
      int n = Integer.parseInt( v.trim() );
      if ( n >= min && n <= max ) {
        return n;
      }
    } catch ( NumberFormatException e ) {
      // below
    }
    problems.add( key + " must be a number from " + min + " to " + max );
    return fallback;
  }

  private static String heap( Properties p, String key, String fallback, List<String> problems ) {
    String v = p.getProperty( key, fallback ).trim().toLowerCase( Locale.ROOT );
    if ( !v.matches( "[1-9][0-9]{0,5}[mg]" ) ) {
      problems.add( key + " must look like 512m or 2g" );
      return fallback;
    }
    return v;
  }
}
