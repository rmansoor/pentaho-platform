/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.platform.tray.launcher;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.Properties;

import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

/** CWDI-330: what the launcher does before it starts anything, and when it starts nothing. */
public class LauncherTest {

  @Rule
  public TemporaryFolder tmp = new TemporaryFolder();
  private Layout l;

  @Before
  public void server() throws Exception {
    l = new Layout( tmp.getRoot().toPath() );
    Files.createDirectories( l.serverProperties().getParent() );
    Files.writeString( l.serverProperties(), "fully-qualified-server-url=http://localhost:8080/pentaho/\n" );
    Files.createDirectories( l.trayJar().getParent() );
    Files.writeString( l.trayJar(), "" );
    Files.createDirectories( l.workerLib() );
    Files.createDirectories( l.workerPlugins() );
    Files.createDirectories( l.webInf().resolve( "lib" ) );
  }

  private void settings( String text ) throws Exception {
    Files.writeString( l.settings(), text );
  }

  private Properties status() {
    return Status.read( l.status() );
  }

  @Test
  public void theDefaultsAreTheMeasuredSizes() throws Exception {
    BundledSettings s = BundledSettings.read( l.settings() );
    assertEquals( BundledSettings.Mode.BUNDLED, s.mode() );
    assertEquals( 8099, s.trayPort() );
    assertEquals( 8098, s.workerPort() );
    assertEquals( "256m", s.trayHeap() );
    assertEquals( "2g", s.workerHeap() );
    assertEquals( 3, s.workerSlots() );
    assertTrue( s.problems().isEmpty() );
  }

  @Test
  public void wrongSettingsStartNothingAndSayWhy() throws Exception {
    settings( "mode=sometimes\nworker.heap=lots\ntray.port=8098\n" );
    assertEquals( 0, Launcher.command( "run", l ) );
    assertEquals( Status.NOT_RUNNING, status().getProperty( "state" ) );
    String why = status().getProperty( "reason" );
    assertTrue( why, why.contains( "mode must be bundled, external or off" ) );
    assertTrue( why, why.contains( "worker.heap" ) );
    assertTrue( why, why.contains( "must differ" ) );
    assertFalse( Files.exists( l.secrets() ) );
  }

  @Test
  public void offAndExternalStartNothing() throws Exception {
    settings( "mode=off\n" );
    assertEquals( 0, Launcher.command( "run", l ) );
    assertEquals( Status.OFF, status().getProperty( "state" ) );
    settings( "mode=external\n" );
    assertEquals( 0, Launcher.command( "run", l ) );
    assertEquals( Status.EXTERNAL, status().getProperty( "state" ) );
    assertFalse( "no tokens are made", Files.exists( l.secrets() ) );
    assertEquals( 0, Launcher.command( "wait-ready", l ) ); // returns at once
  }

  @Test
  public void aServerThatAlreadyUsesAnotherTrayKeepsIt() throws Exception {
    settings( "# comment\nmode=bundled\n" );
    Files.createDirectories( l.trayPluginSettings().getParent() );
    Files.writeString( l.trayPluginSettings(), "tray.enabled=true\ntray.url=https://tray.internal:8443\ntray.adminToken=x\n" );
    assertEquals( 0, Launcher.command( "run", l ) );
    assertEquals( Status.EXTERNAL, status().getProperty( "state" ) );
    assertTrue( status().getProperty( "reason" ).contains( "https://tray.internal:8443" ) );
    assertEquals( "# comment\nmode=external\n", Files.readString( l.settings() ) );
    assertFalse( Files.exists( l.secrets() ) );
    assertEquals( "tray.enabled=true\ntray.url=https://tray.internal:8443\ntray.adminToken=x\n",
      Files.readString( l.trayPluginSettings() ) );
  }

