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
import com.google.common.cache.CacheBuilder;
import com.google.common.cache.CacheLoader;
import com.google.common.cache.LoadingCache;
import com.google.common.cache.RemovalListener;
import org.pentaho.platform.api.engine.security.userroledao.UserCaches;
import org.pentaho.platform.api.engine.IConfiguration;
import org.pentaho.platform.api.engine.ISystemConfig;
import org.pentaho.platform.engine.core.system.PentahoSystem;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.jcr.Credentials;
import javax.jcr.Repository;
import javax.jcr.RepositoryException;
import javax.jcr.Session;
import javax.jcr.SimpleCredentials;
import java.io.IOException;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.TimeUnit;

/**
 * JCR Session Factory which caches Sessions by Credentials per Thread. The size of the cache and TTL of the entries can
 * be configured with repository.spring.properties (cache-size, cache-ttl).
 * <p>
 * A session handed out is on loan until its user gives it back ({@link #releaseSession}). The same thread can hold
 * several loans of one session: a call nested in another, or a transaction inside a call. A session that has left the
 * cache is logged out once no loan is left (CWBA-369); until then whoever has it can finish.
 * <p>
 * A session keeps the roles its user had when it was opened. When a user's account changes (roles, password, removed),
 * here or on another cluster node, {@link UserCaches} tells the pool, which drops that user's sessions: the next
 * request opens one with the roles the user has now. A session on loan finishes its request and is not lent again.
 * <p>
 * Created by nbaker on 6/9/14.
 */
