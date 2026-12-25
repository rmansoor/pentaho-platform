/* Copyright (c) 2026 CrossWalk Data. All rights reserved. */

package org.pentaho.platform.repository2.unified.jcr.sejcr;

import org.junit.Before;
import org.junit.Test;
import org.pentaho.platform.repository2.unified.jcr.sejcr.SessionFakes.FakeSession;
import org.pentaho.platform.repository2.unified.jcr.sejcr.SessionFakes.TestTicker;

import javax.jcr.Credentials;
import javax.jcr.RepositoryException;
import javax.jcr.Session;
import javax.jcr.SimpleCredentials;
import java.lang.reflect.Proxy;
import java.util.HashMap;
import java.util.Map;
import java.util.Queue;
import java.util.Random;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.mockito.Mockito.mock;

public class GuavaCachePoolPentahoJcrSessionFactoryTest {

  private static final Credentials JOE = new SimpleCredentials( "joe", new char[ 0 ] );
  private static final Credentials SUZY = new SimpleCredentials( "suzy", new char[ 0 ] );

  private SessionFakes fakes;
  private TestTicker clock;

  @Before public void before() {
    fakes = new SessionFakes();
    clock = new TestTicker();
  }

  private GuavaCachePoolPentahoJcrSessionFactory pool( String size, String ttl ) {
    Map<String, String> settings = new HashMap<>();
    settings.put( "cache-size", size );
    settings.put( "cache-ttl", ttl );
    return new GuavaCachePoolPentahoJcrSessionFactory( fakes.repository, null, null, clock, settings::get );
  }

  private GuavaCachePoolPentahoJcrSessionFactory pool() {
    return pool( null, null );
  }

  /** A session as the transaction code sees it: through the proxy of the credentials session factory. */
  private Session asTransactionSession( Session loan, boolean readOnly ) {
    CredentialsStrategySessionFactory csf =
      new CredentialsStrategySessionFactory( fakes.repository, mock( CredentialsStrategy.class ) );
    Session proxy = csf.createSessionProxy( loan );
    ( (CredentialsStrategySessionFactory.LogoutSuppressingInvocationHandler) Proxy.getInvocationHandler( proxy ) )
      .setLogoutDelegate( () -> !readOnly );
    return proxy;
  }

  // B1, test 1
  @Test public void aThreadGetsItsSessionAgainOnASecondCall() throws RepositoryException {
    GuavaCachePoolPentahoJcrSessionFactory pool = pool();
    Session first = pool.getSession( JOE );
    first.logout();
    Session second = pool.getSession( JOE );

    assertNotSame( "each hand-out is its own loan", first, second );
    assertSame( fakes.fakeOf( first ), fakes.fakeOf( second ) );
    assertEquals( 1, fakes.created.size() );
    assertEquals( 0, fakes.fakeOf( first ).logouts.get() );
  }

  // B1: per user
  @Test public void eachUserGetsItsOwnSession() throws RepositoryException {
    GuavaCachePoolPentahoJcrSessionFactory pool = pool();
    Session joe = pool.getSession( JOE );
    Session suzy = pool.getSession( SUZY );
    assertNotSame( fakes.fakeOf( joe ), fakes.fakeOf( suzy ) );
  }

  // B1: per thread
  @Test public void eachThreadGetsItsOwnSession() throws Exception {
    GuavaCachePoolPentahoJcrSessionFactory pool = pool();
    Session mine = pool.getSession( JOE );
    Session[] theirs = new Session[ 1 ];
    Thread t = new Thread( () -> {
      try {
        theirs[ 0 ] = pool.getSession( JOE );
      } catch ( RepositoryException e ) {
        throw new IllegalStateException( e );
      }
    } );
    t.start();
    t.join();
    assertNotSame( fakes.fakeOf( mine ), fakes.fakeOf( theirs[ 0 ] ) );
  }

  // B2: giving back twice has no further effect
  @Test public void givingBackTwiceCountsOnce() throws RepositoryException {
    GuavaCachePoolPentahoJcrSessionFactory pool = pool( "1", null );
    Session a = pool.getSession( JOE );
    Session b = pool.getSession( JOE );
    pool.getSession( SUZY ); // evicts joe's session
    clock.advanceSeconds( 31 );
    a.logout();
    a.logout();
    pool.clear();
    assertTrue( "the second loan is still out", fakes.fakeOf( b ).live.get() );
    b.logout();
    clock.advanceSeconds( 31 );
    pool.clear();
    assertEquals( 1, fakes.fakeOf( b ).logouts.get() );
  }

