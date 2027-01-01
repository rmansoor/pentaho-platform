/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.platform.tray.launcher;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

/**
 * Runs the bundled Tray and its worker next to the server (and a second worker for long runs when
 * long-worker.enabled, CWDI-652), restarts each when it stops by itself, and stops them when asked: the workers first,
 * so their runs can finish, then Tray.
 */
final class Supervisor {

  static final String LAUNCHER = "launcher";
  static final String TRAY = "tray";
  static final String WORKER = "worker";
  /** CWDI-652: the worker for long runs. */
  static final String LONG_WORKER = "worker-long";
  /** CWDI-652: the label Tray sends long runs by (its pool for long runs), and keeps other runs off. */
  static final String LONG_RUN_LABELS = "pool=long";
  private static final Duration FIRST_BACKOFF = Duration.ofSeconds( 5 );
  private static final Duration LONGEST_BACKOFF = Duration.ofMinutes( 5 );
  /** A process that ran this long counts as healthy: its next stop waits only the first backoff again. */
  private static final Duration STABLE = Duration.ofMinutes( 10 );
  private static final String[] OPENS = { "java.base/java.lang", "java.base/java.io", "java.base/java.lang.reflect",
    "java.base/java.net", "java.base/java.nio", "java.base/java.util", "java.base/sun.nio.ch", "java.base/java.math",
    "java.base/java.security", "java.base/sun.net.www.protocol.jar", "java.base/sun.net.www.protocol.file" };

  private final Layout l;
  private final BundledSettings s;
  private Secrets secrets;
  private String serverUrl;
  private String fingerprint;
  private Child tray;
  private Child worker;
  private Child longWorker;
  private boolean workerHeld;
  /** The fingerprints of the workers' keys, as {@code tray.bundled-worker.*} gets them; the second one may be null. */
  private String longFingerprint;
  private int longPort;
  /** CWDI-392: why the worker service can't run, when its kit couldn't be written; null otherwise. */
  private String workerProblem;

  Supervisor( Layout l, BundledSettings s ) {
    this.l = l;
    this.s = s;
  }

  /**
   * One worker the launcher starts: where it keeps its things, and what it is told.
   *
   * @param heapKey the setting for its heap, named when it runs out of memory
   * @param labels its labels (TRAY_LABELS), or null for none
   */
  record WorkerSpec( String name, String id, int port, String heap, String heapKey, String slotsKey, int slots,
                     Path home, Path run, Path stopFile, Path syncedPlugins, String labels ) {
  }

  /** The first worker, as before CWDI-652. */
  WorkerSpec firstWorker() {
    return new WorkerSpec( WORKER, Layout.WORKER_ID, s.workerPort(), s.workerHeap(), "worker.heap", "worker.slots",
      s.workerSlots(), l.workerHome(), l.workerRun(), l.workerStop(), l.workerSyncedPlugins(), null );
  }

  /** CWDI-652: the worker for long runs, or null when long-worker.enabled is off. */
  WorkerSpec longRunWorker() {
    if ( !s.longWorker() ) {
      return null;
    }
    if ( longPort == 0 ) {
      longPort = s.longWorkerPort() > 0 ? s.longWorkerPort() : keptLongPort();
    }
    return new WorkerSpec( LONG_WORKER, Layout.LONG_WORKER_ID, longPort, s.longWorkerHeap(), "long-worker.heap",
      "long-worker.slots", s.longWorkerSlots(), l.longWorkerHome(), l.longWorkerRun(), l.longWorkerStop(),
      l.longWorkerSyncedPlugins(), LONG_RUN_LABELS );
  }

  /**
   * The port chosen for the worker for long runs at its first start, or the next free one after worker.port. Kept: Tray
   * ends its approval for server runs when its address changes.
   */
  private int keptLongPort() {
    try {
      if ( Files.isRegularFile( l.longWorkerPort() ) ) {
        int kept = Integer.parseInt( Files.readString( l.longWorkerPort(), StandardCharsets.UTF_8 ).trim() );
        if ( kept >= 1024 && kept <= 65535 && kept != s.trayPort() && kept != s.workerPort() ) {
          return kept;
        }
      }
    } catch ( IOException | NumberFormatException e ) {
      // chosen again below
    }
    return nextFreePort( s.workerPort(), s.trayPort() );
  }

  /** The first port after {@code after} that is free on 127.0.0.1, other than {@code skip}. */
  static int nextFreePort( int after, int skip ) {
    for ( int p = after + 1; p <= 65535; p++ ) {
      if ( p != skip && free( p ) ) {
        return p;
      }
    }
    return after + 1 == skip ? after + 2 : after + 1; // none free: it says which is taken when it starts
  }