  @Test
  public void anotherTrayInStudioPipelinesCountsToo() throws Exception {
    Files.createDirectories( l.pipelinesSettings().getParent() );
    Files.writeString( l.pipelinesSettings(), "<settings>\n  <tray-url>https://tray.internal:8443/</tray-url>\n</settings>\n" );
    assertEquals( "https://tray.internal:8443", ServerSettings.otherTray( l, "http://127.0.0.1:8099" ) );
    Files.writeString( l.pipelinesSettings(), "<settings>\n  <tray-url>http://127.0.0.1:8099</tray-url>\n</settings>\n" );
    assertNull( ServerSettings.otherTray( l, "http://127.0.0.1:8099" ) );
  }

  @Test
  public void aTakenPortStartsNothingAndSaysWhich() throws Exception {
    int port;
    try ( ServerSocket taken = new ServerSocket() ) {
      taken.bind( new InetSocketAddress( InetAddress.getLoopbackAddress(), 0 ) );
      port = taken.getLocalPort();
      settings( "tray.port=" + port + "\nworker.port=" + ( port == 65535 ? 65534 : port + 1 ) + "\n" );
      assertEquals( 0, Launcher.command( "run", l ) );
    }
    assertEquals( Status.NOT_RUNNING, status().getProperty( "state" ) );
    assertTrue( status().getProperty( "reason" ), status().getProperty( "reason" ).contains( "port " + port ) );
    assertEquals( 0, Launcher.command( "wait-ready", l ) );
  }

  /**
   * A port whose last program closed its connections a moment ago (TIME_WAIT, as Tray's after a stop) is free: a
   * restart right after stop-pentaho must start Tray again. A port something listens on is still taken.
   */
  @Test
  public void aPortJustLeftByTrayIsFreeAndAListenedOneIsnt() throws Exception {
    org.junit.Assume.assumeFalse( "Windows has no such wait for a stopped program's port", Supervisor.isWindows() );
    int port;
    try ( ServerSocket listener = new ServerSocket() ) {
      listener.setReuseAddress( true );
      listener.bind( new InetSocketAddress( InetAddress.getLoopbackAddress(), 0 ) );
      port = listener.getLocalPort();
      try ( java.net.Socket client = new java.net.Socket( InetAddress.getLoopbackAddress(), port );
            java.net.Socket served = listener.accept() ) {
        served.close(); // the listening side closes first, so its end of the connection waits (TIME_WAIT) on the port
        assertEquals( -1, client.getInputStream().read() );
      }
      assertFalse( "something listens on it", Supervisor.free( port ) );
    }
    assertTrue( "only a closed connection is left on it", Supervisor.free( port ) );
  }

  @Test
  public void aServerAddressWorkersCantUseStartsNothing() throws Exception {
    Files.writeString( l.serverProperties(), "fully-qualified-server-url=http://bi.example.com:8080/pentaho/\n" );
    assertEquals( 0, Launcher.command( "run", l ) );
    assertEquals( Status.NOT_RUNNING, status().getProperty( "state" ) );
    assertTrue( status().getProperty( "reason" ).contains( "must be https, or an address of this machine" ) );
  }

  @Test
  public void aPackageWithoutTrayStartsNothing() throws Exception {
    Files.delete( l.trayJar() );
    assertEquals( 0, Launcher.command( "run", l ) );
    assertTrue( status().getProperty( "reason" ).contains( "tray-server.jar is missing" ) );
  }

  @Test
  public void theServerAddressIsTakenAsTheServerChecksIt() throws Exception {
    assertEquals( "http://localhost:8080/pentaho", ServerSettings.serverUrl( l.serverProperties() ) );
    assertTrue( ServerSettings.usable( "https://bi.example.com/pentaho" ) );
    assertTrue( ServerSettings.usable( "http://127.0.0.1:8080/pentaho" ) );
    assertFalse( ServerSettings.usable( "http://bi.example.com/pentaho" ) );
    assertFalse( ServerSettings.usable( "ftp://localhost/pentaho" ) );
  }

  @Test
  public void stopWithNothingRunningDoesNothing() throws Exception {
    assertEquals( 0, Launcher.command( "stop-worker", l ) );
    assertEquals( 0, Launcher.command( "stop", l ) );
    assertEquals( 0, Launcher.command( "status", l ) );
  }