  // B4, test 2
  @Test public void anExpiredSessionIsLoggedOut() throws RepositoryException {
    GuavaCachePoolPentahoJcrSessionFactory pool = pool();
    Session joe = pool.getSession( JOE );
    FakeSession fake = fakes.fakeOf( joe );
    joe.logout();

    clock.advanceSeconds( 299 );
    pool.getSession( SUZY );
    assertEquals( 0, fake.logouts.get() );

    clock.advanceSeconds( 2 );
    pool.getSession( SUZY );
    assertEquals( 1, fake.logouts.get() );
  }

  // B4, test 3
  @Test public void aSessionInUseIsLoggedOutOnlyAfterItsLastUserGivesItBack() throws RepositoryException {
    GuavaCachePoolPentahoJcrSessionFactory pool = pool();
    Session first = pool.getSession( JOE );
    Session second = pool.getSession( JOE );
    FakeSession fake = fakes.fakeOf( first );

    clock.advanceSeconds( 301 );
    pool.getSession( SUZY ); // the entry expires
    assertEquals( 0, fake.logouts.get() );

    first.logout();
    assertEquals( "one loan is still out", 0, fake.logouts.get() );
    assertTrue( second.isLive() );

    second.logout();
    assertEquals( 1, fake.logouts.get() );
  }

  // B4, B5
  @Test public void aSessionEvictedForSizeStaysOpenForThirtySecondsAfterItsLastUse() throws RepositoryException {
    GuavaCachePoolPentahoJcrSessionFactory pool = pool( "1", null );
    Session joe = pool.getSession( JOE );
    FakeSession fake = fakes.fakeOf( joe );
    joe.logout();

    pool.getSession( SUZY ); // evicts joe's session
    assertEquals( 0, fake.logouts.get() );
    clock.advanceSeconds( 29 );
    pool.getSession( SUZY );
    assertEquals( 0, fake.logouts.get() );
    clock.advanceSeconds( 1 );
    pool.getSession( SUZY );
    assertEquals( 1, fake.logouts.get() );
  }

  // B5: a loan still out blocks the logout even after 30 seconds
  @Test public void anEvictedSessionIsNotLoggedOutWhileALoanIsOut() throws RepositoryException {
    GuavaCachePoolPentahoJcrSessionFactory pool = pool( "1", null );
    Session joe = pool.getSession( JOE );
    FakeSession fake = fakes.fakeOf( joe );

    pool.getSession( SUZY );
    clock.advanceSeconds( 120 );
    pool.getSession( SUZY );
    assertEquals( 0, fake.logouts.get() );

    joe.logout();
    assertEquals( "the grace period counts from the last use", 0, fake.logouts.get() );
    clock.advanceSeconds( 30 );
    pool.getSession( SUZY );
    assertEquals( 1, fake.logouts.get() );
  }

  // B7, test 4
  @Test public void aTransactionsSessionEndsWithTheTransaction() throws RepositoryException {
    GuavaCachePoolPentahoJcrSessionFactory pool = pool();
    Session tx = asTransactionSession( pool.getSession( JOE ), false );
    FakeSession fake = fakes.fakeOf( tx );
    tx.getWorkspace();
    assertEquals( 0, fake.logouts.get() );

    tx.logout();
    assertEquals( 1, fake.logouts.get() );

    Session next = pool.getSession( JOE );
    assertNotSame( fake, fakes.fakeOf( next ) );
    assertTrue( next.isLive() );
  }

  // B8, test 5
  @Test public void aTransactionInsideACallDoesNotEndTheCallsSession() throws RepositoryException {
    GuavaCachePoolPentahoJcrSessionFactory pool = pool();
    Session call = pool.getSession( JOE );
    FakeSession fake = fakes.fakeOf( call );

    Session tx = asTransactionSession( pool.getSession( JOE ), false );
    assertSame( fake, fakes.fakeOf( tx ) );
    tx.logout();

    assertEquals( 0, fake.logouts.get() );
    assertTrue( call.isLive() );
    call.getWorkspace();

    Session after = pool.getSession( JOE );
    assertNotSame( "B7: the transaction's session left the pool", fake, fakes.fakeOf( after ) );

    call.logout();
    assertEquals( 1, fake.logouts.get() );
    assertTrue( after.isLive() );
  }