  /** For tests: the fingerprints {@link #prepare()} gets from the workers' keys. */
  void fingerprints( String first, String longRuns ) {
    fingerprint = first;
    longFingerprint = longRuns;
  }

  /** A child process with when it started and when it may be started again. */
  private static final class Child {
    final String name;
    /** The worker it is, or null for Tray. */
    final WorkerSpec spec;
    Process process;
    Instant started;
    Duration backoff = FIRST_BACKOFF;
    Instant nextStart = Instant.EPOCH;

    Child( String name, WorkerSpec spec ) {
      this.name = name;
      this.spec = spec;
    }

    boolean alive() {
      return process != null && process.isAlive();
    }
  }

  /** Returns the exit code for the launcher: 0 also when nothing could start, so the server still starts. */
  int run() throws IOException, InterruptedException {
    if ( Pids.alive( l.pids(), LAUNCHER ).filter( h -> h.pid() != ProcessHandle.current().pid() ).isPresent() ) {
      Log.line( "The bundled Tray already runs." );
      return 0;
    }
    OwnerOnly.folder( l.data() );
    Files.deleteIfExists( l.stopRequest() );
    Files.deleteIfExists( l.stopWorkerRequest() );
    Files.deleteIfExists( l.workerStop() );
    Files.deleteIfExists( l.longWorkerStop() );
    Pids.put( l.pids(), LAUNCHER, ProcessHandle.current() );
    Runtime.getRuntime().addShutdownHook( new Thread( () -> {
      boolean running = tray != null && tray.alive() || worker != null && worker.alive()
        || longWorker != null && longWorker.alive();
      stopAll();
      if ( running ) {
        Status.write( l.status(), Status.STOPPED, null );
      }
      Pids.remove( l.pids(), LAUNCHER );
    }, "helix-tray-stop" ) );
    try {
      String why = prepare();
      if ( why != null ) {
        Status.write( l.status(), Status.NOT_RUNNING, why );
        Log.line( "Not started: " + why );
        return 0;
      }
      supervise();
      return 0;
    } finally {
      Pids.remove( l.pids(), LAUNCHER );
    }
  }

  /** Everything before the first start; the reason nothing can start, or null. */
  String prepare() throws IOException, InterruptedException {
    Status.write( l.status(), Status.STARTING, null );
    try {
      serverUrl = ServerSettings.serverUrl( l.serverProperties() );
    } catch ( IOException e ) {
      return e.getMessage();
    }
    for ( Path needed : List.of( l.trayJar(), l.workerLib(), l.workerPlugins(), l.webInf().resolve( "lib" ) ) ) {
      if ( !Files.exists( needed ) ) {
        return needed + " is missing; this server package has no bundled Tray";
      }
    }
    String trayUrl = "http://127.0.0.1:" + s.trayPort();
    secrets = Secrets.loadOrCreate( l.secrets() );
    OwnerOnly.folder( l.logs() );
    // CWDI-392: a worker that is its own service may already listen on worker.port
    for ( int port : s.separateWorker() ? new int[] { s.trayPort() } : new int[] { s.trayPort(), s.workerPort() } ) {
      if ( !free( port ) ) {
        return "port " + port + " on 127.0.0.1 is taken by another program; set another tray.port or worker.port in "
          + l.settings();
      }
    }
    String fp = workerKeys( firstWorker() );
    if ( fp == null ) {
      return "the worker's keys couldn't be made or read; see " + l.logs().resolve( "launcher.log" );
    }
    fingerprint = fp;
    WorkerSpec longRuns = longRunWorker();
    if ( longRuns != null ) {
      if ( s.longWorkerPort() == 0 ) {
        OwnerOnly.write( l.longWorkerPort(), longRuns.port() + "\n" );
      }
      longFingerprint = workerKeys( longRuns );
      if ( longFingerprint == null ) {
        Log.line( "The keys of the worker for long runs couldn't be made or read; it starts without Tray's approval for "
          + "server runs." );
      }
      Log.line( "The worker for long runs uses port " + longRuns.port() + "." );
    }
    if ( s.separateWorker() ) {
      String why = WorkerKit.write( l, s, secrets, serverUrl );
      if ( why != null ) {
        workerProblem = why;
        Log.line( "The worker service can't get its kit: " + why );
      } else {
        Log.line( "Wrote the worker service's kit in " + l.serviceEnv() + "." );
      }
    }
    if ( ServerSettings.fillTrayPage( l.trayPluginSettings(), trayUrl, secrets.get( Secrets.ADMIN ) ) ) {
      Log.line( "Set up the Tray page for the bundled Tray." );
    }
    if ( ServerSettings.fillPipelines( l.pipelinesSettings(), trayUrl, secrets.get( Secrets.SUBMIT ) ) ) {
      Log.line( "Set up Studio Pipelines to run pipelines on the bundled Tray; the server reads it at its start." );
    }
    return null;
  }

