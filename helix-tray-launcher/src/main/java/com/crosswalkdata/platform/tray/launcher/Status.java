/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.platform.tray.launcher;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Instant;
import java.util.Properties;

/**
 * tray/status.properties: whether the bundled Tray and worker run, and if not, why. The Tray page reads it when it can't
 * reach Tray. It never holds a secret.
 */
final class Status {

  static final String STARTING = "starting";
  static final String RUNNING = "running";
  static final String NOT_RUNNING = "not_running";
  static final String STOPPED = "stopped";
  static final String EXTERNAL = "external";
  static final String OFF = "off";

  private Status() {
  }

  static void write( Path file, String state, String reason ) {
    StringBuilder b = new StringBuilder( "# Written by the bundled Tray's launcher (CWDI-330). Don't edit.\n" );
    b.append( "state=" ).append( state ).append( '\n' );
    b.append( "at=" ).append( Instant.now() ).append( '\n' );
    if ( reason != null ) {
      b.append( "reason=" ).append( reason.replace( "\\", "\\\\" ).replace( "\n", " " ) ).append( '\n' );
    }
    try {
      Files.createDirectories( file.getParent() );
      Path tmp = file.resolveSibling( file.getFileName() + ".tmp" );
      Files.writeString( tmp, b, StandardCharsets.UTF_8 );
      Files.move( tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE );
    } catch ( IOException e ) {
      Log.line( "can't write " + file + ": " + e.getMessage() );
    }
  }

  static Properties read( Path file ) {
    try {
      return ServerSettings.load( file );
    } catch ( IOException e ) {
      return new Properties();
    }
  }
}
