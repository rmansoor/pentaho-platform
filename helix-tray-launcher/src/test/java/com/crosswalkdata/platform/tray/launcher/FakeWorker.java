/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.platform.tray.launcher;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

/**
 * A stand-in for the bundled worker in {@link GracefulStopTest}, run in its own JVM: {@code <stop file> <done file>
 * <work ms> answer|ignore}. With answer, it stops as the Tray plugin does on its stop file: it finishes its "running
 * work" (work ms), notes that in the done file, and exits normally.
 */
public final class FakeWorker {

  private FakeWorker() {
  }

  public static void main( String[] args ) throws Exception {
    Path stop = Paths.get( args[ 0 ] );
    Path done = Paths.get( args[ 1 ] );
    long workMs = Long.parseLong( args[ 2 ] );
    boolean answer = "answer".equals( args[ 3 ] );
    Files.writeString( done.resolveSibling( "started" ), "" );
    while ( !answer || !Files.exists( stop ) ) {
      Thread.sleep( 50 );
    }
    Files.delete( stop );
    Thread.sleep( workMs );
    Files.writeString( done, "finished" );
    System.exit( 0 );
  }
}
