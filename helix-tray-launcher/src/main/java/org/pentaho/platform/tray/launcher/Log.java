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

import java.io.FileOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;

/** The launcher's own lines: on standard output, and in tray/logs/launcher.log once {@link #toFile} was called. */
final class Log {

  private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern( "yyyy-MM-dd HH:mm:ss" );
  private static PrintStream file;

  /** Also writes to this file (owner-only), e.g. when started by javaw, which has no standard output. */
  static synchronized void toFile( Path path ) {
    try {
      OwnerOnly.folder( path.getParent() );
      if ( !Files.exists( path ) ) {
        Files.createFile( path );
      }
      OwnerOnly.restrict( path, false );
      file = new PrintStream( new FileOutputStream( path.toFile(), true ), true, StandardCharsets.UTF_8 );
    } catch ( IOException e ) {
      System.out.println( "[helix-tray] can't write " + path + ": " + e.getMessage() );
    }
  }

  private Log() {
  }

  static synchronized void line( String text ) {
    String line = LocalDateTime.now().format( TIME ) + " [helix-tray] " + text;
    System.out.println( line );
    System.out.flush();
    if ( file != null ) {
      file.println( line );
    }
  }
}
