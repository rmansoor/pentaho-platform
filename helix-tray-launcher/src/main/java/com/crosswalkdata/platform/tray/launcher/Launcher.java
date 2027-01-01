/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.platform.tray.launcher;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;
import java.util.Properties;
import java.util.concurrent.TimeUnit;

/**
 * The Tray and worker that come with the server (CWDI-330). start-pentaho runs {@code run} in the background, then
 * {@code wait-ready}; stop-pentaho runs {@code stop-worker} before Tomcat stops and {@code stop} after it.
 *
 * <pre>
 * java -jar helix-tray-launcher.jar run         [server folder]   start and watch Tray and the worker
 * java -jar helix-tray-launcher.jar wait-ready  [server folder]   wait until they run or can't (at most tray.start-wait-seconds + 30 s)
 * java -jar helix-tray-launcher.jar stop-worker [server folder]   stop the worker; its runs may finish first
 * java -jar helix-tray-launcher.jar stop        [server folder]   stop the worker, then Tray
 * java -jar helix-tray-launcher.jar status      [server folder]
 * java -jar helix-tray-launcher.jar worker      [server folder]   run the worker as its own service (CWDI-392)
 * java -jar helix-tray-launcher.jar worker-stop [server folder]   ask that worker to stop; its runs may finish first
 * </pre>
 *
 * {@code worker} and {@code worker-stop} run under the worker's own account (worker.account=separate): they read only
 * tray/worker-service, end with the worker's exit code, and never read bundled.properties or tray/data.
 *
 * Every command ends with exit code 0 unless it was called wrongly, so a problem here never keeps the server from
 * starting or stopping. Why something doesn't run is in tray/status.properties and on the Tray page.
 */
public final class Launcher {

  private Launcher() {
  }

  public static void main( String[] args ) throws Exception {
    if ( args.length < 1 || args.length > 2 ) {
      System.err.println( "Usage: helix-tray-launcher run|wait-ready|stop-worker|stop|status|worker|worker-stop [server folder]" );
      System.exit( 2 );
    }
    Layout l = new Layout( Path.of( args.length == 2 ? args[ 1 ] : "." ) );
    System.exit( command( args[ 0 ], l ) );
  }

  static int command( String name, Layout l ) throws IOException, InterruptedException {
    // CWDI-392: the worker's own account may read only tray/worker-service
    if ( name.equals( "worker" ) ) {
      try {
        return WorkerService.run( l );
      } catch ( IOException e ) {
        System.err.println( "The bundled worker can't start: " + e ); // the kind too: "AccessDeniedException: <file>"
        return 1;
      }
    }
    if ( name.equals( "worker-stop" ) ) {
      return WorkerService.stop( l );
    }
    BundledSettings s = BundledSettings.read( l.settings() );
    switch ( name ) {
      case "run":
        return run( l, s );
      case "wait-ready":
        return waitReady( l, s );
      case "stop-worker":
        return stopWorker( l, s );
      case "stop":
        return stop( l, s );
      case "status":
        Properties st = Status.read( l.status() );
        System.out.println( "Bundled Tray: " + st.getProperty( "state", "unknown" )
          + ( st.getProperty( "reason" ) == null ? "" : " - " + st.getProperty( "reason" ) ) );
        return 0;
      default:
        System.err.println( "Unknown command " + name );
        return 2;
    }
  }

  static int run( Layout l, BundledSettings s ) throws IOException, InterruptedException {
    Log.toFile( l.logs().resolve( "launcher.log" ) );
    if ( Pids.alive( l.pids(), Supervisor.LAUNCHER ).filter( h -> h.pid() != ProcessHandle.current().pid() ).isPresent() ) {
      Log.line( "The bundled Tray already runs." );
      return 0;
    }
    Status.write( l.status(), Status.STARTING, null );
    if ( !s.problems().isEmpty() ) {
      String why = l.settings() + ": " + String.join( "; ", s.problems() );
      Status.write( l.status(), Status.NOT_RUNNING, why );
      Log.line( "Not started: " + why );
      return 0;
    }
    if ( s.mode() == BundledSettings.Mode.OFF ) {
      Status.write( l.status(), Status.OFF, "mode=off in " + l.settings() + ": pipelines don't run on a bundled Tray" );
      return 0;
    }
    if ( s.mode() == BundledSettings.Mode.EXTERNAL ) {
      Status.write( l.status(), Status.EXTERNAL, "mode=external in " + l.settings()
        + ": this server uses a Tray set up elsewhere" );
      return 0;
    }
    if ( !Files.exists( l.secrets() ) ) {
      // The first start. A server that already uses another Tray (an upgrade) keeps it: nothing new starts.
      String other = ServerSettings.otherTray( l, "http://127.0.0.1:" + s.trayPort() );
      if ( other != null ) {
        String text = Files.isRegularFile( l.settings() ) ? Files.readString( l.settings(), StandardCharsets.UTF_8 ) : "";
        Files.writeString( l.settings(), ServerSettings.property( text, "mode", "external" ), StandardCharsets.UTF_8 );
        Status.write( l.status(), Status.EXTERNAL, "this server already uses the Tray at " + other
          + ", so the bundled one doesn't start (mode=external in " + l.settings() + ")" );
        Log.line( "This server already uses the Tray at " + other + "; set mode=external." );
        return 0;
      }
    }
    return new Supervisor( l, s ).run();
  }

