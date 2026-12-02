/*! ******************************************************************************
 *
 * Pentaho
 *
 * Copyright (C) 2024 - 2026 by Pentaho Canada Inc. : http://www.pentaho.com
 *
 * Use of this software is governed by the Business Source License included
 * in the LICENSE.TXT file.
 *
 * Change Date: 2030-06-15
 ******************************************************************************/

package org.pentaho.platform.repository2.unified.jcr.backend.oak;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.nio.file.Files;
import java.util.Random;
import java.util.UUID;

import javax.jcr.Session;

import org.apache.commons.io.FileUtils;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.Test;
import org.springframework.core.io.FileSystemResource;

/** CWBA-123: garbage collection on both stores, and its schedule. */
@SuppressWarnings( "nls" )
public class GarbageCollectionTest {

  private static void addBinary( Session s, String name, int size ) throws Exception {
    byte[] data = new byte[ size ];
    new Random( 7 ).nextBytes( data );
    s.getRootNode().addNode( name, "nt:unstructured" ).setProperty( "data",
      s.getValueFactory().createBinary( new ByteArrayInputStream( data ) ) );
    s.save();
  }

  private static long blobRows( JdbcDataSource ds ) throws Exception {
    try ( java.sql.Connection c = ds.getConnection();
          java.sql.ResultSet r = c.createStatement().executeQuery( "SELECT COUNT(*) FROM oak_DATASTORE_DATA" ) ) {
      r.next();
      return r.getLong( 1 );
    }
  }