  /**
   * True when nothing listens on 127.0.0.1 at that port. Connections that ended a moment ago (TIME_WAIT, as Tray's own
   * after a restart) don't count, as they don't for Tray and Carte, which bind with SO_REUSEADDR: without it, Linux
   * and macOS refuse the bind for up to a minute after a stop. A port another program listens on is still refused.
   * Not on Windows, where SO_REUSEADDR would let the bind take a port that is in use.
   */
  static boolean free( int port ) {
    try ( ServerSocket socket = new ServerSocket() ) {
      socket.setReuseAddress( !isWindows() );
      socket.bind( new InetSocketAddress( InetAddress.getLoopbackAddress(), port ) );
      return true;
    } catch ( IOException e ) {
      return false;
    }
  }

  private void supervise() throws InterruptedException {
    tray = new Child( TRAY, null );
    worker = new Child( WORKER, firstWorker() );
    WorkerSpec longRuns = longRunWorker();
    longWorker = longRuns == null ? null : new Child( LONG_WORKER, longRuns );
    String lastState = null;
    while ( true ) {
      if ( Files.exists( l.stopRequest() ) ) {
        stopAll();
        Status.write( l.status(), Status.STOPPED, null );
        Log.line( "Stopped." );
        return;
      }
      if ( Files.exists( l.stopWorkerRequest() ) && !workerHeld ) {
        workerHeld = true;
        stopWorkers();
      }
      String problem = null;
      if ( !tray.alive() ) {
        problem = startTray();
      } else if ( s.separateWorker() ) {
        problem = workerProblem; // the worker runs as its own service (CWDI-392)
      } else if ( !worker.alive() && !workerHeld ) {
        problem = startWorker( worker );
      }
      if ( problem == null && tray.alive() && longWorker != null && !longWorker.alive() && !workerHeld ) {
        problem = startWorker( longWorker );
      }
      boolean workerOk = ( s.separateWorker() ? workerProblem == null : worker.alive() || workerHeld )
        && ( longWorker == null || longWorker.alive() || workerHeld );
      String state = problem == null && tray.alive() && workerOk ? Status.RUNNING : Status.NOT_RUNNING;
      String key = state + "|" + problem;
      if ( !key.equals( lastState ) && ( problem != null || state.equals( Status.RUNNING ) ) ) {
        Status.write( l.status(), state, problem );
        lastState = key;
      }
      Thread.sleep( 500 );
    }
  }

  /** Starts Tray when its backoff allows, and waits until it answers. The problem, or null. */
  private String startTray() throws InterruptedException {
    if ( noteEnd( tray ) ) {
      return tray.process == null ? null : "Tray stopped by itself; it starts again soon (see " + log( TRAY ) + ")";
    }
    if ( !free( s.trayPort() ) ) {
      tray.nextStart = Instant.now().plus( tray.backoff );
      return "port " + s.trayPort() + " on 127.0.0.1 is taken by another program; Tray can't start";
    }
    ProcessBuilder pb = new ProcessBuilder( trayCommand() ).directory( l.data().toFile() );
    // Tokens go through the environment, so the process list doesn't show them.
    pb.environment().put( "SPRING_APPLICATION_JSON", trayJson() );
    String keyProblem = keptLogs( pb.environment(), l, s );
    if ( keyProblem != null ) {
      Log.line( keyProblem );
    }
    if ( !start( tray, pb ) ) {
      return "Tray can't start; see " + log( TRAY );
    }
    return awaitTray();
  }

  /**
   * CWDI-649: with tray.keep.logs (the default), Tray keeps the logs of ended runs, encrypted with the key in
   * {@link Layout#runLogKey()}, which is made at the first start and never replaced: logs kept so far need it. Turned
   * off, Tray starts without a key and keeps none; the key file stays, for when they are turned on again.
   *
   * @return why logs aren't kept although they should be, or null
   */
  static String keptLogs( java.util.Map<String, String> env, Layout l, BundledSettings s ) {
    env.remove( "TRAY_RUNS_LOGS_KEYFILE" );
    if ( !s.keepLogs() ) {
      return null;
    }
    try {
      env.put( "TRAY_RUNS_LOGS_KEYFILE", RunLogKey.ensure( l.runLogKey() ).toAbsolutePath().toString() );
      return null;
    } catch ( IOException | RuntimeException e ) {
      return "the run log key " + l.runLogKey() + " can't be made or read (" + e.getMessage()
        + "); Tray keeps no run logs until it can";
    }
  }