  // B9
  @Test public void aReadOnlyTransactionsSessionGoesBackToNormalPoolUse() throws RepositoryException {
    GuavaCachePoolPentahoJcrSessionFactory pool = pool();
    Session tx = asTransactionSession( pool.getSession( JOE ), true );
    FakeSession fake = fakes.fakeOf( tx );
    tx.logout();

    assertEquals( 0, fake.logouts.get() );
    Session next = pool.getSession( JOE );
    assertSame( fake, fakes.fakeOf( next ) );
    assertTrue( next.isLive() );
  }

  // B6, test 6
  @Test public void aSessionClosedElsewhereIsReplaced() throws RepositoryException {
    GuavaCachePoolPentahoJcrSessionFactory pool = pool();
    Session joe = pool.getSession( JOE );
    FakeSession dead = fakes.fakeOf( joe );
    joe.logout();
    dead.live.set( false ); // for example, the repository shut it down

    Session next = pool.getSession( JOE );
    assertNotSame( dead, fakes.fakeOf( next ) );
    assertTrue( next.isLive() );
    assertEquals( "the dead session is dropped without a logout", 0, dead.logouts.get() );
  }

  // B11, test 7
  @Test public void theSettingsApply() throws RepositoryException {
    GuavaCachePoolPentahoJcrSessionFactory pool = pool( "1", "300" );
    assertEquals( 1, pool.getCacheSize() );
    Session joe = pool.getSession( JOE );
    FakeSession joes = fakes.fakeOf( joe );
    joe.logout();

    pool.getSession( SUZY );
    clock.advanceSeconds( 31 );
    pool.clear();
    assertEquals( "the first user's session was evicted", 1, joes.logouts.get() );

    Session again = pool.getSession( JOE );
    assertNotSame( joes, fakes.fakeOf( again ) );
  }

  @Test public void theTtlSettingApplies() throws RepositoryException {
    GuavaCachePoolPentahoJcrSessionFactory pool = pool( null, "10" );
    Session joe = pool.getSession( JOE );
    FakeSession fake = fakes.fakeOf( joe );
    joe.logout();
    clock.advanceSeconds( 11 );
    pool.getSession( SUZY );
    assertEquals( 1, fake.logouts.get() );
  }

  // B11, test 8
  @Test public void withoutACacheEachSessionIsUsedOnceAndLoggedOutOnGiveBack() throws RepositoryException {
    for ( GuavaCachePoolPentahoJcrSessionFactory pool : new GuavaCachePoolPentahoJcrSessionFactory[] {
      pool( "0", null ), pool( null, "0" ) } ) {
      Session first = pool.getSession( JOE );
      Session second = pool.getSession( JOE );
      assertNotSame( fakes.fakeOf( first ), fakes.fakeOf( second ) );

      FakeSession firstFake = fakes.fakeOf( first );
      first.logout();
      assertEquals( 1, firstFake.logouts.get() );
      assertTrue( second.isLive() );
      second.logout();
      assertFalse( second.isLive() );
      first.logout();
      assertEquals( "giving back twice has no further effect", 1, firstFake.logouts.get() );
    }
  }

  // B12
  @Test public void theNoCacheFactoryLogsOutOnGiveBack() throws RepositoryException {
    NoCachePentahoJcrSessionFactory factory = new NoCachePentahoJcrSessionFactory( fakes.repository, null, clock );
    Session a = factory.getSession( JOE );
    Session b = factory.getSession( JOE );
    assertNotSame( fakes.fakeOf( a ), fakes.fakeOf( b ) );
    assertTrue( a.isLive() );
    FakeSession fake = fakes.fakeOf( a );
    a.logout();
    a.logout();
    assertEquals( 1, fake.logouts.get() );
    assertTrue( b.isLive() );
  }

  // B11, test 9
  @Test public void aWrongSettingMeansTheDefault() {
    for ( String wrong : new String[] { "abc", "-1", "", " ", "1.5", "99999999999", null } ) {
      GuavaCachePoolPentahoJcrSessionFactory pool = pool( wrong, wrong );
      assertEquals( "size " + wrong, 100, pool.getCacheSize() );
      assertEquals( "ttl " + wrong, 300, pool.getCacheDuration() );
    }
    GuavaCachePoolPentahoJcrSessionFactory pool = pool( " 7 ", "20" );
    assertEquals( 7, pool.getCacheSize() );
    assertEquals( 20, pool.getCacheDuration() );
  }

