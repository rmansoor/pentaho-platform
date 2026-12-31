/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.platform.tray.launcher;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeFalse;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.TimeUnit;

import org.junit.After;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

/**
 * CWDI-391: how the launcher stops the worker, with real processes. Without SIGTERM (as on Windows, where destroy()
 * ends a process at once) the stop file alone lets the worker finish its running work; these run on every system,
 * so CI on Linux covers the Windows path. The worker's side (the Tray plugin) is tested with a real Carte in
 * pentaho-kettle (SigtermCarteTest).
 */
public class GracefulStopTest {

  @Rule
  public TemporaryFolder tmp = new TemporaryFolder();

  private Process worker;
  private Path stop;
  private Path done;

  @After
  public void tearDown() {
    if ( worker != null ) {
      worker.destroyForcibly();
    }
  }

  private void start( long workMs, String mode ) throws Exception {
    stop = tmp.getRoot().toPath().resolve( "worker.stop" );
    done = tmp.getRoot().toPath().resolve( "done" );
    worker = new ProcessBuilder( List.of( Supervisor.isWindows() ? System.getProperty( "java.home" ) + "\\bin\\java.exe"
      : System.getProperty( "java.home" ) + "/bin/java", "-Xmx64m", "-cp",
      System.getProperty( "surefire.test.class.path", System.getProperty( "java.class.path" ) ),
      FakeWorker.class.getName(), stop.toString(), done.toString(), Long.toString( workMs ), mode ) )
      .redirectErrorStream( true ).redirectOutput( tmp.newFile( "worker.log" ) ).start();
    long until = System.nanoTime() + TimeUnit.SECONDS.toNanos( 30 );
    while ( !Files.exists( done.resolveSibling( "started" ) ) && System.nanoTime() < until ) {
      Thread.sleep( 50 );
    }
    assertTrue( worker.isAlive() );
  }

  @Test
  public void withoutSigtermTheStopFileLetsTheWorkerFinishItsWork() throws Exception {
    start( 2_000, "answer" );

    long t0 = System.nanoTime();
    boolean byItself = Supervisor.endGracefully( worker.toHandle(), stop, false, 20_000 );
    long took = TimeUnit.NANOSECONDS.toMillis( System.nanoTime() - t0 );

    assertTrue( byItself );
    assertEquals( "finished", Files.readString( done ) );
    assertEquals( 0, worker.waitFor() );
    assertTrue( took + " ms", took >= 1_500 && took < 15_000 );
  }

  @Test
  public void aWorkerThatDoesNotAnswerIsForcedAfterTheWait() throws Exception {
    start( 0, "ignore" );

    long t0 = System.nanoTime();
    boolean byItself = Supervisor.endGracefully( worker.toHandle(), stop, false, 1_500 );
    long took = TimeUnit.NANOSECONDS.toMillis( System.nanoTime() - t0 );

    assertFalse( byItself );
    assertFalse( worker.isAlive() );
    assertFalse( Files.exists( done ) );
    assertTrue( took + " ms", took >= 1_400 && took < 12_000 );
  }

  @Test
  public void whereThereIsSigtermItIsSentToo() throws Exception {
    assumeFalse( "no SIGTERM on Windows", Supervisor.isWindows() );
    start( 0, "ignore" ); // ignores the file; SIGTERM ends it (the real worker then finishes its work first)

    assertTrue( Supervisor.endGracefully( worker.toHandle(), stop, true, 10_000 ) );
    assertEquals( 143, worker.waitFor() );
    assertTrue( "the file is written as well", Files.exists( stop ) );
  }
}