  /** The name of Studio Pipelines' submit token in Tray, the only one that may act for others. */
  static final String STUDIO_PIPELINES = "studio-pipelines";

  /** Tray's command line. */
  List<String> trayCommand() {
    List<String> cmd = new ArrayList<>( jvm( s.trayHeap() ) );
    cmd.addAll( List.of( "-jar", l.trayJar().toString(),
      // CWDI-462: the bundled Tray is the evaluation set-up: it answers on this machine only, approves its own worker
      // and keeps its own tokens. Standalone, Tray starts in production mode (https, approval, strong tokens). Trays
      // older than CWDI-462 ignore the setting.
      "--tray.mode=evaluation",
      "--server.address=127.0.0.1", "--server.port=" + s.trayPort(),
      "--spring.datasource.url=" + ( s.databaseUrl().isEmpty()
        ? "jdbc:h2:file:" + l.data().resolve( "tray-db" ).toAbsolutePath() : s.databaseUrl() ),
      "--tray.server-runs.servers." + STUDIO_PIPELINES + "=" + serverUrl,
      "--tray.workers.allowed-cidrs=127.0.0.1/32",
      "--tray.runs.log-allow-http=true",
      "--tray.bundled-worker.worker-id=" + Layout.WORKER_ID,
      "--tray.bundled-worker.fingerprint=" + fingerprint,
      // CWDI-513: only Studio Pipelines' token may name the person a run or scan is for, so data service scans and
      // server runs count per user in fair sharing. The admin token keeps the right it has by default.
      "--tray.fairness.submit-on-behalf=admin," + STUDIO_PIPELINES,
      // CWDI-513: data service scans read all of a service's rows; plain reads of rows keep Tray's tray.rows.* limits.
      "--tray.scans.max-rows=" + s.scanMaxRows(),
      "--tray.scans.max-bytes=" + s.scanMaxBytes(),
      "--tray.scans.max-seconds=" + s.scanMaxSeconds() ) );
    if ( !s.databaseUser().isEmpty() ) {
      cmd.add( "--spring.datasource.username=" + s.databaseUser() );
    }
    if ( s.longWorker() && longFingerprint != null ) {
      // CWDI-652: approved for server runs by Tray itself as the first worker is, with keys of its own
      cmd.add( "--tray.bundled-worker.others." + Layout.LONG_WORKER_ID + "=" + longFingerprint );
    }
    return cmd;
  }

  private String awaitTray() throws InterruptedException {
    long until = System.nanoTime() + TimeUnit.SECONDS.toNanos( s.trayStartWaitSeconds() );
    while ( System.nanoTime() < until && tray.alive() ) {
      if ( healthy( "http://127.0.0.1:" + s.trayPort() + "/actuator/health" ) ) {
        Log.line( "Tray answers at http://127.0.0.1:" + s.trayPort() + "." );
        return null;
      }
      Thread.sleep( 500 );
    }
    if ( tray.alive() ) {
      return "Tray didn't answer within " + s.trayStartWaitSeconds() + " s; see " + log( TRAY );
    }
    return "Tray stopped while starting; see " + log( TRAY );
  }

  private String trayJson() {
    StringBuilder b = new StringBuilder( "{\"tray\":{\"registration-token\":" ).append( quote( secrets.get( Secrets.REGISTRATION ) ) )
      .append( ",\"admin-token\":" ).append( quote( secrets.get( Secrets.ADMIN ) ) )
      .append( ",\"submitters\":{\"" + STUDIO_PIPELINES + "\":" ).append( quote( secrets.get( Secrets.SUBMIT ) ) ).append( "}}" );
    String dbPassword = secrets.get( Secrets.DATABASE );
    if ( !dbPassword.isEmpty() ) {
      b.append( ",\"spring\":{\"datasource\":{\"password\":" ).append( quote( dbPassword ) ).append( "}}" );
    }
    return b.append( '}' ).toString();
  }