  // B11: settings are read before the cache is built
  @Test public void theSettingsAreReadOnceBeforeTheCacheIsBuilt() throws RepositoryException {
    Queue<String> order = new ConcurrentLinkedQueue<>();
    new GuavaCachePoolPentahoJcrSessionFactory( fakes.repository, null, null, clock, name -> {
      order.add( name );
      return "2";
    } );
    assertEquals( 2, order.size() );
  }

  // B11 with the default system settings source
  @Test public void withoutSystemConfigurationTheDefaultsApply() {
    GuavaCachePoolPentahoJcrSessionFactory pool =
      new GuavaCachePoolPentahoJcrSessionFactory( mock( javax.jcr.Repository.class ), null );
    assertEquals( 100, pool.getCacheSize() );
    assertEquals( 300, pool.getCacheDuration() );
  }

  // test 10
  @Test public void manyThreadsNeverSeeAClosedSessionAndLeaveNoneOpen() throws Exception {
    GuavaCachePoolPentahoJcrSessionFactory pool = pool( "2", null );
    Credentials[] users = new Credentials[ 4 ];
    for ( int i = 0; i < users.length; i++ ) {
      users[ i ] = new SimpleCredentials( "user" + i, new char[ 0 ] );
    }
    int threads = 12;
    ExecutorService executor = Executors.newFixedThreadPool( threads );
    CountDownLatch start = new CountDownLatch( 1 );
    Queue<Throwable> failures = new ConcurrentLinkedQueue<>();
    for ( int t = 0; t < threads; t++ ) {
      final long seed = t;
      executor.submit( () -> {
        Random random = new Random( seed );
        try {
          start.await();
          for ( int i = 0; i < 400; i++ ) {
            Credentials user = users[ random.nextInt( users.length ) ];
            if ( random.nextInt( 5 ) == 0 ) {
              clock.advanceSeconds( random.nextInt( 20 ) );
            }
            switch ( random.nextInt( 3 ) ) {
              case 0:
                call( pool, user, random, false );
                break;
              case 1:
                transaction( pool, user, random, random.nextBoolean(), random.nextBoolean() );
                break;
              default:
                // a call that holds its session while another one starts, as a template call would
                Session outer = pool.getSession( user );
                try {
                  check( outer );
                  call( pool, user, random, true );
                  transaction( pool, user, random, false, true );
                  check( outer );
                } finally {
                  outer.logout();
                }
                break;
            }
          }
        } catch ( Throwable e ) {
          failures.add( e );
        }
      } );
    }
    start.countDown();
    executor.shutdown();
    assertTrue( "threads finished", executor.awaitTermination( 60, TimeUnit.SECONDS ) );
    for ( Throwable failure : failures ) {
      throw new AssertionError( "a call saw a closed session or failed", failure );
    }

    clock.advanceSeconds( 31 );
    pool.clear();
    for ( FakeSession fake : fakes.created ) {
      assertFalse( "session still open", fake.live.get() );
      assertEquals( "logged out exactly once", 1, fake.logouts.get() );
    }
  }

  private static void check( Session session ) throws RepositoryException {
    if ( !session.isLive() ) {
      throw new IllegalStateException( "session is closed" );
    }
    session.refresh( false );
  }

  private void call( GuavaCachePoolPentahoJcrSessionFactory pool, Credentials user, Random random, boolean nested )
    throws RepositoryException {
    Session session = pool.getSession( user );
    try {
      check( session );
      if ( !nested && random.nextBoolean() ) {
        Thread.yield();
      }
      check( session );
    } finally {
      session.logout();
    }
  }

  private void transaction( GuavaCachePoolPentahoJcrSessionFactory pool, Credentials user, Random random,
                            boolean readOnly, boolean useTemplateCallInside ) throws RepositoryException {
    Session tx = asTransactionSession( pool.getSession( user ), readOnly );
    try {
      check( tx );
      if ( useTemplateCallInside ) {
        call( pool, user, random, true );
      }
      check( tx );
    } finally {
      tx.logout();
    }
  }
}
