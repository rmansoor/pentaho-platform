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

package org.pentaho.platform.repository2.unified.jcr.sejcr;

import com.google.common.base.Ticker;
import org.junit.After;
import org.junit.Test;
import org.pentaho.platform.api.engine.IConfiguration;
import org.pentaho.platform.api.engine.IPentahoObjectRegistration;
import org.pentaho.platform.api.engine.ISystemConfig;
import org.pentaho.platform.engine.core.system.PentahoSystem;

import javax.jcr.Repository;
import javax.jcr.Session;
import javax.jcr.SimpleCredentials;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Properties;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** CWBA-369: an evicted session is logged out, but never while somebody has it; the cache settings apply. */
public class GuavaCachePoolPentahoJcrSessionFactoryTest {

  private static final SimpleCredentials SUZY = new SimpleCredentials( "suzy", new char[ 0 ] );

  private static final SimpleCredentials PAT = new SimpleCredentials( "pat", new char[ 0 ] );

  private final AtomicLong now = new AtomicLong();

  private final List<Session> created = Collections.synchronizedList( new ArrayList<>() );

  private IPentahoObjectRegistration registration;

  @After
  public void after() {
    if ( registration != null ) {
      registration.remove();
    }
  }

  /** A session that, as Oak's, has no setAttribute; it is live until it is logged out. */
  private Session session() {
    Session s = mock( Session.class );
    AtomicBoolean live = new AtomicBoolean( true );
    when( s.isLive() ).thenAnswer( i -> live.get() );
    doAnswer( i -> {
      live.set( false );
      return null;
    } ).when( s ).logout();
    created.add( s );
    return s;
  }

  private GuavaCachePoolPentahoJcrSessionFactory pool() throws Exception {
    Repository repository = mock( Repository.class );
    when( repository.login( any(), any() ) ).thenAnswer( i -> session() );
    return new GuavaCachePoolPentahoJcrSessionFactory( repository, null, null, new Ticker() {
      @Override public long read() {
        return now.get();
      }
    } );
  }

  private void seconds( long s ) {
    now.addAndGet( TimeUnit.SECONDS.toNanos( s ) );
  }

  private void settings( String ttl, String size ) throws Exception {
    Properties p = new Properties();
    p.setProperty( "cache-ttl", ttl );
    p.setProperty( "cache-size", size );
    IConfiguration configuration = mock( IConfiguration.class );
    when( configuration.getProperties() ).thenReturn( p );
    ISystemConfig config = mock( ISystemConfig.class );
    when( config.getConfiguration( "repository" ) ).thenReturn( configuration );
    registration = PentahoSystem.registerObject( config, ISystemConfig.class );
  }

  @Test
  public void aThreadGetsItsSessionAgain() throws Exception {
    GuavaCachePoolPentahoJcrSessionFactory pool = pool();
    Session s = pool.getSession( SUZY );
    pool.releaseSession( s, true );
    assertSame( s, pool.getSession( SUZY ) );
  }

  @Test
  public void anExpiredSessionIsLoggedOut() throws Exception {
    GuavaCachePoolPentahoJcrSessionFactory pool = pool();
    Session s = pool.getSession( SUZY );
    pool.releaseSession( s, true );
    seconds( 301 );
    Session next = pool.getSession( SUZY );
    assertNotSame( s, next );
    assertFalse( s.isLive() );
    assertEquals( 1, pool.openSessions() );
  }

  @Test
  public void aSessionInUseIsLoggedOutOnlyAfterItsLastUser() throws Exception {
    GuavaCachePoolPentahoJcrSessionFactory pool = pool();
    Session s = pool.getSession( SUZY );
    assertSame( s, pool.getSession( SUZY ) );
    pool.cache().invalidateAll();
    seconds( 3600 );
    pool.releaseSession( s, true );
    seconds( 3600 );
    pool.getSession( PAT );
    assertTrue( "the outer call still has it", s.isLive() );
    pool.releaseSession( s, true );
    assertTrue( "files read with it may still load values", s.isLive() );
    seconds( 31 );
    pool.getSession( PAT );
    assertFalse( s.isLive() );
  }

  @Test
  public void aTransactionsSessionEndsWithItAndTheNextIsNew() throws Exception {
    GuavaCachePoolPentahoJcrSessionFactory pool = pool();
    Session s = pool.getSession( SUZY );
    pool.releaseSession( s, false );
    assertFalse( s.isLive() );
    assertEquals( 0, pool.openSessions() );
    assertNotSame( s, pool.getSession( SUZY ) );
  }

  @Test
  public void aTransactionInsideACallDoesNotEndTheCallsSession() throws Exception {
    GuavaCachePoolPentahoJcrSessionFactory pool = pool();
    Session outer = pool.getSession( SUZY );
    assertSame( outer, pool.getSession( SUZY ) );
    pool.releaseSession( outer, false );
    assertTrue( "the call around the transaction still has it", outer.isLive() );
    Session next = pool.getSession( SUZY );
    assertNotSame( outer, next );
    pool.releaseSession( outer, true );
    assertFalse( outer.isLive() );
  }

  @Test
  public void aSessionClosedElsewhereIsReplaced() throws Exception {
    GuavaCachePoolPentahoJcrSessionFactory pool = pool();
    Session s = pool.getSession( SUZY );
    pool.releaseSession( s, true );
    s.logout();
    Session next = pool.getSession( SUZY );
    assertNotSame( s, next );
    assertEquals( 1, pool.openSessions() );
  }