  private String startWorker( Child c ) throws InterruptedException {
    WorkerSpec w = c.spec;
    String which = c == worker ? "the worker" : "the worker for long runs";
    if ( noteEnd( c ) ) {
      return c.process == null ? null : which + " stopped by itself; it starts again soon (see " + log( c.name ) + ")";
    }
    if ( !free( w.port() ) ) {
      c.nextStart = Instant.now().plus( c.backoff );
      return "port " + w.port() + " on 127.0.0.1 is taken by another program; " + which + " can't start";
    }
    try {
      OwnerOnly.folder( w.home() );
      OwnerOnly.folder( w.run().resolve( "pwd" ) );
      PluginSync.seed( w.syncedPlugins(), l.serverTrustedKeys() );
      // Carte's own login: random, and only in this file. Workers are reached through Tray's signed calls.
      OwnerOnly.write( w.run().resolve( "pwd" ).resolve( "kettle.pwd" ),
        "cluster: " + secrets.get( Secrets.CARTE ) + "\n" );
    } catch ( IOException e ) {
      return which + "'s folders can't be set up: " + e.getMessage();
    }
    ProcessBuilder pb = new ProcessBuilder( workerCommand( w ) ).directory( w.run().toFile() );
    workerEnvironment( pb.environment(), s, w, secrets.get( Secrets.REGISTRATION ), serverUrl );
    try {
      Files.deleteIfExists( w.stopFile() );
    } catch ( IOException e ) {
      return which + "'s old stop request " + w.stopFile() + " can't be removed: " + e.getMessage();
    }
    connectorSettings( pb.environment(), l, s );
    PluginSync.environment( pb.environment(), l, w.syncedPlugins() );
    return start( c, pb ) ? null : which + " can't start; see " + log( c.name );
  }

  /** The environment of a worker this launcher starts: the first one, or the one for long runs (CWDI-652). */
  static void workerEnvironment( Map<String, String> env, BundledSettings s, WorkerSpec w, String registrationToken,
                                 String serverUrl ) {
    workerEnvironment( env, s, registrationToken, serverUrl, w.home(), w.stopFile() );
    env.put( "TRAY_WORKER_ID", w.id() );
    env.put( "TRAY_ADVERTISED_URL", "http://127.0.0.1:" + w.port() );
    env.put( "TRAY_SLOTS", Integer.toString( w.slots() ) );
    if ( w.labels() == null ) {
      env.remove( "TRAY_LABELS" );
    } else {
      env.put( "TRAY_LABELS", w.labels() );
    }
  }

  /**
   * The worker's environment, the same whether it is this launcher's child or its own service (CWDI-392). Tokens go
   * through the environment, so the process list doesn't show them.
   */
  static void workerEnvironment( Map<String, String> env, BundledSettings s, String registrationToken, String serverUrl,
                                 Path home, Path stopFile ) {
    env.put( "KETTLE_HOME", home.toString() );
    env.put( "TRAY_ENABLED", "true" );
    env.put( "TRAY_URL", "http://127.0.0.1:" + s.trayPort() );
    env.put( "TRAY_TOKEN", registrationToken );
    env.put( "TRAY_WORKER_ID", Layout.WORKER_ID );
    env.put( "TRAY_ADVERTISED_URL", "http://127.0.0.1:" + s.workerPort() );
    env.put( "TRAY_SLOTS", Integer.toString( s.workerSlots() ) );
    env.put( "TRAY_LOG_ALLOW_HTTP", "Y" );
    env.put( "TRAY_SERVER_RUNS_ONLY", "Y" );
    env.put( "TRAY_PENTAHO_SERVERS", serverUrl );
    env.put( "TRAY_SHUTDOWN_WAIT_SECONDS", Integer.toString( s.workerStopWaitSeconds() ) );
    env.put( "TRAY_STOP_FILE", stopFile.toString() ); // CWDI-391: how it is asked to stop on Windows
    env.remove( "TRAY_WORKER_SECRET" );
  }

  /** The worker's command line, when it is this launcher's child. */
  List<String> workerCommand() {
    return workerCommand( l.workerSyncedPlugins() );
  }

  /** The command line of a worker this launcher starts (CWDI-652: the first, or the one for long runs). */
  List<String> workerCommand( WorkerSpec w ) {
    return workerCommand( w.syncedPlugins(), w.heap(), w.port() );
  }

  /** The worker's command line; {@code syncedPlugins} is the plugin folder it keeps in step with Tray (CWDI-636). */
  List<String> workerCommand( Path syncedPlugins ) {
    return workerCommand( syncedPlugins, s.workerHeap(), s.workerPort() );
  }

