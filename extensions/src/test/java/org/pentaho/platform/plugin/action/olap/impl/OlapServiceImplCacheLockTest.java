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
import org.pentaho.platform.plugin.services.importexport.legacy.MondrianCatalogRepositoryHelper;

import java.util.Collections;
import java.util.List;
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
 * CWBA-1072: filling an empty catalog cache from two requests at once must not deadlock. getCache was synchronized and
 * then took the cache lock, while initCache held the cache lock and then called the synchronized getHelper: one request
 * in each, and both waited for good (on a fresh server, New analysis hung). Now only one order is used: the cache lock,
 * then the object's monitor.
 */
public class OlapServiceImplCacheLockTest {

  private static final long TIMEOUT_SECONDS = 20;

  private final IPentahoSession session = new StandaloneSession( "admin" );
  private final MondrianCatalogRepositoryHelper helper = mock( MondrianCatalogRepositoryHelper.class );
  private OlapServiceImpl service;
  private ExecutorService threads;

  @Before
  public void setUp() {
    PentahoSessionHolder.setSession( new StandaloneSession( "system" ) );
    service = new OlapServiceImpl( mock( IUnifiedRepository.class ), mock( MondrianServer.class ) );
    service.setHelper( helper );
    service.resetCache( session );
    when( helper.getOlap4jServers() ).thenReturn( Collections.emptyList() );
    // daemon threads: if a deadlock comes back, the test fails on its timeout and the stuck threads don't hold up the JVM
    threads = Executors.newCachedThreadPool( r -> {
      Thread t = new Thread( r, "cwba-1072" );
      t.setDaemon( true );
      return t;
    } );
  }

  @After
  public void tearDown() {
    // nothing here takes the cache lock: after a deadlock it is held for good, and the test must still end
    threads.shutdownNow();
    PentahoSessionHolder.removeSession();
  }

  /**
   * The interleaving that deadlocked, forced: request B is filling the cache (it holds the cache's write lock) when
   * request A asks for the cache; then B needs the helper.
   */
  @Test
  public void aRequestAskingForTheCacheWhileAnotherFillsItDoesNotDeadlock() throws Exception {
    AtomicReference<Future<List<?>>> requestA = new AtomicReference<>();
    CountDownLatch aStarted = new CountDownLatch( 1 );
    when( helper.getHostedCatalogs() ).thenAnswer( call -> {
      // B, holding the write lock: A comes in now and has to wait for it
      requestA.set( threads.submit( () -> {
        aStarted.countDown();
        return service.getCache( session );
      } ) );
      assertTrue( aStarted.await( TIMEOUT_SECONDS, TimeUnit.SECONDS ) );
      waitUntilWaiting( "cwba-1072" );
      // then B needs the helper again, as initCache does for the olap4j servers
      service.getHelper();
      return Collections.emptyList();
    } );

    Future<?> requestB = threads.submit( () -> {
      service.initCache( session );
      return null;
    } );

    finishes( requestB, "the request filling the cache" );
    assertNotNull( requestA.get() );
    assertNotNull( finishes( requestA.get(), "the request asking for the cache" ) );
  }

  /** Two requests on a cold cache, many times over: each pair finishes. */
  @Test
  public void twoRequestsFillingAColdCacheAtOnceFinish() throws Exception {
    when( helper.getHostedCatalogs() ).thenReturn( Collections.emptyList() );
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
      go.countDown();
      finishes( one, "the first request (round " + round + ")" );
      finishes( two, "the second request (round " + round + ")" );
    }
  }

  private static <T> T finishes( Future<T> request, String what ) throws Exception {
    try {
      return request.get( TIMEOUT_SECONDS, TimeUnit.SECONDS );
    } catch ( TimeoutException e ) {
      fail( what + " did not finish within " + TIMEOUT_SECONDS + " s: the catalog cache deadlocked (CWBA-1072)" );
      return null;
    }
  }

  /** Waits until another thread of that name is parked or blocked (A waiting for the lock B holds). */
  private static void waitUntilWaiting( String name ) throws InterruptedException {
    long end = System.nanoTime() + TimeUnit.SECONDS.toNanos( TIMEOUT_SECONDS );
    while ( System.nanoTime() < end ) {
      for ( Thread t : Thread.getAllStackTraces().keySet() ) {
        if ( t != Thread.currentThread() && name.equals( t.getName() )
          && ( t.getState() == Thread.State.WAITING || t.getState() == Thread.State.BLOCKED
            || t.getState() == Thread.State.TIMED_WAITING ) ) {
          return;
        }
      }
      Thread.sleep( 10 );
    }
  }
}