  @Test
  public void aRecordedProcessCountsOnlyWithItsStartTime() throws Exception {
    Files.createDirectories( l.data() );
    Pids.put( l.pids(), "me", ProcessHandle.current() );
    assertTrue( Pids.alive( l.pids(), "me" ).isPresent() );
    Files.writeString( l.pids(), "me=" + ProcessHandle.current().pid() + "@2001-01-01T00:00:00Z\n" );
    assertFalse( "another process with the same id", Pids.alive( l.pids(), "me" ).isPresent() );
  }

  @Test
  public void theTokensAreMadeOnceAndOnlyTheOwnerReadsThem() throws Exception {
    Secrets first = Secrets.loadOrCreate( l.secrets() );
    assertTrue( first.created() );
    for ( String k : new String[] { Secrets.REGISTRATION, Secrets.ADMIN, Secrets.SUBMIT, Secrets.CARTE } ) {
      assertEquals( 43, first.get( k ).length() );
    }
    assertNotEquals( first.get( Secrets.ADMIN ), first.get( Secrets.REGISTRATION ) );
    assertTrue( OwnerOnly.isClosed( l.secrets() ) );
    assertTrue( OwnerOnly.isClosed( l.data() ) );
    assertFalse( first.toString().contains( first.get( Secrets.ADMIN ) ) );

    Secrets again = Secrets.loadOrCreate( l.secrets() );
    assertFalse( again.created() );
    assertEquals( first.get( Secrets.ADMIN ), again.get( Secrets.ADMIN ) );

    // A missing one is added; the others stay.
    String text = Files.readString( l.secrets() ).replaceAll( "(?m)^submit-token=.*\\n", "" );
    Files.writeString( l.secrets(), text );
    Secrets third = Secrets.loadOrCreate( l.secrets() );
    assertEquals( first.get( Secrets.ADMIN ), third.get( Secrets.ADMIN ) );
    assertNotEquals( first.get( Secrets.SUBMIT ), third.get( Secrets.SUBMIT ) );
    assertTrue( OwnerOnly.isClosed( l.secrets() ) );
  }

  @Test
  public void emptySettingsAreFilledAndAnAdministratorsAreKept() throws Exception {
    Path page = l.trayPluginSettings();
    Files.createDirectories( page.getParent() );
    Files.writeString( page, "# The Tray page\ntray.enabled=false\ntray.url=\ntray.adminToken=\ntray.timeoutMs=5000\n" );
    assertTrue( ServerSettings.fillTrayPage( page, "http://127.0.0.1:8099", "tok" ) );
    assertEquals( "# The Tray page\ntray.enabled=true\ntray.url=http://127.0.0.1:8099\ntray.adminToken=tok\n"
      + "tray.timeoutMs=5000\n", Files.readString( page ) );
    assertTrue( OwnerOnly.isClosed( page ) );
    assertFalse( "filled once", ServerSettings.fillTrayPage( page, "http://127.0.0.1:8099", "other" ) );

    Files.writeString( page, "tray.enabled=false\ntray.url=https://tray.internal\ntray.adminToken=\n" );
    assertFalse( "someone else's Tray", ServerSettings.fillTrayPage( page, "http://127.0.0.1:8099", "tok" ) );
    assertFalse( "not installed", ServerSettings.fillTrayPage( l.server().resolve( "none.properties" ), "u", "t" ) );

    Path pipelines = l.pipelinesSettings();
    Files.createDirectories( pipelines.getParent() );
    Files.writeString( pipelines, "<settings>\n  <server-runs-enabled>false</server-runs-enabled>\n  <tray-url></tray-url>\n"
      + "  <tray-submit-token></tray-submit-token>\n</settings>\n" );
    assertTrue( ServerSettings.fillPipelines( pipelines, "http://127.0.0.1:8099", "s&t" ) );
    String xml = Files.readString( pipelines, StandardCharsets.UTF_8 );
    assertTrue( xml, xml.contains( "<server-runs-enabled>true</server-runs-enabled>" ) );
    assertTrue( xml, xml.contains( "<tray-url>http://127.0.0.1:8099</tray-url>" ) );
    assertTrue( xml, xml.contains( "<tray-submit-token>s&amp;t</tray-submit-token>" ) );
    assertEquals( "s&t", ServerSettings.element( xml, "tray-submit-token" ) );
    assertFalse( "filled once", ServerSettings.fillPipelines( pipelines, "http://127.0.0.1:8099", "x" ) );

    Files.writeString( pipelines, "<settings>\n</settings>\n" );
    assertTrue( ServerSettings.fillPipelines( pipelines, "http://127.0.0.1:8099", "t" ) );
    xml = Files.readString( pipelines );
    assertTrue( xml, xml.contains( "  <tray-url>http://127.0.0.1:8099</tray-url>\n" ) );
    assertTrue( xml, xml.contains( "  <server-runs-enabled>true</server-runs-enabled>\n" ) );
    assertTrue( xml, xml.endsWith( "</settings>\n" ) );
  }