  @Test
  public void theSettingsApply() throws Exception {
    settings( "10", "1" );
    GuavaCachePoolPentahoJcrSessionFactory pool = pool();
    Session s = pool.getSession( SUZY );
    pool.releaseSession( s, true );
    seconds( 11 );
    assertNotSame( "cache-ttl", s, pool.getSession( SUZY ) );
    pool.getSession( PAT );
    assertEquals( "cache-size", 1, pool.cache().size() );
  }

  @Test
  public void withoutACacheEachSessionIsUsedOnce() throws Exception {
    settings( "300", "0" );
    GuavaCachePoolPentahoJcrSessionFactory pool = pool();
    Session s = pool.getSession( SUZY );
    assertTrue( s.isLive() );
    pool.releaseSession( s, true );
    assertFalse( s.isLive() );
    assertNotSame( s, pool.getSession( SUZY ) );
    assertEquals( "one login for each use", 2, created.size() );
  }

  @Test
  public void aWrongSettingMeansTheDefault() throws Exception {
    settings( "soon", "-5" );
    GuavaCachePoolPentahoJcrSessionFactory pool = pool();
    Session s = pool.getSession( SUZY );
    pool.releaseSession( s, true );
    seconds( 299 );
    assertSame( s, pool.getSession( SUZY ) );
  }

  /** Many threads on a cache of two: nobody's session may close under them, and none may stay open. */
  @Test
  public void evictionNeverClosesASessionInUseAndLeavesNoneOpen() throws Exception {
    settings( "300", "2" );
    GuavaCachePoolPentahoJcrSessionFactory pool = pool();
    ExecutorService threads = Executors.newFixedThreadPool( 8 );
    List<Future<?>> work = new ArrayList<>();
    for ( int t = 0; t < 8; t++ ) {
      work.add( threads.submit( () -> {
        for ( int i = 0; i < 300; i++ ) {
          Session s = pool.getSession( i % 2 == 0 ? SUZY : PAT );
          seconds( 5 );
          Thread.yield();
          assertTrue( "closed while in use", s.isLive() );
          pool.releaseSession( s, i % 7 != 0 );
        }
        return null;
      } ) );
    }
    for ( Future<?> f : work ) {
      f.get( 60, TimeUnit.SECONDS );
    }
    threads.shutdown();
    pool.cache().invalidateAll();
    seconds( 31 );
    pool.releaseSession( pool.getSession( SUZY ), false );
    assertEquals( 0, pool.openSessions() );
    assertEquals( "still live", 0, created.stream().filter( Session::isLive ).count() );
  }

  private static SimpleCredentials withRoles( String user, String roles ) {
    SimpleCredentials c = new SimpleCredentials( user, new char[ 0 ] );
    c.setAttribute( PentahoSessionCredentialsStrategy.ATTR_ROLES, roles );
    return c;
  }

  @Test
  public void aChangedUsersSessionsAreDroppedAndOthersKept() throws Exception {
    GuavaCachePoolPentahoJcrSessionFactory pool = pool();
    SimpleCredentials suzy = new SimpleCredentials( "suzy-/pentaho/acme", new char[ 0 ] );
    Session s = pool.getSession( suzy );
    pool.releaseSession( s, true );
    Session p = pool.getSession( PAT );
    pool.releaseSession( p, true );

    org.pentaho.platform.api.engine.security.userroledao.UserCaches.forget( "suzy" ); // her account changed, here or on another node

    Session next = pool.getSession( suzy );
    assertNotSame( "a new session, with the roles she has now", s, next );
    pool.releaseSession( next, true );
    seconds( 31 ); // files read with it may still load values a little later (LINGER_NANOS)
    pool.releaseSession( pool.getSession( PAT ), true );
    assertFalse( "then the old one is logged out", s.isLive() );
    assertSame( "pat's is kept", p, pool.getSession( PAT ) );
  }

  @Test
  public void aSessionOnLoanWhenItsUserChangesFinishesAndIsNotLentAgain() throws Exception {
    GuavaCachePoolPentahoJcrSessionFactory pool = pool();
    Session s = pool.getSession( SUZY );
    org.pentaho.platform.api.engine.security.userroledao.UserCaches.forget( "suzy" );
    assertTrue( "the request using it can finish", s.isLive() );
    pool.releaseSession( s, true );
    assertNotSame( s, pool.getSession( SUZY ) );
  }

  @Test
  public void forgettingEveryoneDropsEverySession() throws Exception {
    GuavaCachePoolPentahoJcrSessionFactory pool = pool();
    Session s = pool.getSession( SUZY );
    pool.releaseSession( s, true );
    Session p = pool.getSession( PAT );
    pool.releaseSession( p, true );

    org.pentaho.platform.api.engine.security.userroledao.UserCaches.forgetAll();

    assertNotSame( s, pool.getSession( SUZY ) );
    assertNotSame( p, pool.getSession( PAT ) );
  }

  @Test
  public void aRequestWithOtherRolesGetsASessionOfItsOwn() throws Exception {
    GuavaCachePoolPentahoJcrSessionFactory pool = pool();
    Session before = pool.getSession( withRoles( "suzy", "Authenticated\nFinance" ) );
    pool.releaseSession( before, true );
    assertSame( "same roles: the pooled session", before, pool.getSession( withRoles( "suzy", "Authenticated\nFinance" ) ) );
    pool.releaseSession( before, true );

    // her roles changed and the request signed in again: no event needed for the session to follow
    Session after = pool.getSession( withRoles( "suzy", "Authenticated" ) );
    assertNotSame( "a session opened with the roles the request has", before, after );
  }
}
