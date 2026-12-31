/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.platform.tray.launcher;

import java.io.IOException;
import java.io.Reader;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.PosixFileAttributeView;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;
import java.util.stream.Stream;

/**
 * CWDI-392: what a worker running under its own account gets from the launcher, in {@code tray/worker-service/env}:
 * its settings, the registration token and its Carte password (never Tray's admin or submit token), its keys, and the
 * server plugins whose connectors it loads.
 *
 * <p>The install script makes {@code env/} owned by the server's account and the worker's group, with the group kept
 * on new files (setgid), and closed to everyone else. The launcher writes it at each start; the worker only reads it.
 */
final class WorkerKit {

  static final String SERVER_URL = "server.url";
  static final String REGISTRATION_TOKEN = "registration.token";
  static final String CARTE_PASSWORD = "carte.password";
  /** The settings of bundled.properties the worker needs, by the same names. */
  static final List<String> SETTINGS = List.of( "tray.port", "worker.port", "worker.heap", "worker.slots",
    "worker.stop-wait-seconds", "worker.connector-rescan-seconds" );

  private WorkerKit() {
  }

  /** Writes the kit; the reason it can't, or null. */
  static String write( Layout l, BundledSettings s, Secrets secrets, String serverUrl ) {
    Path env = l.serviceEnv();
    if ( !Files.isDirectory( env ) ) {
      return env + " is missing: worker.account=separate needs tray/service/install-worker-service to be run once";
    }
    try {
      if ( openToOthers( env ) ) {
        return env + " is open to every account; run tray/service/install-worker-service again";
      }
      Properties p = new Properties();
      p.setProperty( "tray.port", Integer.toString( s.trayPort() ) );
      p.setProperty( "worker.port", Integer.toString( s.workerPort() ) );
      p.setProperty( "worker.heap", s.workerHeap() );
      p.setProperty( "worker.slots", Integer.toString( s.workerSlots() ) );
      p.setProperty( "worker.stop-wait-seconds", Integer.toString( s.workerStopWaitSeconds() ) );
      p.setProperty( "worker.connector-rescan-seconds", Integer.toString( s.workerConnectorRescanSeconds() ) );
      p.setProperty( SERVER_URL, serverUrl );
      p.setProperty( REGISTRATION_TOKEN, secrets.get( Secrets.REGISTRATION ) );
      p.setProperty( CARTE_PASSWORD, secrets.get( Secrets.CARTE ) );
      StringWriter w = new StringWriter();
      p.store( w, "Written by the launcher at each start (CWDI-392); changes here are lost" );
      groupWrite( l.serviceSettings(), w.toString().getBytes( StandardCharsets.UTF_8 ) );

      for ( Path key : keyFiles( l.workerHome() ) ) {
        groupWrite( l.serviceKeys().resolve( key.getFileName().toString() ), Files.readAllBytes( key ) );
      }
      // CWDI-636: the keys the worker checks plugin packages against, as the server trusts them
      if ( Files.isRegularFile( l.serverTrustedKeys() ) ) {
        groupWrite( l.serviceTrustedKeys(), Files.readAllBytes( l.serverTrustedKeys() ) );
      } else {
        Files.deleteIfExists( l.serviceTrustedKeys() );
      }
      groupWrite( l.serviceConnectorPlugins(),
        ( String.join( "\n", connectorPlugins( l.system() ) ) + "\n" ).getBytes( StandardCharsets.UTF_8 ) );
      return null;
    } catch ( IOException e ) {
      return "the worker service's kit can't be written in " + env + ": " + e.getMessage();
    }
  }

  /** The worker's keys as WorkerRunKeys keeps them: {@code <KETTLE_HOME>/.kettle/tray-run-keys-*}. */
  static List<Path> keyFiles( Path kettleHome ) throws IOException {
    Path dir = kettleHome.resolve( ".kettle" );
    if ( !Files.isDirectory( dir ) ) {
      return List.of();
    }
    try ( Stream<Path> s = Files.list( dir ) ) {
      return s.filter( f -> f.getFileName().toString().startsWith( "tray-run-keys-" ) && Files.isRegularFile( f ) )
        .sorted().toList();
    }
  }

  /** The plugin folders of {@code system/} with a {@code connectors/} folder: the only ones the worker looks at. */
  static List<String> connectorPlugins( Path system ) throws IOException {
    List<String> out = new ArrayList<>();
    if ( !Files.isDirectory( system ) ) {
      return out;
    }
    try ( DirectoryStream<Path> s = Files.newDirectoryStream( system ) ) {
      for ( Path p : s ) {
        String name = p.getFileName().toString();
        if ( !name.startsWith( "." ) && Files.isDirectory( p.resolve( "connectors" ), LinkOption.NOFOLLOW_LINKS ) ) {
          out.add( name );
        }
      }
    }
    out.sort( null );
    return out;
  }

  /** The kit as the worker reads it. */
  static Properties read( Layout l ) throws IOException {
    Properties p = new Properties();
    try ( Reader r = Files.newBufferedReader( l.serviceSettings(), StandardCharsets.UTF_8 ) ) {
      p.load( r );
    }
    for ( String needed : List.of( SERVER_URL, REGISTRATION_TOKEN, CARTE_PASSWORD ) ) {
      if ( p.getProperty( needed, "" ).isBlank() ) {
        throw new IOException( l.serviceSettings() + " has no " + needed + "; start the server once first" );
      }
    }
    return p;
  }

  /** True when POSIX permissions let every account in; access lists (Windows) are the install script's. */
  static boolean openToOthers( Path p ) throws IOException {
    PosixFileAttributeView posix = Files.getFileAttributeView( p, PosixFileAttributeView.class );
    if ( posix == null ) {
      return false;
    }
    return !PosixFilePermissions.toString( posix.readAttributes().permissions() ).endsWith( "---" );
  }

  /** Writes a file the owner and the folder's group can read, and nobody else, not even for a moment. */
  private static void groupWrite( Path file, byte[] bytes ) throws IOException {
    Path tmp = file.resolveSibling( file.getFileName() + ".tmp" );
    Files.deleteIfExists( tmp );
    Files.createFile( tmp );
    groupOnly( tmp, false );
    Files.write( tmp, bytes, StandardOpenOption.TRUNCATE_EXISTING );
    Files.move( tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE );
    groupOnly( file, false );
  }

  /** Files only: setting a folder's permissions from Java would clear its setgid bit, and so env/'s group. */
  private static void groupOnly( Path p, boolean folder ) throws IOException {
    PosixFileAttributeView posix = Files.getFileAttributeView( p, PosixFileAttributeView.class );
    if ( posix != null && !folder ) {
      posix.setPermissions( PosixFilePermissions.fromString( "rw-r-----" ) );
    }
    // Windows: the folder's inherited access list, set by the install script, applies.
  }
}