  @Test
  public void tokensGoToTrayAsJsonText() {
    assertEquals( "\"a\\\"b\\\\c\\u000a\"", Supervisor.quote( "a\"b\\c\n" ) );
  }

  /** CWBA-799: the worker gets the server's folder for connectors, the interval, and never the server's drivers. */
  @Test
  public void theWorkerLoadsTheServersConnectorsButNotItsDrivers() {
    java.util.Map<String, String> env = new java.util.HashMap<>();
    env.put( "HELIX_CONNECTOR_DRIVERS", "/somewhere/connector-drivers" );
    java.util.Properties p = new java.util.Properties();
    p.setProperty( "worker.connector-rescan-seconds", "45" );
    Supervisor.connectorSettings( env, l, BundledSettings.from( p ) );
    assertEquals( l.solutions().resolve( "system" ).toString(), env.get( "HELIX_CONNECTOR_FOLDERS" ) );
    assertEquals( "45", env.get( "HELIX_CONNECTOR_RESCAN_SECONDS" ) );
    assertFalse( env.containsKey( "HELIX_CONNECTOR_DRIVERS" ) );

    assertEquals( 30, BundledSettings.from( new java.util.Properties() ).workerConnectorRescanSeconds() );
    p.setProperty( "worker.connector-rescan-seconds", "-1" );
    BundledSettings bad = BundledSettings.from( p );
    assertEquals( 30, bad.workerConnectorRescanSeconds() );
    assertTrue( bad.problems().stream().anyMatch( m -> m.contains( "worker.connector-rescan-seconds" ) ) );
  }

  /**
   * CWDI-636: the bundled worker keeps the plugins Tray wants in step in a folder of its own, which Kettle loads plugins
   * from, with the server's Plugin Manager command line; never in the server's own system/pipelines/plugins.
   */
  @Test
  public void theWorkerKeepsItsPluginsInStepInItsOwnFolder() throws Exception {
    Supervisor sup = new Supervisor( l, BundledSettings.from( new Properties() ) );
    String folders = sup.workerCommand().stream().filter( a -> a.startsWith( "-DKETTLE_PLUGIN_BASE_FOLDERS=" ) )
      .findFirst().orElseThrow();
    assertTrue( folders, folders.endsWith( "," + l.workerSyncedPlugins() ) );
    assertTrue( folders, folders.contains( l.kettlePlugins().toString() ) );
    assertFalse( l.workerSyncedPlugins().startsWith( l.system() ) );

    Map<String, String> env = new java.util.HashMap<>();
    PluginSync.environment( env, l, l.workerSyncedPlugins() );
    assertEquals( l.workerSyncedPlugins().toString(), env.get( PluginSync.FOLDER_ENV ) );
    assertEquals( tmp.getRoot().toPath().toAbsolutePath().normalize().resolve( "plugin-manager/lib/helix-plugins.jar" )
      .toString(), env.get( PluginSync.CLASSPATH_ENV ) );
  }