  private List<String> workerCommand( Path syncedPlugins, String heap, int port ) {
    List<String> cmd = new ArrayList<>( jvm( heap ) );
    cmd.addAll( List.of( "-DKETTLE_PLUGIN_BASE_FOLDERS=" + l.kettlePlugins() + "," + l.workerPlugins() + ","
      + syncedPlugins.toAbsolutePath().normalize(), "-cp", workerClasspath( false ) ) );
    for ( String open : OPENS ) {
      cmd.add( "--add-opens=" + open + "=ALL-UNNAMED" );
    }
    cmd.addAll( List.of( "org.pentaho.di.www.Carte", "127.0.0.1", Integer.toString( port ) ) );
    return cmd;
  }

  /**
   * Java and the options both children start with. CWDI-436: a process that runs out of memory ends (exit code 3)
   * instead of staying up with its timers and heartbeats dead, so the launcher starts it again.
   */
  static List<String> jvm( String heap ) {
    return List.of( java(), "-Xmx" + heap, "-XX:+ExitOnOutOfMemoryError", "-Dfile.encoding=UTF-8" );
  }

  /** The exit code of a JVM that ended on OutOfMemoryError with {@code -XX:+ExitOnOutOfMemoryError}. */
  static final int OUT_OF_MEMORY = 3;

  /** The log line for a child that ended by itself; one that ran out of memory says which setting to change. */
  static String endLine( String name, int exitCode, String heapKey, String heap ) {
    String line = name + " stopped by itself (exit code " + exitCode + ")";
    if ( exitCode == OUT_OF_MEMORY ) {
      line += ": it ran out of memory (" + heapKey + "=" + heap + "). Raise " + heapKey
        + ( heapKey.endsWith( "worker.heap" ) ? " or lower " + heapKey.replace( ".heap", ".slots" ) : "" )
        + " in bundled.properties";
    }
    return line + ".";
  }

  /**
   * CWBA-799: the worker loads the server's installed connectors from the server's own folder, checked
   * (helix-connectors-kettle reads only each connector's connector.json and lib/, of plugins that aren't turned off,
   * matching their package's checksums). Customer-supplied drivers still come through each run's grant, so the worker
   * is not pointed at the server's connector-drivers folder.
   */
  static void connectorSettings( Map<String, String> env, Layout l, BundledSettings s ) {
    env.put( "HELIX_CONNECTOR_FOLDERS", l.system().toString() );
    env.put( "HELIX_CONNECTOR_RESCAN_SECONDS", Integer.toString( s.workerConnectorRescanSeconds() ) );
    env.remove( "HELIX_CONNECTOR_DRIVERS" );
  }

  /**
   * After a child ended by itself: logs it, and true while its backoff hasn't passed yet. Each stop soon after a start
   * doubles the wait, up to five minutes; a run of ten minutes resets it.
   */
  private boolean noteEnd( Child c ) {
    if ( c.process != null && c.started != null && pluginRestart( c == tray, c.process.exitValue() ) ) {
      // CWDI-636: it staged plugin changes, which apply at start: again at once, and no crash for the backoff
      Log.line( c.name + " stopped to load its plugin changes (exit code " + PluginSync.RESTART + "); it starts again." );
      Pids.remove( l.pids(), c.name );
      c.nextStart = Instant.now();
      c.started = null;
      return false;
    }
    if ( c.process != null && c.started != null ) {
      boolean isTray = c == tray;
      Log.line( endLine( c.name, c.process.exitValue(), isTray ? "tray.heap" : c.spec.heapKey(),
        isTray ? s.trayHeap() : c.spec.heap() ) );
      Pids.remove( l.pids(), c.name );
      boolean stable = Duration.between( c.started, Instant.now() ).compareTo( STABLE ) >= 0;
      c.backoff = stable ? FIRST_BACKOFF : min( c.backoff.multipliedBy( 2 ), LONGEST_BACKOFF );
      c.nextStart = Instant.now().plus( stable ? FIRST_BACKOFF : c.backoff );
      c.started = null;
    }
    return Instant.now().isBefore( c.nextStart );
  }

  /** CWDI-636: the worker ended to load plugin changes it staged: start it again at once, not as a crash. */
  static boolean pluginRestart( boolean isTray, int exitCode ) {
    return !isTray && exitCode == PluginSync.RESTART;
  }

  private static Duration min( Duration a, Duration b ) {
    return a.compareTo( b ) <= 0 ? a : b;
  }