  @Test
  public void theDocumentStoreReclaimsRemovedBinaries() throws Exception {
    JdbcDataSource ds = new JdbcDataSource();
    ds.setURL( "jdbc:h2:mem:oak-gc-" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1" );
    OakRepositoryBackend backend = new OakRepositoryBackend();
    backend.setDataSource( ds );
    backend.setTablePrefix( "oak_" );
    backend.start();
    try {
      Session s = backend.loginAsSystem();
      addBinary( s, "kept", 64 * 1024 );
      addBinary( s, "big", 2 * 1024 * 1024 );
      long withBinary = blobRows( ds );
      s.getNode( "/big" ).remove();
      s.save();
      s.logout();
      // Oak's RDB store keeps modification times in 5-second steps: wait past one, then keep 1 second of history
      Thread.sleep( 7_000 );
      String done = backend.collectGarbage( 1 );
      System.out.println( "GC-TEST document: " + done + "; blob rows " + withBinary + " -> " + blobRows( ds ) );
      assertTrue( "blob GC reclaimed the removed binary", blobRows( ds ) < withBinary );
      // the repository still works
      s = backend.loginAsSystem();
      addBinary( s, "after", 1024 );
      s.logout();
    } finally {
      backend.stop();
    }
  }

  @Test
  public void theSegmentStoreCompactsAwayRemovedContent() throws Exception {
    File dir = Files.createTempDirectory( "oak-gc-segment" ).toFile();
    OakRepositoryBackend backend = new OakRepositoryBackend();
    backend.setStore( "segment" );
    backend.setSegmentDirectory( new FileSystemResource( dir ) );
    // small tar files, so the removed binary is not in the file being written (Oak cleans only finished ones)
    backend.segmentMaxFileSizeMb = 1;
    backend.start();
    long before;
    try {
      Session s = backend.loginAsSystem();
      addBinary( s, "big", 5 * 1024 * 1024 );
      s.getNode( "/big" ).remove();
      s.save();
      s.logout();
      before = FileUtils.sizeOfDirectory( dir );
      // Oak keeps two generations of segments: removed content goes from the second compaction on
      for ( int i = 0; i < 3; i++ ) {
        System.out.println( "GC-TEST segment run " + i + ": " + backend.collectGarbage( 1 ) );
      }
      s = backend.loginAsSystem();
      assertFalse( s.nodeExists( "/big" ) );
      addBinary( s, "after", 1024 );
      s.logout();
    } finally {
      // reclaimed tar files are deleted in the background or when the store closes
      backend.stop();
    }
    long after = FileUtils.sizeOfDirectory( dir );
    System.out.println( "GC-TEST segment directory: " + before + " -> " + after );
    FileUtils.deleteDirectory( dir );
    assertTrue( "compaction reclaimed the removed binary", after < before );
  }

  private static boolean gcThreadRunning() {
    return Thread.getAllStackTraces().keySet().stream().anyMatch( t -> "oak-repository-gc".equals( t.getName() ) );
  }

  @Test
  public void theScheduleRunsByDefaultAndCanBeTurnedOff() throws Exception {
    for ( String interval : new String[] { "${repository.oak.gc.intervalHours:24}", "0" } ) {
      File dir = Files.createTempDirectory( "oak-gc-schedule" ).toFile();
      OakRepositoryBackend backend = new OakRepositoryBackend();
      backend.setStore( "segment" );
      backend.setSegmentDirectory( new FileSystemResource( dir ) );
      backend.setGcIntervalHours( interval );
      backend.start();
      try {
        // the executor starts its thread for the first scheduled run's wait
        Thread.sleep( 200 );
        if ( "0".equals( interval ) ) {
          assertFalse( "no schedule", gcThreadRunning() );
        } else {
          assertTrue( "scheduled (an unresolved setting keeps the default)", gcThreadRunning() );
        }
      } finally {
        backend.stop();
        FileUtils.deleteDirectory( dir );
      }
      Thread.sleep( 200 );
      assertFalse( "stopped with the repository", gcThreadRunning() );
    }
  }

  /** CWBA-123: with failTraversingQueries, a query no index serves fails instead of walking the repository. */
  @Test
  public void unindexedQueriesCanBeMadeToFail() throws Exception {
    for ( String fail : new String[] { "true", "false" } ) {
      File dir = Files.createTempDirectory( "oak-traversal" ).toFile();
      OakRepositoryBackend backend = new OakRepositoryBackend();
      backend.setStore( "segment" );
      backend.setSegmentDirectory( new FileSystemResource( dir ) );
      backend.setFailTraversingQueries( fail );
      backend.start();
      try {
        Session s = backend.loginAsSystem();
        javax.jcr.query.Query q = s.getWorkspace().getQueryManager().createQuery(
          "SELECT * FROM [nt:base] WHERE [someUnindexedProperty] = 'x'", javax.jcr.query.Query.JCR_SQL2 );
        try {
          q.execute().getNodes().hasNext();
          assertFalse( "the traversing query must fail", "true".equals( fail ) );
        } catch ( RuntimeException | javax.jcr.RepositoryException e ) {
          assertTrue( "only fails when asked to: " + e, "true".equals( fail ) );
        }
        s.logout();
      } finally {
        backend.stop();
        FileUtils.deleteDirectory( dir );
      }
    }
  }

  /** Review of #19: GC is on by default on a single server, off by default on a cluster node, explicit wins. */
  @Test
  public void theDefaultScheduleDependsOnClustering() {
    OakRepositoryBackend single = new OakRepositoryBackend();
    single.setGcIntervalHours( "" );
    org.junit.Assert.assertEquals( 24, single.effectiveGcIntervalHours() );

    OakRepositoryBackend node = new OakRepositoryBackend();
    node.setClusterId( 2 );
    node.setGcIntervalHours( "${repository.oak.gc.intervalHours}" );
    org.junit.Assert.assertEquals( "off on a cluster node unless configured", 0, node.effectiveGcIntervalHours() );
    node.setGcIntervalHours( "12" );
    org.junit.Assert.assertEquals( "the one node it is configured on", 12, node.effectiveGcIntervalHours() );

    single.setGcIntervalHours( "0" );
    org.junit.Assert.assertEquals( 0, single.effectiveGcIntervalHours() );
  }

  /** Review of #19: the first run comes about an hour after start, not a whole interval. */
  @Test
  public void theFirstRunIsAboutAnHourAfterStart() {
    long delay = new OakRepositoryBackend().gcInitialDelayMinutes;
    assertTrue( "60 to 90 minutes: " + delay, delay >= 60 && delay <= 90 );
  }

  /** Review of #19: the daily scheduled run compacts the tail of the segment store and still reclaims space. */
  @Test
  public void tailCompactionWorksOnTheSegmentStore() throws Exception {
    File dir = Files.createTempDirectory( "oak-gc-tail" ).toFile();
    OakRepositoryBackend backend = new OakRepositoryBackend();
    backend.setStore( "segment" );
    backend.setSegmentDirectory( new FileSystemResource( dir ) );
    backend.setGcIntervalHours( "0" );
    backend.segmentMaxFileSizeMb = 1;
    backend.start();
    try {
      Session s = backend.loginAsSystem();
      addBinary( s, "kept", 64 * 1024 );
      s.logout();
      backend.collectGarbage( 1, true );
      s = backend.loginAsSystem();
      addBinary( s, "big", 3 * 1024 * 1024 );
      s.getNode( "/big" ).remove();
      s.save();
      s.logout();
      String done = backend.collectGarbage( 1, false );
      assertTrue( done, done.startsWith( "segment store tail compacted" ) );
      s = backend.loginAsSystem();
      assertTrue( s.nodeExists( "/kept" ) );
      assertFalse( s.nodeExists( "/big" ) );
      s.logout();
    } finally {
      backend.stop();
      FileUtils.deleteDirectory( dir );
    }
  }
}