  @Test
  public void theSeededKeysAreTheServersReadOnlyAndMadeAgainAtEachStart() throws Exception {
    Path keys = l.workerSyncedPlugins().resolve( ".plugin-manager/trusted-keys.json" );
    PluginSync.seed( l.workerSyncedPlugins(), l.serverTrustedKeys() );
    assertTrue( Files.isDirectory( l.workerSyncedPlugins() ) );
    assertFalse( "no server keys: none trusted", Files.exists( keys ) );

    Files.createDirectories( l.serverTrustedKeys().getParent() );
    Files.writeString( l.serverTrustedKeys(), "one" );
    PluginSync.seed( l.workerSyncedPlugins(), l.serverTrustedKeys() );
    assertEquals( "one", Files.readString( keys ) );
    assertFalse( Files.isWritable( keys ) );

    Files.writeString( l.serverTrustedKeys(), "two" );
    PluginSync.seed( l.workerSyncedPlugins(), l.serverTrustedKeys() );
    assertEquals( "the server's list is the one that counts", "two", Files.readString( keys ) );
  }

  @Test
  public void aWorkerThatStagedPluginChangesStartsAgainAtOnce() {
    assertTrue( Supervisor.pluginRestart( false, 75 ) );
    assertFalse( "Tray itself has no plugins to load", Supervisor.pluginRestart( true, 75 ) );
    assertFalse( Supervisor.pluginRestart( false, 1 ) );
  }

  /**
   * CWDI-436: a Java process that runs out of memory can stay alive without working (its timers and heartbeat threads
   * died), and the launcher only starts a process again when it has ended. Both children end on OutOfMemoryError.
   */
  @Test
  public void bothChildrenEndWhenTheyRunOutOfMemory() throws Exception {
    Supervisor sup = new Supervisor( l, BundledSettings.from( new Properties() ) );
    assertTrue( sup.workerCommand().toString(), sup.workerCommand().contains( "-XX:+ExitOnOutOfMemoryError" ) );
    assertTrue( sup.trayCommand().toString(), sup.trayCommand().contains( "-XX:+ExitOnOutOfMemoryError" ) );
    assertTrue( sup.workerCommand().indexOf( "-XX:+ExitOnOutOfMemoryError" )
      < sup.workerCommand().indexOf( "org.pentaho.di.www.Carte" ) );
  }

  /** CWDI-436: the end of a child that ran out of memory says so, and what to change. */
  @Test
  public void anEndOutOfMemoryIsNamed() {
    assertEquals( "worker stopped by itself (exit code 3): it ran out of memory (worker.heap=2g). Raise worker.heap "
      + "or lower worker.slots in bundled.properties.", Supervisor.endLine( "worker", 3, "worker.heap", "2g" ) );
    assertEquals( "worker stopped by itself (exit code 1).", Supervisor.endLine( "worker", 1, "worker.heap", "2g" ) );
  }

  /**
   * CWDI-513: Tray gets data service scan limits of its own (Helix Data Services' defaults), and only Studio
   * Pipelines' token, besides the admin token, may name the person a run or scan is for. Tray's own tests show that
   * any other token naming someone still counts as itself.
   */
  /**
   * CWDI-649: a new installation keeps run logs. The key is made once, owner-only, 32 bytes in Base64, and is the same
   * at every later start; Tray gets its file. Turned off, Tray starts without it and the key stays.
   */
  @Test
  public void trayKeepsRunLogsWithAKeyMadeOnce() throws Exception {
    java.util.Map<String, String> env = new java.util.HashMap<>();
    BundledSettings on = BundledSettings.from( new Properties() );
    assertTrue( on.keepLogs() );
    assertEquals( null, Supervisor.keptLogs( env, l, on ) );
    assertEquals( l.runLogKey().toAbsolutePath().toString(), env.get( "TRAY_RUNS_LOGS_KEYFILE" ) );
    assertTrue( OwnerOnly.isClosed( l.runLogKey() ) );
    byte[] key = RunLogKey.read( l.runLogKey() );
    assertEquals( 32, key.length );

    java.util.Map<String, String> again = new java.util.HashMap<>();
    Supervisor.keptLogs( again, l, on );
    assertTrue( "the key is never replaced", java.util.Arrays.equals( key, RunLogKey.read( l.runLogKey() ) ) );

    Properties p = new Properties();
    p.setProperty( "tray.keep.logs", "false" );
    BundledSettings off = BundledSettings.from( p );
    assertTrue( off.problems().toString(), off.problems().isEmpty() );
    java.util.Map<String, String> offEnv = new java.util.HashMap<>( again );
    assertEquals( null, Supervisor.keptLogs( offEnv, l, off ) );
    assertFalse( offEnv.containsKey( "TRAY_RUNS_LOGS_KEYFILE" ) );
    assertTrue( "the key stays for the logs kept so far", Files.isRegularFile( l.runLogKey() ) );

    p.setProperty( "tray.keep.logs", "sometimes" );
    assertEquals( java.util.List.of( "tray.keep.logs must be true or false" ), BundledSettings.from( p ).problems() );
  }

