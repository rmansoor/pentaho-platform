/* SPDX-FileCopyrightText: 2027 CrossWalk Data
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
import java.nio.file.Files;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;

import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

/**
 * CWDI-652: a second bundled worker for long runs, off unless turned on. It has the label pool=long, so Tray sends long
 * runs only there and keeps other runs off it; a long run that runs out of memory takes only that worker down.
 */
public class LongRunWorkerTest {

  @Rule
  public TemporaryFolder tmp = new TemporaryFolder();
  private Layout l;

  @Before
  public void server() throws Exception {
    l = new Layout( tmp.getRoot().toPath() );
    Files.createDirectories( l.serverProperties().getParent() );
    Files.writeString( l.serverProperties(), "fully-qualified-server-url=http://localhost:8080/pentaho/\n" );
  }

  private static BundledSettings on( String... more ) {
    Properties p = new Properties();
    p.setProperty( "long-worker.enabled", "true" );
    for ( int i = 0; i < more.length; i += 2 ) {
      p.setProperty( more[ i ], more[ i + 1 ] );
    }
    return BundledSettings.from( p );
  }

  @Test
  public void itIsOffUnlessTurnedOn() {
    BundledSettings s = BundledSettings.from( new Properties() );
    assertFalse( s.longWorker() );
    assertTrue( s.problems().isEmpty() );
    Supervisor sup = new Supervisor( l, s );
    assertNull( sup.longRunWorker() );
    assertTrue( sup.trayCommand().stream().noneMatch( a -> a.startsWith( "--tray.bundled-worker.others." ) ) );
  }

  @Test
  public void turnedOnItHasTwoGigabytesTwoSlotsAndTheLabelForLongRuns() throws Exception {
    BundledSettings s = on();
    assertTrue( s.problems().toString(), s.problems().isEmpty() );
    assertTrue( s.longWorker() );
    assertEquals( "2g", s.longWorkerHeap() );
    assertEquals( 2, s.longWorkerSlots() );

    Supervisor.WorkerSpec w = new Supervisor( l, s ).longRunWorker();
    assertEquals( Layout.LONG_WORKER_ID, w.id() );
    Map<String, String> env = new HashMap<>();
    Supervisor.workerEnvironment( env, s, w, "reg-token", "http://localhost:8080/pentaho/" );
    assertEquals( Layout.LONG_WORKER_ID, env.get( "TRAY_WORKER_ID" ) );
    assertEquals( "pool=long", env.get( "TRAY_LABELS" ) );
    assertEquals( "2", env.get( "TRAY_SLOTS" ) );
    assertEquals( "http://127.0.0.1:" + w.port(), env.get( "TRAY_ADVERTISED_URL" ) );
    assertEquals( l.longWorkerHome().toString(), env.get( "KETTLE_HOME" ) );
    assertEquals( l.longWorkerStop().toString(), env.get( "TRAY_STOP_FILE" ) );
    assertEquals( "http://127.0.0.1:8099", env.get( "TRAY_URL" ) );

    List<String> cmd = new Supervisor( l, s ).workerCommand( w );
    assertTrue( cmd.toString(), cmd.contains( "-Xmx2g" ) );
    assertTrue( cmd.toString(), cmd.contains( "-XX:+ExitOnOutOfMemoryError" ) );
    assertEquals( Integer.toString( w.port() ), cmd.get( cmd.size() - 1 ) );
    String folders = cmd.stream().filter( a -> a.startsWith( "-DKETTLE_PLUGIN_BASE_FOLDERS=" ) ).findFirst().orElseThrow();
    assertTrue( folders, folders.endsWith( "," + l.longWorkerSyncedPlugins() ) );
  }

