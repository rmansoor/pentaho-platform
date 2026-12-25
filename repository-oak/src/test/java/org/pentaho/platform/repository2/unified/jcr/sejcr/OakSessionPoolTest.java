/* Copyright (c) 2026 CrossWalk Data. All rights reserved. */


package org.pentaho.platform.repository2.unified.jcr.sejcr;

import com.google.common.base.Ticker;
import org.apache.jackrabbit.oak.jcr.Jcr;
import org.junit.Before;
import org.junit.Test;
import org.pentaho.platform.repository2.unified.jcr.backend.oak.transaction.OakTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import javax.jcr.Node;
import javax.jcr.Repository;
import javax.jcr.Session;
import javax.jcr.SimpleCredentials;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertTrue;

/** CWBA-369: the session pool on Oak, with the template and transaction manager the server uses. */
public class OakSessionPoolTest {

  private final AtomicLong now = new AtomicLong();

  private GuavaCachePoolPentahoJcrSessionFactory pool;

  private PentahoJcrTemplate template;

  private TransactionTemplate transaction;

  @Before
  public void before() throws Exception {
    Repository repository = counting( new Jcr().createRepository() );
    pool = new GuavaCachePoolPentahoJcrSessionFactory( repository, null, null, new Ticker() {
      @Override public long read() {
        return now.get();
      }
    }, name -> null );
    CredentialsStrategySessionFactory sessions = new CredentialsStrategySessionFactory( repository,
      () -> new SimpleCredentials( "admin", "admin".toCharArray() ) );
    sessions.setSessionFactory( pool );
    sessions.afterPropertiesSet();
    template = new PentahoJcrTemplate();
    template.setSessionFactory( sessions );
    template.setAllowCreate( true );
    transaction = new TransactionTemplate( new OakTransactionManager( sessions ) );
  }

  /** The Oak session behind the template's proxy. */
  private static Session oak( Session proxy ) {
    return ( (CredentialsStrategySessionFactory.LogoutSuppressingInvocationHandler) java.lang.reflect.Proxy
      .getInvocationHandler( proxy ) ).getTargetSession();
  }

  private Session used() {
    return (Session) template.execute( s -> oak( s ), true );
  }

  private void seconds( long s ) {
    now.addAndGet( TimeUnit.SECONDS.toNanos( s ) );
  }

  @Test
  public void anEvictedSessionIsLoggedOut() {
    Session first = used();
    assertTrue( "kept for the next call", first.isLive() );
    seconds( 301 );
    Session second = used();
    assertNotSame( first, second );
    assertFalse( first.isLive() );
    assertEquals( 1, openSessions() );
  }

  @Test
  public void evictionDuringATransactionDoesNotCloseItsSession() {
    Session[] session = new Session[ 1 ];
    transaction.execute( status -> {
      template.execute( s -> {
        session[ 0 ] = oak( s );
        return s.getRootNode().addNode( "before" );
      }, true );
      template.execute( s -> null, true );
      pool.clear(); // the cache drops everything: no session with a loan out may close
      seconds( 3600 );
      anotherLease().logout(); // give that loan back
      assertTrue( "closed in the middle of a transaction", session[ 0 ].isLive() );
      return template.execute( s -> s.getRootNode().addNode( "after" ), true );
    } );
    assertFalse( "ends with the transaction", session[ 0 ].isLive() );
    assertEquals( true, template.execute( s -> s.nodeExists( "/before" ) && s.nodeExists( "/after" ), true ) );
  }

  private Session anotherLease() {
    try {
      return pool.getSession( new SimpleCredentials( "admin", "admin".toCharArray() ) );
    } catch ( javax.jcr.RepositoryException e ) {
      throw new IllegalStateException( e );
    }
  }

  @Test
  public void aTransactionInsideACallLeavesTheCallsSessionOpen() {
    template.execute( outer -> {
      Node root = outer.getRootNode();
      transaction.execute( status -> template.execute( s -> s.getRootNode().addNode( "inner" ), true ) );
      assertTrue( "the transaction closed the session of the call around it", outer.isLive() );
      outer.refresh( false );
      assertTrue( root.hasNode( "inner" ) );
      return null;
    }, true );
    seconds( 31 );
    used();
    assertEquals( 1, openSessions() );
  }

  @Test
  public void noSessionIsLeftOpenWhateverTheMix() {
    for ( int i = 0; i < 50; i++ ) {
      used();
      transaction.execute( status -> template.execute( s -> template.execute( t -> null, true ), true ) );
      seconds( 301 );
    }
    used();
    assertEquals( 1, openSessions() );
  }

  /** Every session the repository has opened, to count those still open (CWBA-369: none may be left). */
  private final java.util.List<Session> opened = new java.util.concurrent.CopyOnWriteArrayList<>();

  private Repository counting( Repository repository ) {
    return (Repository) java.lang.reflect.Proxy.newProxyInstance( Repository.class.getClassLoader(),
      new Class<?>[] { Repository.class }, ( proxy, method, args ) -> {
        Object result;
        try {
          result = method.invoke( repository, args );
        } catch ( java.lang.reflect.InvocationTargetException e ) {
          throw e.getTargetException();
        }
        if ( result instanceof Session ) {
          opened.add( (Session) result );
        }
        return result;
      } );
  }

  private long openSessions() {
    return opened.stream().filter( Session::isLive ).count();
  }
}
