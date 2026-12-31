/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.platform.tray.launcher;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.concurrent.TimeUnit;

/**
 * CWDI-392: the bundled worker as its own service, under its own account. systemd or the Windows service wrapper runs
 * {@code worker}: it reads the kit the launcher wrote (never tray/data), and runs Carte with the same command and
 * settings the launcher would use. A stop (SIGTERM, or {@code worker-stop} writing the stop file) lets running
 * pipelines finish first (CWDI-391).
 */
final class WorkerService {

  private WorkerService() {
  }

  /** Runs the worker until it ends; its exit code, so the service manager can start it again after a failure. */
  static int run( Layout l ) throws IOException, InterruptedException {
    Properties kit = WorkerKit.read( l );
    BundledSettings s = BundledSettings.from( kit );
    if ( !s.problems().isEmpty() ) {
      throw new IOException( l.serviceSettings() + ": " + String.join( "; ", s.problems() ) );
    }
    ProcessBuilder pb = prepare( l, s, kit );
    Process carte = pb.start();
    System.out.println( "The bundled worker runs (process " + carte.pid() + ")." );
    Thread stop = new Thread( () -> {
      if ( carte.isAlive() ) {
        try {
          Supervisor.endGracefully( carte.toHandle(), l.serviceStop(), !Supervisor.isWindows(),
            TimeUnit.SECONDS.toMillis( s.workerStopWaitSeconds() + 15L ) );
        } catch ( InterruptedException e ) {
          Thread.currentThread().interrupt();
          carte.destroyForcibly();
        }
      }
    }, "helix-worker-stop" );
    Runtime.getRuntime().addShutdownHook( stop );
    int code = carte.waitFor();
    try {
      Runtime.getRuntime().removeShutdownHook( stop );
    } catch ( IllegalStateException e ) {
      // already stopping
    }
    return code;
  }

  /** The worker's folders, keys and Carte login in state/, and its command and environment. */
  static ProcessBuilder prepare( Layout l, BundledSettings s, Properties kit ) throws IOException {
    OwnerOnly.folder( l.serviceState() );
    OwnerOnly.folder( l.serviceHome().resolve( ".kettle" ) );
    OwnerOnly.folder( l.serviceRun().resolve( "pwd" ) );
    OwnerOnly.folder( l.serviceLogs() );
    PluginSync.seed( l.serviceSyncedPlugins(), l.serviceTrustedKeys() );
    // The keys the launcher made, so they match the fingerprint Tray expects; kept owner-only in the worker's home.
    for ( Path key : keyFiles( l.serviceKeys() ) ) {
      OwnerOnly.write( l.serviceHome().resolve( ".kettle" ).resolve( key.getFileName().toString() ),
        Files.readString( key, StandardCharsets.UTF_8 ) );
    }
    OwnerOnly.write( l.serviceRun().resolve( "pwd" ).resolve( "kettle.pwd" ),
      "cluster: " + kit.getProperty( WorkerKit.CARTE_PASSWORD ) + "\n" );
    Files.deleteIfExists( l.serviceStop() );

    ProcessBuilder pb = new ProcessBuilder( new Supervisor( l, s ).workerCommand( l.serviceSyncedPlugins() ) )
      .directory( l.serviceRun().toFile() );
    Map<String, String> env = pb.environment();
    Supervisor.workerEnvironment( env, s, kit.getProperty( WorkerKit.REGISTRATION_TOKEN ),
      kit.getProperty( WorkerKit.SERVER_URL ), l.serviceHome(), l.serviceStop() );
    Supervisor.connectorSettings( env, l, s );
    PluginSync.environment( env, l, l.serviceSyncedPlugins() );
    // Only the plugins the launcher listed: this account can't list system/, and needn't.
    env.put( "HELIX_CONNECTOR_PLUGINS", "@" + l.serviceConnectorPlugins() );
    Path log = l.serviceLogs().resolve( "worker.log" );
    if ( !Files.exists( log ) ) {
      Files.createFile( log );
      OwnerOnly.restrict( log, false );
    }
    pb.redirectErrorStream( true );
    pb.redirectOutput( ProcessBuilder.Redirect.appendTo( log.toFile() ) );
    pb.redirectInput( ProcessBuilder.Redirect.from( new File( Supervisor.isWindows() ? "NUL" : "/dev/null" ) ) );
    return pb;
  }

  private static List<Path> keyFiles( Path dir ) throws IOException {
    if ( !Files.isDirectory( dir ) ) {
      return List.of();
    }
    try ( var s = Files.list( dir ) ) {
      return s.filter( Files::isRegularFile ).filter( f -> f.getFileName().toString().startsWith( "tray-run-keys-" )
        && !f.getFileName().toString().endsWith( ".tmp" ) ).sorted().toList();
    }
  }

  /** Asks the running worker service to stop (the Windows service wrapper's stop): its runs may finish first. */
  static int stop( Layout l ) throws IOException {
    Path tmp = l.serviceStop().resolveSibling( "worker.stop.tmp" );
    Files.writeString( tmp, "" );
    Files.move( tmp, l.serviceStop(), StandardCopyOption.REPLACE_EXISTING );
    return 0;
  }
}
