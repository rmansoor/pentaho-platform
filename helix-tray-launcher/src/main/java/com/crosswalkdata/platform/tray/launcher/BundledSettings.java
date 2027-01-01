/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.platform.tray.launcher;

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
 * @param scanMaxRows the most rows one data service scan may read (Tray's tray.scans.max-rows, CWDI-513)
 * @param scanMaxBytes the most bytes one scan may read (tray.scans.max-bytes)
 * @param scanMaxSeconds the most time one scan may take (tray.scans.max-seconds)
 * @param separateWorker worker.account=separate (CWDI-392): the worker runs as its own service under its own account,
 *                       set up by tray/service/install-worker-service; the launcher only writes its kit
 * @param keepLogs tray.keep.logs (CWDI-649): Tray keeps the logs of ended runs, encrypted with a key the launcher makes
 * @param longWorker long-worker.enabled (CWDI-652): a second worker, with the label pool=long, for long runs only
 * @param longWorkerPort long-worker.port; 0: the next free port after worker.port, chosen once and kept
 * @param longWorkerHeap long-worker.heap
 * @param longWorkerSlots long-worker.slots
 */
record BundledSettings( Mode mode, int trayPort, int workerPort, String trayHeap, String workerHeap, int workerSlots,
                        int workerStopWaitSeconds, int trayStartWaitSeconds, int workerConnectorRescanSeconds,
                        String databaseUrl,
                        String databaseUser, long scanMaxRows, long scanMaxBytes, int scanMaxSeconds,
                        boolean separateWorker, boolean keepLogs, boolean longWorker, int longWorkerPort,
                        String longWorkerHeap, int longWorkerSlots, List<String> problems ) {

  /** Helix Data Services' own defaults (scan.maxRows, scan.maxBytes, scan.maxSeconds), and Tray's bounds. */
  static final long SCAN_MAX_ROWS = 1_000_000L;
  static final long SCAN_MAX_BYTES = 1L << 30;
  static final int SCAN_MAX_SECONDS = 600;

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
    boolean separate = account( p, problems );
    boolean longWorker = yesNo( p, "long-worker.enabled", false, problems );
    int longWorkerPort = p.getProperty( "long-worker.port", "" ).isBlank() ? 0
      : number( p, "long-worker.port", 0, 1024, 65535, problems );
    if ( longWorkerPort == trayPort || longWorkerPort == workerPort ) {
      problems.add( "long-worker.port must differ from tray.port and worker.port" );
      longWorkerPort = 0;
    }
    if ( longWorker && separate ) {
      problems.add( "long-worker.enabled needs worker.account=server: a worker for long runs under its own account "
        + "isn't supported yet" );
    }
    String longWorkerHeap = heap( p, "long-worker.heap", "2g", problems );
    int longWorkerSlots = number( p, "long-worker.slots", 2, 1, 64, problems );
    return new BundledSettings( mode, trayPort, workerPort, heap( p, "tray.heap", "256m", problems ),
      heap( p, "worker.heap", "2g", problems ), number( p, "worker.slots", 3, 1, 64, problems ),
      number( p, "worker.stop-wait-seconds", 60, 0, 3600, problems ),
      number( p, "tray.start-wait-seconds", 30, 5, 600, problems ),
      number( p, "worker.connector-rescan-seconds", 30, 0, 3600, problems ),
      p.getProperty( "tray.database.url", "" ).trim(), p.getProperty( "tray.database.username", "" ).trim(),
      longNumber( p, "tray.scans.max-rows", SCAN_MAX_ROWS, 1, 10_000_000L, problems ),
      longNumber( p, "tray.scans.max-bytes", SCAN_MAX_BYTES, 1, 2L << 30, problems ),
      number( p, "tray.scans.max-seconds", SCAN_MAX_SECONDS, 1, 3600, problems ),
      separate, yesNo( p, "tray.keep.logs", true, problems ), longWorker, longWorkerPort, longWorkerHeap,
      longWorkerSlots, List.copyOf( problems ) );
  }

  /** worker.account: server (the worker is the launcher's child, as before) or separate (CWDI-392). */
  private static boolean account( Properties p, List<String> problems ) {
    String a = p.getProperty( "worker.account", "server" ).trim().toLowerCase( Locale.ROOT );
    if ( a.equals( "separate" ) ) {
      return true;
    }
    if ( !a.equals( "server" ) ) {
      problems.add( "worker.account must be server or separate, not '" + a + "'" );
    }
    return false;
  }

  private static boolean yesNo( Properties p, String key, boolean fallback, List<String> problems ) {
    String v = p.getProperty( key );
    if ( v == null || v.isBlank() ) {
      return fallback;
    }
    switch ( v.trim().toLowerCase( Locale.ROOT ) ) {
      case "true":
        return true;
      case "false":
        return false;
      default:
        problems.add( key + " must be true or false" );
        return fallback;
    }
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

  private static long longNumber( Properties p, String key, long fallback, long min, long max, List<String> problems ) {
    String v = p.getProperty( key );
    if ( v == null || v.isBlank() ) {
      return fallback;
    }
    try {
      long n = Long.parseLong( v.trim() );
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
