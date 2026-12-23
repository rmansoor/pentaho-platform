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

package org.pentaho.platform.tray;

import java.io.IOException;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;

/**
 * Why the Tray that comes with the server (CWDI-330) doesn't run, from tray/status.properties in the server folder,
 * which its launcher writes. Added to the Tray page's message when Tray can't be reached or isn't set up.
 */
final class BundledTrayStatus {

  /** pentaho-solutions/../tray/status.properties */
  static final String FILE = "../tray/status.properties";

  private BundledTrayStatus() {
  }

  /** " The Tray that comes with this server ...", or "" when it runs or isn't there. */
  static String why( Path file ) {
    if ( file == null || !Files.isRegularFile( file ) ) {
      return "";
    }
    Properties p = new Properties();
    try ( Reader r = Files.newBufferedReader( file, StandardCharsets.UTF_8 ) ) {
      p.load( r );
    } catch ( IOException | RuntimeException e ) {
      return "";
    }
    String state = p.getProperty( "state", "" ).trim();
    String reason = p.getProperty( "reason", "" ).replaceAll( "\\p{Cntrl}", " " ).trim();
    switch ( state ) {
      case "not_running":
        return " The Tray that comes with this server doesn't run" + ( reason.isEmpty() ? "." : ": " + reason + "." );
      case "starting":
        return " The Tray that comes with this server is starting.";
      case "stopped":
        return " The Tray that comes with this server is stopped.";
      case "off":
        return " The Tray that comes with this server is switched off (tray/bundled.properties).";
      default:
        return "";
    }
  }
}
