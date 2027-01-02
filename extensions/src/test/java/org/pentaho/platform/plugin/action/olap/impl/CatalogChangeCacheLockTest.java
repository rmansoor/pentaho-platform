/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package org.pentaho.platform.plugin.action.olap.impl;

import mondrian.olap.MondrianServer;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.pentaho.platform.api.engine.IPentahoSession;
import org.pentaho.platform.api.repository2.unified.IUnifiedRepository;
import org.pentaho.platform.engine.core.system.PentahoSessionHolder;
import org.pentaho.platform.engine.core.system.StandaloneSession;
import org.pentaho.platform.plugin.action.mondrian.catalog.MondrianCatalogHelper;
import org.pentaho.platform.plugin.action.olap.IOlapService;
import org.pentaho.platform.plugin.services.importexport.legacy.MondrianCatalogRepositoryHelper;

import java.util.Collections;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * CWBA-1076 with CWBA-1072's lock order: a model added or removed through the Mondrian catalog service clears the OLAP
 * service's catalog list while it holds the catalog service's monitor, so it takes the monitor, then the cache lock.
 * First loads of the list take the cache lock and never the catalog service's monitor. A change at the same time as two
 * first loads must finish; a deadlock fails on the timeout instead of hanging.
 */
public class CatalogChangeCacheLockTest {

  private static final long TIMEOUT_SECONDS = 20;
  private static final String THREADS = "cwba-1076";

  private final IPentahoSession session = new StandaloneSession( "admin" );
  private final MondrianCatalogRepositoryHelper repositoryHelper = mock( MondrianCatalogRepositoryHelper.class );
  private OlapServiceImpl service;
  private CatalogService catalogs;
  private ExecutorService threads;

  /**
   * The Mondrian catalog service. addCatalog, importSchema and removeCatalog are synchronized and clear the list last:
   * change() does the same under the same monitor, without the repository work before it.
   */
  static class CatalogService extends MondrianCatalogHelper {
    private final OlapServiceImpl service;

    CatalogService( OlapServiceImpl service ) {
      super( false );
      this.service = service;
    }

    // helix-10.1: the catalog service looks the OLAP service up rather than being given it
    @Override
    protected IOlapService getOlapService( IPentahoSession session ) {
      return service;
    }

    synchronized void change( IPentahoSession session ) {
      forgetOlapCatalogList( session );
    }
  }

  @Before
  public void setUp() {
    PentahoSessionHolder.setSession( new StandaloneSession( "system" ) );
    service = new OlapServiceImpl( mock( IUnifiedRepository.class ), mock( MondrianServer.class ) );
    service.setHelper( repositoryHelper );
    service.resetCache( session );
    when( repositoryHelper.getOlap4jServers() ).thenReturn( Collections.emptyList() );
    catalogs = new CatalogService( service );
    // daemon threads: after a deadlock the test fails on its timeout and the stuck threads don't hold up the JVM
    threads = Executors.newCachedThreadPool( r -> {
      Thread t = new Thread( r, THREADS );
      t.setDaemon( true );
      return t;
    } );
  }

  @After
  public void tearDown() {
    // nothing here takes the cache lock or the monitor: after a deadlock they are held for good
    threads.shutdownNow();
    PentahoSessionHolder.removeSession();
  }

  /**
   * Forced: a first load is filling the list (it holds the cache's write lock) when a model change comes in, takes the
   * catalog service's monitor and waits for the lock; a second first load asks for the list meanwhile. All finish.
   */
  @Test
  public void aModelChangeDuringTwoFirstLoadsDoesNotDeadlock() throws Exception {
    AtomicReference<Future<?>> change = new AtomicReference<>();
    AtomicReference<Future<?>> secondLoad = new AtomicReference<>();
    CountDownLatch changeStarted = new CountDownLatch( 1 );
    when( repositoryHelper.getHostedCatalogs() ).thenAnswer( call -> {
      if ( change.get() == null ) {
        // the first load, holding the write lock: the change and the second load come in now and wait
        change.set( threads.submit( () -> {
          changeStarted.countDown();
          catalogs.change( session );
          return null;
        } ) );
        assertTrue( changeStarted.await( TIMEOUT_SECONDS, TimeUnit.SECONDS ) );
        waitUntilWaiting();
        secondLoad.set( threads.submit( () -> {
          service.initCache( session );
          return service.getCache( session );
        } ) );
        // then the fill goes on, as initCache does for the olap4j servers
        service.getHelper();
      }
      return Collections.emptyList();
    } );

    Future<?> firstLoad = threads.submit( () -> {
      service.initCache( session );
      return service.getCache( session );
    } );

    finishes( firstLoad, "the first load of the list" );
    assertNotNull( change.get() );
    finishes( change.get(), "the model change" );
    assertNotNull( secondLoad.get() );
    finishes( secondLoad.get(), "the second load of the list" );
  }

  /** A model change and two first loads at once, many times over: each finishes. */
  @Test
  public void modelChangesAndFirstLoadsAtOnceFinish() throws Exception {
    when( repositoryHelper.getHostedCatalogs() ).thenReturn( Collections.emptyList() );
    for ( int round = 0; round < 200; round++ ) {
      service.resetCache( session );
      CountDownLatch go = new CountDownLatch( 1 );
      Future<?> one = threads.submit( () -> {
        go.await();
        service.initCache( session );
        return service.getCache( session );
      } );
      Future<?> two = threads.submit( () -> {
        go.await();
        service.getCache( session );
        service.initCache( session );
        return null;
      } );
      Future<?> change = threads.submit( () -> {
        go.await();
        catalogs.change( session );
        return null;
      } );
      go.countDown();
      finishes( one, "the first load (round " + round + ")" );
      finishes( two, "the second load (round " + round + ")" );
      finishes( change, "the model change (round " + round + ")" );
    }
  }

  private static void finishes( Future<?> work, String what ) throws Exception {
    try {
      work.get( TIMEOUT_SECONDS, TimeUnit.SECONDS );
    } catch ( TimeoutException e ) {
      fail( what + " did not finish within " + TIMEOUT_SECONDS + " s: the catalog service and the OLAP catalog list "
        + "deadlocked (CWBA-1076, CWBA-1072)" );
    }
  }

  /** Waits until another of the test's threads is parked or blocked (the change waiting for the lock). */
  private static void waitUntilWaiting() throws InterruptedException {
    long end = System.nanoTime() + TimeUnit.SECONDS.toNanos( TIMEOUT_SECONDS );
    while ( System.nanoTime() < end ) {
      for ( Thread t : Thread.getAllStackTraces().keySet() ) {
        if ( t != Thread.currentThread() && THREADS.equals( t.getName() )
          && ( t.getState() == Thread.State.WAITING || t.getState() == Thread.State.BLOCKED
            || t.getState() == Thread.State.TIMED_WAITING ) ) {
          return;
        }
      }
      Thread.sleep( 10 );
    }
  }
}