  @Test
  public void theFirstWorkerKeepsItsOwnPlacesAndHasNoLabel() {
    BundledSettings s = on();
    Supervisor sup = new Supervisor( l, s );
    Supervisor.WorkerSpec first = sup.firstWorker();
    Supervisor.WorkerSpec second = sup.longRunWorker();
    assertEquals( Layout.WORKER_ID, first.id() );
    assertEquals( 8098, first.port() );
    Map<String, String> env = new HashMap<>();
    env.put( "TRAY_LABELS", "from=outside" );
    Supervisor.workerEnvironment( env, s, first, "reg-token", "http://localhost:8080/pentaho/" );
    assertFalse( env.containsKey( "TRAY_LABELS" ) );
    assertEquals( l.workerHome().toString(), env.get( "KETTLE_HOME" ) );
    assertNotEquals( first.home(), second.home() );
    assertNotEquals( first.run(), second.run() );
    assertNotEquals( first.stopFile(), second.stopFile() );
    assertNotEquals( first.syncedPlugins(), second.syncedPlugins() );
    assertNotEquals( first.name(), second.name() );
  }

  @Test
  public void itTakesTheNextFreePortAfterTheFirstWorker() throws Exception {
    try ( ServerSocket taken = new ServerSocket() ) {
      taken.bind( new InetSocketAddress( InetAddress.getLoopbackAddress(), 0 ) );
      int first = taken.getLocalPort() - 1;
      // the port right after the first worker's is taken here: the next one after it
      int port = Supervisor.nextFreePort( first, 1 );
      assertTrue( port > taken.getLocalPort() );
      assertTrue( Supervisor.free( port ) );
    }
    // never Tray's port, nor the first worker's
    int port = Supervisor.nextFreePort( 18_098, 18_099 );
    assertTrue( port >= 18_100 );
  }

  @Test
  public void itsPortCanBeSet() {
    BundledSettings s = on( "long-worker.port", "8097" );
    assertEquals( 8097, s.longWorkerPort() );
    assertEquals( 8097, new Supervisor( l, s ).longRunWorker().port() );
    assertEquals( List.of( "long-worker.port must differ from tray.port and worker.port" ),
      on( "long-worker.port", "8098" ).problems() );
  }

  @Test
  public void wrongSettingsSayWhich() {
    assertEquals( List.of( "long-worker.heap must look like 512m or 2g" ), on( "long-worker.heap", "lots" ).problems() );
    assertEquals( List.of( "long-worker.slots must be a number from 1 to 64" ), on( "long-worker.slots", "0" ).problems() );
    Properties p = new Properties();
    p.setProperty( "long-worker.enabled", "maybe" );
    assertEquals( List.of( "long-worker.enabled must be true or false" ), BundledSettings.from( p ).problems() );
  }

  /** The worker under its own account (CWDI-392) is one worker; a second one there is a later story. */
  @Test
  public void notWithAWorkerUnderItsOwnAccount() {
    assertEquals( List.of( "long-worker.enabled needs worker.account=server: a worker for long runs under its own "
      + "account isn't supported yet" ), on( "worker.account", "separate" ).problems() );
  }

  @Test
  public void trayApprovesItByItsOwnKeys() {
    Supervisor sup = new Supervisor( l, on() );
    sup.fingerprints( "0123 4567 89ab cdef 0123 4567 89ab cdef", "fedc ba98 7654 3210 fedc ba98 7654 3210" );
    List<String> cmd = sup.trayCommand();
    assertTrue( cmd.toString(), cmd.contains( "--tray.bundled-worker.worker-id=" + Layout.WORKER_ID ) );
    assertTrue( cmd.toString(), cmd.contains( "--tray.bundled-worker.fingerprint=0123 4567 89ab cdef 0123 4567 89ab cdef" ) );
    assertTrue( cmd.toString(), cmd.contains( "--tray.bundled-worker.others." + Layout.LONG_WORKER_ID
      + "=fedc ba98 7654 3210 fedc ba98 7654 3210" ) );
  }

  @Test
  public void anOutOfMemoryEndNamesItsOwnSettings() {
    assertEquals( "worker-long stopped by itself (exit code 3): it ran out of memory (long-worker.heap=2g). Raise "
      + "long-worker.heap or lower long-worker.slots in bundled.properties.",
      Supervisor.endLine( "worker-long", 3, "long-worker.heap", "2g" ) );
  }
}