  /** Waits until the bundled Tray runs, or can't: then the server starts either way. */
  static int waitReady( Layout l, BundledSettings s ) throws InterruptedException {
    if ( s.mode() != BundledSettings.Mode.BUNDLED ) {
      return 0;
    }
    long until = System.nanoTime() + TimeUnit.SECONDS.toNanos( s.trayStartWaitSeconds() + 30L );
    // A status from an earlier start doesn't count: run (started just before this) writes a new one at once.
    java.time.Instant from = java.time.Instant.now().minusSeconds( 10 );
    while ( System.nanoTime() < until ) {
      Properties st = Status.read( l.status() );
      String state = written( st ).isBefore( from ) ? "" : st.getProperty( "state", "" );
      String reason = st.getProperty( "reason" );
      if ( state.equals( Status.RUNNING ) ) {
        System.out.println( "Bundled Tray runs at http://127.0.0.1:" + s.trayPort() + " with one worker." );
        return 0;
      }
      if ( state.equals( Status.NOT_RUNNING ) || state.equals( Status.OFF ) || state.equals( Status.EXTERNAL ) ) {
        System.out.println( "Bundled Tray: " + state + ( reason == null ? "" : " - " + reason )
          + ". The server starts anyway." );
        return 0;
      }
      Thread.sleep( 500 );
    }
    System.out.println( "Bundled Tray is still starting; the server starts anyway (see tray/logs)." );
    return 0;
  }

  private static java.time.Instant written( Properties st ) {
    try {
      return java.time.Instant.parse( st.getProperty( "at", "" ) );
    } catch ( java.time.format.DateTimeParseException e ) {
      return java.time.Instant.EPOCH;
    }
  }

  static int stopWorker( Layout l, BundledSettings s ) throws IOException, InterruptedException {
    Optional<ProcessHandle> launcher = Pids.alive( l.pids(), Supervisor.LAUNCHER );
    if ( launcher.isEmpty() ) {
      endWorkers( l, s );
      return 0;
    }
    Files.writeString( l.stopWorkerRequest(), "" );
    waitGone( l, Supervisor.WORKER, s.workerStopWaitSeconds() + 30 );
    waitGone( l, Supervisor.LONG_WORKER, 30 );
    return 0;
  }

  static int stop( Layout l, BundledSettings s ) throws IOException, InterruptedException {
    Optional<ProcessHandle> launcher = Pids.alive( l.pids(), Supervisor.LAUNCHER );
    if ( launcher.isPresent() ) {
      Files.createDirectories( l.data() );
      Files.writeString( l.stopRequest(), "" );
      if ( !launcher.get().onExit().thenApply( h -> true ).completeOnTimeout( false,
        s.workerStopWaitSeconds() + 60L, TimeUnit.SECONDS ).join() ) {
        Log.line( "The launcher didn't stop in time; stopping what it started." );
      }
    }
    // What is left, e.g. after the launcher was killed: only the recorded processes, checked by their start time.
    endWorkers( l, s );
    for ( String name : new String[] { Supervisor.TRAY, Supervisor.LAUNCHER } ) {
      Pids.alive( l.pids(), name ).ifPresent( Launcher::end );
    }
    Files.deleteIfExists( l.stopRequest() );
    Files.deleteIfExists( l.stopWorkerRequest() );
    return 0;
  }

  private static void waitGone( Layout l, String name, int seconds ) throws InterruptedException {
    long until = System.nanoTime() + TimeUnit.SECONDS.toNanos( seconds );
    while ( System.nanoTime() < until && Pids.alive( l.pids(), name ).isPresent() ) {
      Thread.sleep( 500 );
    }
  }

  /** The workers whose launcher is gone (the one for long runs too, CWDI-652). */
  private static void endWorkers( Layout l, BundledSettings s ) {
    Pids.alive( l.pids(), Supervisor.WORKER ).ifPresent( w -> endWorker( l, s, w, l.workerStop() ) );
    Pids.alive( l.pids(), Supervisor.LONG_WORKER ).ifPresent( w -> endWorker( l, s, w, l.longWorkerStop() ) );
  }

  /** A worker whose launcher is gone: asked as the launcher asks it (CWDI-391), then forced. */
  private static void endWorker( Layout l, BundledSettings s, ProcessHandle w, Path stopFile ) {
    try {
      Supervisor.endGracefully( w, stopFile, !Supervisor.isWindows(),
        TimeUnit.SECONDS.toMillis( s.workerStopWaitSeconds() + 15L ) );
    } catch ( InterruptedException e ) {
      Thread.currentThread().interrupt();
      w.destroyForcibly();
    }
  }

  private static void end( ProcessHandle h ) {
    h.destroy();
    if ( !h.onExit().thenApply( x -> true ).completeOnTimeout( false, 30, TimeUnit.SECONDS ).join() ) {
      h.destroyForcibly();
    }
  }
}