  private boolean start( Child c, ProcessBuilder pb ) {
    pb.redirectErrorStream( true );
    pb.redirectOutput( ProcessBuilder.Redirect.appendTo( log( c.name ).toFile() ) );
    pb.redirectInput( ProcessBuilder.Redirect.from( new File( isWindows() ? "NUL" : "/dev/null" ) ) );
    try {
      Path logFile = log( c.name );
      if ( !Files.exists( logFile ) ) {
        Files.createFile( logFile );
        OwnerOnly.restrict( logFile, false );
      }
      c.process = pb.start();
      c.started = Instant.now();
      Pids.put( l.pids(), c.name, c.process.toHandle() );
      Log.line( "Started " + c.name + " (process " + c.process.pid() + ")." );
      return true;
    } catch ( IOException e ) {
      Log.line( c.name + " can't start: " + e.getMessage() );
      c.nextStart = Instant.now().plus( c.backoff );
      return false;
    }
  }

  /** Stops the workers, then Tray. Each is asked first and forced only after its wait. */
  synchronized void stopAll() {
    stopWorkers();
    if ( tray != null ) {
      stop( tray, 30 );
    }
  }

  /**
   * CWDI-391: the worker is asked through its stop file on every system, and with SIGTERM too where there is one, so
   * on Windows (where destroy() ends a process at once) its running pipelines also get worker.stop-wait-seconds.
   */
  private void stopWorkers() {
    // both at once: each may wait up to worker.stop-wait-seconds for its runs
    Thread other = null;
    if ( longWorker != null && longWorker.alive() ) {
      other = new Thread( () -> stopWorker( longWorker ), "helix-tray-stop-" + LONG_WORKER );
      other.start();
    }
    if ( worker != null ) {
      stopWorker( worker );
    }
    if ( other != null ) {
      try {
        other.join();
      } catch ( InterruptedException e ) {
        Thread.currentThread().interrupt();
      }
    }
  }

  private void stopWorker( Child c ) {
    if ( !c.alive() ) {
      return;
    }
    Log.line( "Stopping " + c.name + " (waits up to " + s.workerStopWaitSeconds() + " s)." );
    try {
      if ( !endGracefully( c.process.toHandle(), c.spec.stopFile(), !isWindows(),
        TimeUnit.SECONDS.toMillis( s.workerStopWaitSeconds() + 15L ) ) ) {
        Log.line( c.name + " didn't stop in time; forced it." );
      }
    } catch ( InterruptedException e ) {
      Thread.currentThread().interrupt();
      c.process.destroyForcibly();
    }
    c.started = null;
    Pids.remove( l.pids(), c.name );
  }

  /**
   * Asks a worker to stop: writes its stop file, and sends SIGTERM when {@code sigterm} (not on Windows, where that is
   * a hard stop). Forces it when it hasn't ended after {@code waitMs}: its own wait for running work, and a little more
   * to tell Tray and leave.
   *
   * @return true when it ended by itself
   */
  static boolean endGracefully( ProcessHandle p, Path stopFile, boolean sigterm, long waitMs ) throws InterruptedException {
    try {
      Files.writeString( stopFile, "" );
    } catch ( IOException e ) {
      Log.line( "Can't write the stop request " + stopFile + ": " + e.getMessage() );
    }
    if ( sigterm ) {
      p.destroy();
    }
    if ( ended( p, waitMs ) ) {
      return true;
    }
    p.destroyForcibly();
    ended( p, 10_000 );
    return false;
  }

  private static boolean ended( ProcessHandle p, long ms ) throws InterruptedException {
    try {
      p.onExit().get( ms, TimeUnit.MILLISECONDS );
      return true;
    } catch ( java.util.concurrent.TimeoutException e ) {
      return !p.isAlive();
    } catch ( java.util.concurrent.ExecutionException e ) {
      return !p.isAlive();
    }
  }

  private void stop( Child c, int waitSeconds ) {
    if ( !c.alive() ) {
      return;
    }
    Log.line( "Stopping " + c.name + " (waits up to " + waitSeconds + " s)." );
    c.process.destroy(); // SIGTERM: the worker takes no new runs and lets the running ones finish
    try {
      // the worker's own wait, then a little more for it to tell Tray and leave
      if ( !c.process.waitFor( waitSeconds + 15L, TimeUnit.SECONDS ) ) {
        Log.line( c.name + " didn't stop in time; forcing it." );
        c.process.destroyForcibly().waitFor( 10, TimeUnit.SECONDS );
      }
    } catch ( InterruptedException e ) {
      Thread.currentThread().interrupt();
      c.process.destroyForcibly();
    }
    c.started = null;
    Pids.remove( l.pids(), c.name );
  }