  /** CWDI-462: the bundled Tray runs in evaluation mode, on this machine only. */
  @Test
  public void trayRunsInEvaluationModeOnLoopback() throws Exception {
    java.util.List<String> cmd = new Supervisor( l, BundledSettings.from( new Properties() ) ).trayCommand();
    assertTrue( cmd.toString(), cmd.contains( "--tray.mode=evaluation" ) );
    assertTrue( cmd.toString(), cmd.contains( "--server.address=127.0.0.1" ) );
    assertEquals( 1, cmd.stream().filter( a -> a.startsWith( "--tray.mode=" ) ).count() );
  }

  @Test
  public void trayGetsScanLimitsAndOnlyStudioPipelinesActsForOthers() throws Exception {
    Supervisor sup = new Supervisor( l, BundledSettings.from( new Properties() ) );
    java.util.List<String> cmd = sup.trayCommand();
    assertTrue( cmd.toString(), cmd.contains( "--tray.fairness.submit-on-behalf=admin,studio-pipelines" ) );
    assertEquals( 1, cmd.stream().filter( a -> a.startsWith( "--tray.fairness.submit-on-behalf=" ) ).count() );
    assertTrue( cmd.toString(), cmd.stream().anyMatch( a -> a.startsWith( "--tray.server-runs.servers.studio-pipelines=" ) ) );
    assertTrue( cmd.toString(), cmd.contains( "--tray.scans.max-rows=1000000" ) );
    assertTrue( cmd.toString(), cmd.contains( "--tray.scans.max-bytes=1073741824" ) );
    assertTrue( cmd.toString(), cmd.contains( "--tray.scans.max-seconds=600" ) );
    assertTrue( cmd.toString(), cmd.stream().noneMatch( a -> a.startsWith( "--tray.rows.max-" ) ) );

    Properties p = new Properties();
    p.setProperty( "tray.scans.max-rows", "5000000" );
    p.setProperty( "tray.scans.max-bytes", "2147483648" );
    p.setProperty( "tray.scans.max-seconds", "1200" );
    BundledSettings more = BundledSettings.from( p );
    assertTrue( more.problems().toString(), more.problems().isEmpty() );
    java.util.List<String> raised = new Supervisor( l, more ).trayCommand();
    assertTrue( raised.toString(), raised.contains( "--tray.scans.max-rows=5000000" ) );
    assertTrue( raised.toString(), raised.contains( "--tray.scans.max-bytes=2147483648" ) );
    assertTrue( raised.toString(), raised.contains( "--tray.scans.max-seconds=1200" ) );

    p.setProperty( "tray.scans.max-rows", "20000000" );
    p.setProperty( "tray.scans.max-bytes", "lots" );
    p.setProperty( "tray.scans.max-seconds", "0" );
    BundledSettings bad = BundledSettings.from( p );
    assertEquals( bad.problems().toString(), 3, bad.problems().size() );
    assertTrue( bad.problems().get( 0 ).startsWith( "tray.scans.max-rows must be a number from 1 to 10000000" ) );
    assertEquals( BundledSettings.SCAN_MAX_ROWS, bad.scanMaxRows() );
    assertEquals( BundledSettings.SCAN_MAX_BYTES, bad.scanMaxBytes() );
    assertEquals( BundledSettings.SCAN_MAX_SECONDS, bad.scanMaxSeconds() );
  }
}
