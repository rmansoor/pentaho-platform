/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.platform.tray.launcher;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeTrue;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFileAttributeView;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.List;
import java.util.Map;
import java.util.Properties;

import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

/** CWDI-392: the bundled worker under its own account: its kit, and the service command that reads it. */
public class WorkerServiceTest {

  @Rule
  public TemporaryFolder tmp = new TemporaryFolder();
  private Layout l;
  private Secrets secrets;
  private BundledSettings s;

  @Before
  public void server() throws Exception {
    l = new Layout( tmp.getRoot().toPath() );
    Files.createDirectories( l.workerLib() );
    Files.createDirectories( l.workerPlugins() );
    Files.createDirectories( l.webInf().resolve( "lib" ) );
    secrets = Secrets.loadOrCreate( l.secrets() );
    Properties p = new Properties();
    p.setProperty( "worker.account", "separate" );
    p.setProperty( "worker.port", "8598" );
    p.setProperty( "worker.heap", "1g" );
    p.setProperty( "worker.slots", "2" );
    s = BundledSettings.from( p );
    // The worker's keys, as WorkerRunKeys keeps them in the launcher's own worker home
    Path keys = Files.createDirectories( l.workerHome().resolve( ".kettle" ) );
    Files.writeString( keys.resolve( "tray-run-keys-helix-bundled-worker" ), "{\"keys\":1}" );
    Files.writeString( keys.resolve( "kettle.properties" ), "NOT=copied" );
    // Two server plugins with connectors, and one without
    Files.createDirectories( l.system().resolve( "connector-postgres/connectors/postgres" ) );
    Files.createDirectories( l.system().resolve( "connector-mysql/connectors/mysql" ) );
    Files.createDirectories( l.system().resolve( "helix-tray" ) );
    Files.createDirectories( l.system().resolve( ".hidden/connectors" ) );
  }

  /** env/ as the install script leaves it: the server's account and the worker's group, closed to others. */
  private void installed() throws Exception {
    Files.createDirectories( l.serviceEnv() );
    posix( l.serviceEnv(), "rwxr-x---" );
  }

  private static void posix( Path p, String mode ) throws Exception {
    PosixFileAttributeView v = Files.getFileAttributeView( p, PosixFileAttributeView.class );
    if ( v != null ) {
      v.setPermissions( PosixFilePermissions.fromString( mode ) );
    }
  }

  private static String mode( Path p ) throws Exception {
    return PosixFilePermissions.toString( Files.getFileAttributeView( p, PosixFileAttributeView.class ).readAttributes().permissions() );
  }

  private static boolean isPosix( Path p ) {
    return Files.getFileAttributeView( p, PosixFileAttributeView.class ) != null;
  }

  @Test
  public void theAccountSettingIsServerUnlessSaidOtherwise() {
    assertFalse( BundledSettings.from( new Properties() ).separateWorker() );
    assertTrue( s.separateWorker() );
    Properties p = new Properties();
    p.setProperty( "worker.account", "root" );
    BundledSettings wrong = BundledSettings.from( p );
    assertFalse( wrong.separateWorker() );
    assertEquals( List.of( "worker.account must be server or separate, not 'root'" ), wrong.problems() );
  }

  @Test
  public void noKitIsWrittenBeforeTheInstallScriptRan() throws Exception {
    String why = WorkerKit.write( l, s, secrets, "http://localhost:8080/pentaho/" );
    assertTrue( why, why.contains( "install-worker-service" ) );
    assertFalse( Files.exists( l.serviceEnv() ) );
  }

  @Test
  public void noKitIsWrittenInAFolderOpenToEveryone() throws Exception {
    assumeTrue( isPosix( tmp.getRoot().toPath() ) );
    Files.createDirectories( l.serviceEnv() );
    posix( l.serviceEnv(), "rwxr-xr-x" );
    String why = WorkerKit.write( l, s, secrets, "http://localhost:8080/pentaho/" );
    assertTrue( why, why.contains( "open to every account" ) );
    assertFalse( Files.exists( l.serviceSettings() ) );
  }

  @Test
  public void theKitHoldsOnlyWhatTheWorkerNeeds() throws Exception {
    installed();
    assertNull( WorkerKit.write( l, s, secrets, "http://localhost:8080/pentaho/" ) );

    String text = Files.readString( l.serviceSettings(), StandardCharsets.UTF_8 );
    Properties kit = WorkerKit.read( l );
    assertEquals( secrets.get( Secrets.REGISTRATION ), kit.getProperty( WorkerKit.REGISTRATION_TOKEN ) );
    assertEquals( secrets.get( Secrets.CARTE ), kit.getProperty( WorkerKit.CARTE_PASSWORD ) );
    assertEquals( "http://localhost:8080/pentaho/", kit.getProperty( WorkerKit.SERVER_URL ) );
    assertFalse( "never Tray's admin token", text.contains( secrets.get( Secrets.ADMIN ) ) );
    assertFalse( "never the submit token", text.contains( secrets.get( Secrets.SUBMIT ) ) );
    assertEquals( "8598", kit.getProperty( "worker.port" ) );
    assertEquals( "1g", kit.getProperty( "worker.heap" ) );

    assertEquals( List.of( "tray-run-keys-helix-bundled-worker" ), Files.list( l.serviceKeys() )
      .map( f -> f.getFileName().toString() ).filter( n -> n.startsWith( "tray-run-keys-" ) ).sorted().toList() );
    assertEquals( "connector-mysql\nconnector-postgres\n", Files.readString( l.serviceConnectorPlugins() ) );
    if ( isPosix( l.serviceEnv() ) ) {
      assertEquals( "rw-r-----", mode( l.serviceSettings() ) );
      assertEquals( "rw-r-----", mode( l.serviceKeys().resolve( "tray-run-keys-helix-bundled-worker" ) ) );
      assertEquals( "rwxr-x---", mode( l.serviceEnv() ) ); // as the install script left it: never changed here
    }

    // written again at each start: a new connector plugin shows up
    Files.createDirectories( l.system().resolve( "connector-oracle/connectors/oracle" ) );
    assertNull( WorkerKit.write( l, s, secrets, "http://localhost:8080/pentaho/" ) );
    assertTrue( Files.readString( l.serviceConnectorPlugins() ).contains( "connector-oracle" ) );
  }

