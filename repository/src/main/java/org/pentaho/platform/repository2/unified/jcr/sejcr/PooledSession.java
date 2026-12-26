/* Copyright (c) 2026 CrossWalk Data. All rights reserved. */

package org.pentaho.platform.repository2.unified.jcr.sejcr;

import com.google.common.base.Ticker;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.jcr.Session;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/**
 * Bookkeeping for one JCR session owned by a session factory: how many loans of it are out, whether it has left the
 * pool, and when it may be logged out. The count is kept here and not in a JCR session attribute, so it works on any
 * JCR implementation.
 * <p>
 * The session is logged out when, and only when, it has been retired (left the cache or its transaction ended) and no
 * loan of it is left. A session evicted for size is also kept for {@link #EVICTION_GRACE_NANOS} after its last use.
 */
final class PooledSession {
  private static final Logger LOG = LoggerFactory.getLogger( PooledSession.class );

  /** How long an evicted session stays open after its last use, so values read through it stay readable. */
  static final long EVICTION_GRACE_NANOS = TimeUnit.SECONDS.toNanos( 30 );

  private final Object pool;
  private final Session session;
  private final Ticker ticker;
  private final Consumer<PooledSession> pendingSink;
  private volatile Runnable removeFromPool;

  private int loans;
  private boolean retired;
  private boolean graceful;
  private boolean closed;
  private boolean queued;
  private long lastUse;

  /**
   * @param pool        the factory that owns this session
   * @param session     the real session
   * @param ticker      the clock
   * @param pendingSink receives sessions that are retired and unused but still inside the grace period; may be null
   */
  PooledSession( Object pool, Session session, Ticker ticker, Consumer<PooledSession> pendingSink ) {
    this.pool = pool;
    this.session = session;
    this.ticker = ticker;
    this.pendingSink = pendingSink;
    this.lastUse = ticker.read();
  }

  Object getPool() {
    return pool;
  }

  Session getSession() {
    return session;
  }

  void setRemoveFromPool( Runnable removeFromPool ) {
    this.removeFromPool = removeFromPool;
  }

  /**
   * Lends the session if it is still usable.
   *
   * @return a new loan, or null when the session has been retired, closed, or is no longer live
   */
  Session lend() {
    synchronized ( this ) {
      if ( retired || closed || !session.isLive() ) {
        return null;
      }
      return newLoan();
    }
  }

  /** Lends the session whatever its state. Used for sessions that are never shared. */
  Session lendUnshared() {
    synchronized ( this ) {
      return newLoan();
    }
  }

  private Session newLoan() {
    loans++;
    lastUse = ticker.read();
    return new PooledSessionLoan( this ).getProxy();
  }

  /** Gives back one loan. Called once per loan by {@link PooledSessionLoan}. */
  void release() {
    synchronized ( this ) {
      if ( loans > 0 ) {
        loans--;
      }
      lastUse = ticker.read();
    }
    closeIfDue();
  }

  /**
   * The session has left the pool.
   *
   * @param withGrace true when the session must also stay open for the grace period after its last use
   */
  void retire( boolean withGrace ) {
    synchronized ( this ) {
      if ( !retired ) {
        retired = true;
        graceful = withGrace;
      }
    }
    closeIfDue();
  }

  /** The transaction that owned the session has ended: take it out of the pool and retire it. */
  void endOwner() {
    Runnable remove = removeFromPool;
    if ( remove != null ) {
      remove.run();
    }
    retire( false );
  }

  /**
   * Logs the session out if it is retired, unused and past its grace period.
   *
   * @return true when the session is closed
   */
  boolean closeIfDue() {
    synchronized ( this ) {
      if ( closed ) {
        return true;
      }
      if ( !retired || loans > 0 ) {
        return false;
      }
      if ( graceful && ticker.read() - lastUse < EVICTION_GRACE_NANOS ) {
        if ( !queued && pendingSink != null ) {
          queued = true;
          pendingSink.accept( this );
        }
        return false;
      }
      closed = true;
    }
    try {
      if ( session.isLive() ) {
        LOG.debug( "Logging out session {}", session );
        session.logout();
      }
    } catch ( RuntimeException e ) {
      LOG.warn( "Failed to log out session " + session, e );
    }
    return true;
  }

  synchronized int getLoanCount() {
    return loans;
  }
}
