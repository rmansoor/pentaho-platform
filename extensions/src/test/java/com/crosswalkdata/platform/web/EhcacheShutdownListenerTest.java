/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.platform.web;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import net.sf.ehcache.Cache;
import net.sf.ehcache.CacheManager;
import net.sf.ehcache.Status;
import net.sf.ehcache.config.CacheConfiguration;
import net.sf.ehcache.config.Configuration;
import net.sf.ehcache.config.DiskStoreConfiguration;
import org.junit.After;
import org.junit.Test;

import java.io.File;
import java.nio.file.Files;

/** CWBA-1380: stopping the web application stops the cache managers and their disk-store threads. */
public class EhcacheShutdownListenerTest {

  private CacheManager first;
  private CacheManager second;

  @After
  public void tearDown() {
    for ( CacheManager m : new CacheManager[] { first, second } ) {
      if ( m != null && m.getStatus() == Status.STATUS_ALIVE ) {
        m.shutdown();
      }
    }
  }

  private static CacheManager managerWithDiskCache( String name, File dir ) {
    Configuration config = new Configuration().name( name )
      .diskStore( new DiskStoreConfiguration().path( dir.getPath() ) );
    CacheManager manager = new CacheManager( config );
    manager.addCache( new Cache( new CacheConfiguration( name + "-cache", 10 ).overflowToDisk( true ).eternal( false ) ) );
    return manager;
  }

  private static boolean hasThread( String suffix ) {
    return Thread.getAllStackTraces().keySet().stream().anyMatch( t -> t.isAlive() && t.getName().endsWith( suffix ) );
  }

  @Test
  public void everyCacheManagerIsShutDownAndItsDiskThreadEnds() throws Exception {
    File dir = Files.createTempDirectory( "ehcache-shutdown" ).toFile();
    first = managerWithDiskCache( "cwba1380a", dir );
    second = managerWithDiskCache( "cwba1380b", dir );
    assertTrue( hasThread( "cwba1380a-cache.data" ) );

    new EhcacheShutdownListener().contextDestroyed( null );

    assertEquals( Status.STATUS_SHUTDOWN, first.getStatus() );
    assertEquals( Status.STATUS_SHUTDOWN, second.getStatus() );
    for ( int i = 0; i < 50 && ( hasThread( "cwba1380a-cache.data" ) || hasThread( "cwba1380b-cache.data" ) ); i++ ) {
      Thread.sleep( 100 );
    }
    assertFalse( hasThread( "cwba1380a-cache.data" ) );
    assertFalse( hasThread( "cwba1380b-cache.data" ) );
  }

  @Test
  public void noCacheManagerIsNothingToDo() {
    new EhcacheShutdownListener().contextDestroyed( null );
  }
}