  @Test
  public void theServiceRunsTheSameCarteWithItsOwnFolders() throws Exception {
    installed();
    assertNull( WorkerKit.write( l, s, secrets, "http://localhost:8080/pentaho/" ) );
    Properties kit = WorkerKit.read( l );
    BundledSettings fromKit = BundledSettings.from( kit );
    assertTrue( fromKit.problems().isEmpty() );

    ProcessBuilder pb = WorkerService.prepare( l, fromKit, kit );

    assertEquals( new Supervisor( l, s ).workerCommand( l.serviceSyncedPlugins() ), pb.command() );
    Map<String, String> env = pb.environment();
    assertEquals( l.serviceHome().toString(), env.get( "KETTLE_HOME" ) );
    assertEquals( secrets.get( Secrets.REGISTRATION ), env.get( "TRAY_TOKEN" ) );
    assertEquals( "http://127.0.0.1:8598", env.get( "TRAY_ADVERTISED_URL" ) );
    assertEquals( "2", env.get( "TRAY_SLOTS" ) );
    assertEquals( l.serviceStop().toString(), env.get( "TRAY_STOP_FILE" ) );
    assertEquals( "@" + l.serviceConnectorPlugins(), env.get( "HELIX_CONNECTOR_PLUGINS" ) );
    assertEquals( l.system().toString(), env.get( "HELIX_CONNECTOR_FOLDERS" ) );
    assertEquals( l.serviceRun().toFile(), pb.directory() );
    assertFalse( env.values().stream().anyMatch( v -> v.contains( secrets.get( Secrets.ADMIN ) ) ) );

    Path key = l.serviceHome().resolve( ".kettle/tray-run-keys-helix-bundled-worker" );
    assertEquals( "{\"keys\":1}", Files.readString( key ) );
    assertEquals( "cluster: " + secrets.get( Secrets.CARTE ) + "\n",
      Files.readString( l.serviceRun().resolve( "pwd/kettle.pwd" ) ) );
    if ( isPosix( key ) ) {
      assertEquals( "rw-------", mode( key ) );
      assertEquals( "rwx------", mode( l.serviceState() ) );
    }
  }

  /**
   * CWDI-636: the worker service keeps its plugins in step in its own state/, with the server's trusted keys, which
   * the launcher copies into env/ (the service's account can't read system/).
   */
  @Test
  public void theServiceKeepsItsPluginsInStepInItsOwnFolder() throws Exception {
    installed();
    Files.createDirectories( l.serverTrustedKeys().getParent() );
    Files.writeString( l.serverTrustedKeys(), "{\"keys\":[\"server\"]}" );
    assertNull( WorkerKit.write( l, s, secrets, "http://localhost:8080/pentaho/" ) );
    assertEquals( "{\"keys\":[\"server\"]}", Files.readString( l.serviceTrustedKeys() ) );
    Properties kit = WorkerKit.read( l );

    ProcessBuilder pb = WorkerService.prepare( l, BundledSettings.from( kit ), kit );
    Map<String, String> env = pb.environment();
    assertEquals( l.serviceSyncedPlugins().toString(), env.get( PluginSync.FOLDER_ENV ) );
    assertEquals( l.pluginManagerJar().toString(), env.get( PluginSync.CLASSPATH_ENV ) );
    Path keys = l.serviceSyncedPlugins().resolve( ".plugin-manager/trusted-keys.json" );
    assertEquals( "{\"keys\":[\"server\"]}", Files.readString( keys ) );
    assertFalse( "read-only", Files.isWritable( keys ) );

    // the server no longer has the file: neither has the worker, at its next start
    Files.delete( l.serverTrustedKeys() );
    assertNull( WorkerKit.write( l, s, secrets, "http://localhost:8080/pentaho/" ) );
    assertFalse( Files.exists( l.serviceTrustedKeys() ) );
    WorkerService.prepare( l, BundledSettings.from( kit ), kit );
    assertFalse( Files.exists( keys ) );
  }

  @Test
  public void theServiceCantStartWithoutItsKit() {
    try {
      WorkerKit.read( l );
    } catch ( java.io.IOException e ) {
      assertNotNull( e.getMessage() );
      return;
    }
    throw new AssertionError( "a missing kit must stop the service" );
  }

  @Test
  public void workerStopAsksTheServiceToStop() throws Exception {
    Files.createDirectories( l.serviceState() );
    assertEquals( 0, Launcher.command( "worker-stop", l ) );
    assertTrue( Files.exists( l.serviceStop() ) );
  }

  @Test
  public void theWorkerCommandsNeverReadTheLaunchersSettings() throws Exception {
    // bundled.properties unreadable for the worker's account: here, a folder where the file should be
    Files.createDirectories( l.settings() );
    Files.createDirectories( l.serviceState() );
    assertEquals( 0, Launcher.command( "worker-stop", l ) );
    assertEquals( 1, Launcher.command( "worker", l ) ); // no kit: says so and ends
  }
}