  /** Makes the worker's keys if needed (WorkerRunKeys in the Tray plugin) and returns their fingerprint, or null. */
  private String workerKeys( WorkerSpec w ) throws IOException, InterruptedException {
    OwnerOnly.folder( w.home() );
    ProcessBuilder pb = new ProcessBuilder( java(), "-cp", workerClasspath( true ),
      "org.pentaho.di.plugins.tray.WorkerRunKeys", w.id() ).directory( l.data().toFile() );
    pb.environment().put( "KETTLE_HOME", w.home().toString() );
    pb.redirectErrorStream( false );
    pb.redirectError( ProcessBuilder.Redirect.appendTo( l.logs().resolve( "launcher.log" ).toFile() ) );
    Process p = pb.start();
    String out;
    try ( InputStream in = p.getInputStream() ) {
      out = new String( in.readAllBytes(), StandardCharsets.UTF_8 ).trim();
    }
    if ( !p.waitFor( 60, TimeUnit.SECONDS ) ) {
      p.destroyForcibly();
      return null;
    }
    String last = out.isEmpty() ? "" : out.substring( out.lastIndexOf( '\n' ) + 1 ).trim();
    if ( p.exitValue() != 0 || !last.matches( "([0-9a-f]{4} ){7}[0-9a-f]{4}" ) ) {
      return null;
    }
    Log.line( ( w.labels() == null ? "The bundled worker's" : "The bundled worker for long runs'" )
      + " key fingerprint: " + last );
    return last;
  }

  /**
   * The server's own Kettle and libraries, Jetty for Carte, the database drivers Tomcat has, and the administrator's;
   * with {@code plugin} also the Tray plugin's jars (to make the keys before Carte runs).
   */
  String workerClasspath( boolean plugin ) {
    List<String> parts = new ArrayList<>();
    parts.add( l.webInf().resolve( "classes" ).toString() );
    parts.add( l.webInf().resolve( "lib" ) + File.separator + "*" );
    parts.add( l.workerLib() + File.separator + "*" );
    for ( String prefix : List.of( "hsqldb", "postgresql", "mysql-connector" ) ) {
      parts.addAll( jars( l.tomcatLib(), prefix ) );
    }
    if ( Files.isDirectory( l.workerDrivers() ) ) {
      parts.add( l.workerDrivers() + File.separator + "*" );
    }
    if ( plugin ) {
      parts.addAll( jars( l.workerPlugins(), "" ) );
    }
    return String.join( File.pathSeparator, parts );
  }

  private static List<String> jars( Path dir, String prefix ) {
    if ( !Files.isDirectory( dir ) ) {
      return List.of();
    }
    try ( Stream<Path> files = Files.walk( dir, 4 ) ) {
      return files.filter( f -> f.getFileName().toString().startsWith( prefix ) && f.toString().endsWith( ".jar" ) )
        .map( Path::toString ).sorted().toList();
    } catch ( IOException e ) {
      return List.of();
    }
  }

  private Path log( String name ) {
    return l.logs().resolve( name + ".log" );
  }

  static boolean healthy( String url ) {
    try {
      HttpURLConnection c = (HttpURLConnection) new URL( url ).openConnection();
      c.setConnectTimeout( 1000 );
      c.setReadTimeout( 2000 );
      try {
        return c.getResponseCode() == 200;
      } finally {
        c.disconnect();
      }
    } catch ( IOException e ) {
      return false;
    }
  }

  /** The Java that runs this launcher; javaw on Windows, so no console window opens. */
  static String java() {
    Path bin = Path.of( System.getProperty( "java.home" ), "bin" );
    if ( isWindows() && Files.exists( bin.resolve( "javaw.exe" ) ) ) {
      return bin.resolve( "javaw.exe" ).toString();
    }
    return bin.resolve( isWindows() ? "java.exe" : "java" ).toString();
  }

  static boolean isWindows() {
    return System.getProperty( "os.name", "" ).toLowerCase( Locale.ROOT ).startsWith( "windows" );
  }

  static String quote( String s ) {
    StringBuilder b = new StringBuilder( "\"" );
    for ( char ch : s.toCharArray() ) {
      if ( ch == '"' || ch == '\\' ) {
        b.append( '\\' ).append( ch );
      } else if ( ch < 0x20 ) {
        b.append( String.format( "\\u%04x", (int) ch ) );
      } else {
        b.append( ch );
      }
    }
    return b.append( '"' ).toString();
  }
}