class GuavaCachePoolPentahoJcrSessionFactory extends NoCachePentahoJcrSessionFactory
  implements PentahoJcrSessionFactory {

  static final int DEFAULT_TTL_SECONDS = 300;

  static final int DEFAULT_SIZE = 100;

  /**
   * How long an evicted session stays open after its last use. Files read with it load some values later, after the
   * loan (RepositoryFileProxy): they open another session when this one is closed, but not when it closes under them.
   */
  static final long LINGER_NANOS = TimeUnit.SECONDS.toNanos( 30 );

  private static final int ATTEMPTS = 3;

  private final Logger logger = LoggerFactory.getLogger( getClass() );

  private final PentahoTransactionManager transactionManager;

  private final Ticker ticker;

  /** False with cache-size=0 or cache-ttl=0: each session is used once. */
  private final boolean caching;

  /** By credentials, partitioned by thread: two threads with the same credentials can't use the same Session. */
  private final LoadingCache<CacheKey, PooledSession> sessionCache;

  /** Every open session of this pool, in the cache or not, by identity. */
  private final Map<Session, PooledSession> open = Collections.synchronizedMap( new IdentityHashMap<>() );

  /** Evicted sessions without a loan, waiting to be logged out. */
  private final Queue<PooledSession> lingering = new ConcurrentLinkedQueue<>();

  /** Told of account changes; held here, since {@link UserCaches} holds it weakly. */
  private final UserCaches.Cache accountChanges = new UserCaches.Cache() {
    @Override public void forget( String user ) {
      sessionCache.asMap().keySet().removeIf( key -> UserCaches.sameUser( key.creds.getUserID(), user ) );
      logOutLingering();
    }

    @Override public void forgetAll() {
      sessionCache.invalidateAll();
      logOutLingering();
    }
  };

  public GuavaCachePoolPentahoJcrSessionFactory( Repository repository, String workspace ) {
    this( repository, workspace, null );
  }

  public GuavaCachePoolPentahoJcrSessionFactory( Repository repository, String workspace,
                                                 PentahoTransactionManager transactionManager ) {
    this( repository, workspace, transactionManager, Ticker.systemTicker() );
  }

  GuavaCachePoolPentahoJcrSessionFactory( Repository repository, String workspace,
                                          PentahoTransactionManager transactionManager, Ticker ticker ) {
    super( repository, workspace );
    this.transactionManager = transactionManager;
    this.ticker = ticker;
    // the cache takes these when it is built: read them first
    int ttl = setting( "cache-ttl", DEFAULT_TTL_SECONDS );
    int size = setting( "cache-size", DEFAULT_SIZE );
    this.caching = ttl > 0 && size > 0;
    this.sessionCache = CacheBuilder.newBuilder()
      .ticker( ticker )
      .expireAfterAccess( ttl, TimeUnit.SECONDS )
      .maximumSize( size )
      .removalListener( (RemovalListener<CacheKey, PooledSession>) removal -> removal.getValue().evicted() )
      .recordStats()
      .build( new CacheLoader<CacheKey, PooledSession>() {
        @Override public PooledSession load( CacheKey key ) throws Exception {
          PooledSession pooled =
            new PooledSession( GuavaCachePoolPentahoJcrSessionFactory.super.getSession( key.creds ) );
          open.put( pooled.session, pooled );
          return pooled;
        }
      } );
    UserCaches.register( accountChanges );
  }

  /** A setting of repository.spring.properties; the default when it is missing or not a number of 0 or more. */
  private int setting( String name, int defaultValue ) {
    ISystemConfig systemConfig = PentahoSystem.get( ISystemConfig.class );
    IConfiguration repositoryConfig = systemConfig == null ? null : systemConfig.getConfiguration( "repository" );
    if ( repositoryConfig == null ) {
      return defaultValue;
    }
    String value = null;
    try {
      value = repositoryConfig.getProperties().getProperty( name );
      int number = value == null || value.trim().isEmpty() ? defaultValue : Integer.parseInt( value.trim() );
      if ( number >= 0 ) {
        return number;
      }
    } catch ( IOException e ) {
      logger.warn( "Could not read the repository settings; using " + name + "=" + defaultValue, e );
      return defaultValue;
    } catch ( NumberFormatException e ) {
      // reported below
    }
    logger.error( "Not a valid " + name + " in repository.spring.properties: " + value + ". Using " + defaultValue );
    return defaultValue;
  }

  @Override public Session getSession( Credentials creds ) throws RepositoryException {
    logOutLingering();
    if ( !caching ) {
      return super.getSession( creds );
    }
    if ( transactionManager != null && transactionManager.isCreatingTransaction() ) {
      logger.debug( "Thread is transacted, obtaining session directly, not cached: {}", creds );
      return super.getSession( creds );
    }
    try {
      CacheKey key = new CacheKey( creds );
      for ( int i = 0; i < ATTEMPTS; i++ ) {
        PooledSession pooled = sessionCache.get( key );
        if ( pooled.lend() ) {
          try {
            pooled.session.refresh( false );
          } catch ( RepositoryException | RuntimeException e ) {
            releaseSession( pooled.session, false );
            throw e;
          }
          return pooled.session;
        }
        // ended, or evicted since: only this thread uses this key, so the next one is new
        sessionCache.asMap().remove( key, pooled );
      }
      logger.debug( "The cached session was evicted before it could be used; using a session of its own" );
    } catch ( Exception e ) {
      logger.error( "Error obtaining session from cache. Creating one directly instead: " + creds, e );
    }
    return super.getSession( creds );
  }

  @Override public void releaseSession( Session session, boolean reusable ) {
    PooledSession pooled = open.get( session );
    if ( pooled == null ) {
      // handed out directly, not cached: used once
      super.releaseSession( session, reusable );
    } else {
      pooled.giveBack( reusable );
    }
    logOutLingering();
  }

  /** Logs out evicted sessions nobody has used for a while. Runs with the pool's other calls; needs no thread. */
  private void logOutLingering() {
    PooledSession next = lingering.peek();
    while ( next != null && next.hasLingered() ) {
      if ( lingering.remove( next ) ) {
        next.logout();
      }
      next = lingering.peek();
    }
  }

  /** Open sessions of this pool, for tests. */
  int openSessions() {
    return open.size();
  }

  LoadingCache<?, ?> cache() {
    return sessionCache;
  }

  /** A session and its loans. State changes are under its lock; the session is logged out outside it. */
  private final class PooledSession {
    private final Session session;
    private int loans;
    private boolean ended;
    private boolean evicted;
    private long lastUsed = ticker.read();

    private PooledSession( Session session ) {
      this.session = session;
    }

    /** One more loan, unless the session may not be handed out any more. */
    synchronized boolean lend() {
      if ( ended || evicted || !session.isLive() ) {
        return false;
      }
      loans++;
      return true;
    }

    void giveBack( boolean reusable ) {
      boolean logout;
      synchronized ( this ) {
        loans--;
        lastUsed = ticker.read();
        ended |= !reusable;
        logout = ended && loans <= 0;
        if ( evicted && !ended && loans <= 0 ) {
          lingering.add( this );
        }
      }
      if ( logout ) {
        logout();
      }
    }

    /** Left the cache: expired, over the maximum size, or replaced. */
    void evicted() {
      boolean logout;
      synchronized ( this ) {
        evicted = true;
        logout = loans <= 0 && ( ended || !session.isLive() || hasLingered() );
        if ( loans <= 0 && !logout ) {
          lingering.add( this );
        }
      }
      if ( logout ) {
        logout();
      }
    }

    synchronized boolean hasLingered() {
      return ticker.read() - lastUsed >= LINGER_NANOS;
    }

    void logout() {
      open.remove( session );
      if ( session.isLive() ) {
        logger.debug( "Logging out cached session {}", session );
        session.logout();
      }
    }
  }

  /**
   * Used by the sessionCache as a key for Jcr Sessions: the user, the thread, and the roles the request runs with
   * ({@link PentahoSessionCredentialsStrategy#ATTR_ROLES}), since a session keeps the roles it was opened with: a
   * request with other roles, after a change, gets a session of its own.
   */
  private class CacheKey {
    SimpleCredentials creds;
    Long threadId;
    Object roles;

    private CacheKey( Credentials creds ) {
      this.creds = (SimpleCredentials) creds;
      this.threadId = Thread.currentThread().getId();
      this.roles = this.creds.getAttribute( PentahoSessionCredentialsStrategy.ATTR_ROLES );
    }

    @Override
    public boolean equals( Object o ) {
      if ( this == o ) {
        return true;
      }
      if ( o == null || getClass() != o.getClass() ) {
        return false;
      }

      CacheKey cacheKey = (CacheKey) o;

      if ( creds != null ? !creds.getUserID().equals( cacheKey.creds.getUserID() ) : cacheKey.creds != null ) {
        return false;
      }
      if ( threadId != null ? !threadId.equals( cacheKey.threadId ) : cacheKey.threadId != null ) {
        return false;
      }

      return java.util.Objects.equals( roles, cacheKey.roles );
    }

    @Override
    public int hashCode() {
      int result = creds != null ? creds.getUserID().hashCode() : 0;
      result = 31 * result + ( threadId != null ? threadId.hashCode() : 0 );
      result = 31 * result + java.util.Objects.hashCode( roles );
      return result;
    }
  }

}
