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
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.Optional;
import java.util.Properties;

/**
 * tray/data/pids.properties: the processes the launcher started, each with its start time, so a stop never hits
 * another program that got the same process id later.
 */
final class Pids {

  private Pids() {
  }

  static void put( Path file, String name, ProcessHandle p ) {
    try {
      Properties props = ServerSettings.load( file );
      props.setProperty( name, p.pid() + "@" + p.info().startInstant().map( Instant::toString ).orElse( "" ) );
      StringBuilder b = new StringBuilder();
      for ( String k : props.stringPropertyNames() ) {
        b.append( k ).append( '=' ).append( props.getProperty( k ) ).append( '\n' );
      }
      OwnerOnly.write( file, b.toString() );
    } catch ( IOException e ) {
      Log.line( "can't record the process id of " + name + ": " + e.getMessage() );
    }
  }

  static void remove( Path file, String name ) {
    try {
      Properties props = ServerSettings.load( file );
      if ( props.remove( name ) == null ) {
        return;
      }
      StringBuilder b = new StringBuilder();
      for ( String k : props.stringPropertyNames() ) {
        b.append( k ).append( '=' ).append( props.getProperty( k ) ).append( '\n' );
      }
      OwnerOnly.write( file, b.toString() );
    } catch ( IOException e ) {
      Log.line( "can't update " + file + ": " + e.getMessage() );
    }
  }

  /** The recorded process, if it still runs and started when it was recorded. */
  static Optional<ProcessHandle> alive( Path file, String name ) {
    String v;
    try {
      v = ServerSettings.load( file ).getProperty( name );
    } catch ( IOException e ) {
      return Optional.empty();
    }
    if ( v == null || !v.contains( "@" ) ) {
      return Optional.empty();
    }
    long pid;
    try {
      pid = Long.parseLong( v.substring( 0, v.indexOf( '@' ) ) );
    } catch ( NumberFormatException e ) {
      return Optional.empty();
    }
    String started = v.substring( v.indexOf( '@' ) + 1 );
    return ProcessHandle.of( pid ).filter( ProcessHandle::isAlive )
      .filter( h -> !started.isEmpty() && h.info().startInstant().map( Instant::toString ).orElse( "-" ).equals( started ) );
  }

  static boolean exists( Path file ) {
    return Files.isRegularFile( file );
  }
}
