/*!
 *
 * This program is free software; you can redistribute it and/or modify it under the
 * terms of the GNU General Public License, version 2 as published by the Free Software
 * Foundation.
 *
 * You should have received a copy of the GNU General Public License along with this
 * program; if not, you can obtain a copy at http://www.gnu.org/licenses/gpl-2.0.html
 * or from the Free Software Foundation, Inc.,
 * 51 Franklin Street, Fifth Floor, Boston, MA 02110-1301 USA.
 *
 * This program is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY;
 * without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.
 * See the GNU General Public License for more details.
 *
 *
 * Copyright (c) 2002-2020 Hitachi Vantara. All rights reserved.
 *
 */

package org.pentaho.platform.repository2.unified.jcr.sejcr;

import com.google.common.base.Ticker;
import com.google.common.cache.CacheBuilder;
import com.google.common.cache.CacheLoader;
import com.google.common.cache.LoadingCache;
import com.google.common.cache.RemovalCause;
import org.pentaho.platform.api.engine.ISystemConfig;
import org.pentaho.platform.engine.core.system.PentahoSystem;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.extensions.jcr.SessionFactoryUtils;

import javax.jcr.Credentials;
import javax.jcr.Repository;
import javax.jcr.RepositoryException;
import javax.jcr.Session;
import javax.jcr.SimpleCredentials;
import java.io.IOException;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;

/**
 * JCR Session Factory which caches Sessions by Credentials per Thread. The size of the cache and TTL of the entries can
 * be configured with repository.spring.properties
 * <p>
 * Every hand-out is a loan of the cached session (see {@link PooledSession} and {@link PooledSessionLoan}). A session
 * is logged out only after it has left the cache, or its transaction has ended, and no loan of it is left. A session
 * evicted for size stays open for another 30 seconds after its last use.
 * <p>
 * Created by nbaker on 6/9/14.
 */
class GuavaCachePoolPentahoJcrSessionFactory extends NoCachePentahoJcrSessionFactory
  implements PentahoJcrSessionFactory {

  static final int DEFAULT_CACHE_DURATION = 300;
  static final int DEFAULT_CACHE_SIZE = 100;
  private static final int MAX_LEND_ATTEMPTS = 3;

  private CredentialsStrategySessionFactory credentialsStrategySessionFactory;
  private int cacheDuration = DEFAULT_CACHE_DURATION;
  private int cacheSize = DEFAULT_CACHE_SIZE;

  private Logger logger = LoggerFactory.getLogger( getClass() );
  private PentahoTransactionManager transactionManager;

  /** Retired sessions still inside their grace period. */
  private final ConcurrentLinkedQueue<PooledSession> pending = new ConcurrentLinkedQueue<>();

  /**
   * Session cache by credentials, partitioned by thread. Two threads obtaining sessions for the same credentials cannot
   * use the same Session. Null when caching is switched off (cache-size or cache-ttl is 0).
   */
  private final LoadingCache<CacheKey, PooledSession> sessionCache;

  public GuavaCachePoolPentahoJcrSessionFactory( Repository repository, String workspace ) {
    this( repository, workspace, null );
  }

  public GuavaCachePoolPentahoJcrSessionFactory( Repository repository, String workspace,
                                                 PentahoTransactionManager transactionManager ) {
    this( repository, workspace, transactionManager, Ticker.systemTicker(),
      GuavaCachePoolPentahoJcrSessionFactory::readSystemSetting );
  }

  /**
   * @param ticker   the clock for expiry and for the eviction grace period
   * @param settings reads a setting of the "repository" system configuration by name; returns null when not set
   */
  GuavaCachePoolPentahoJcrSessionFactory( Repository repository, String workspace,
                                          PentahoTransactionManager transactionManager, Ticker ticker,
                                          Function<String, String> settings ) {
    super( repository, workspace, ticker );
    this.transactionManager = transactionManager;

    // The settings must be read before the cache is built.
    this.cacheDuration = parseSetting( settings.apply( "cache-ttl" ), DEFAULT_CACHE_DURATION );
    this.cacheSize = parseSetting( settings.apply( "cache-size" ), DEFAULT_CACHE_SIZE );

    if ( cacheDuration == 0 || cacheSize == 0 ) {
      sessionCache = null;
    } else {
      sessionCache = CacheBuilder.newBuilder()
        .ticker( ticker )
        .expireAfterAccess( cacheDuration, TimeUnit.SECONDS )
        .maximumSize( cacheSize )
        .<CacheKey, PooledSession>removalListener( notification -> {
          PooledSession pooled = notification.getValue();
          if ( pooled != null ) {
            logger.debug( "Session left the cache ({}): {}", notification.getCause(), pooled.getSession() );
            pooled.retire( notification.getCause() == RemovalCause.SIZE );
          }
        } ).recordStats()
        .build( new CacheLoader<CacheKey, PooledSession>() {
          @Override public PooledSession load( CacheKey credKey ) throws Exception {
            PooledSession pooled = new PooledSession( GuavaCachePoolPentahoJcrSessionFactory.this,
              login( credKey.creds ), ticker, pending::add );
            pooled.setRemoveFromPool( () -> sessionCache.asMap().remove( credKey, pooled ) );
            return pooled;
          }
        } );
    }
  }

  private static String readSystemSetting( String name ) {
    ISystemConfig systemConfig = PentahoSystem.get( ISystemConfig.class );
    if ( systemConfig != null && systemConfig.getConfiguration( "repository" ) != null ) {
      try {
        return systemConfig.getConfiguration( "repository" ).getProperties().getProperty( name );
      } catch ( IOException e ) {
        LoggerFactory.getLogger( GuavaCachePoolPentahoJcrSessionFactory.class )
          .info( "Could not read repository." + name );
      }
    }
    return null;
  }

  /** A setting that is missing, not a number or negative means its default. */
  static int parseSetting( String value, int defaultValue ) {
    if ( value == null ) {
      return defaultValue;
    }
    try {
      int parsed = Integer.parseInt( value.trim() );
      return parsed < 0 ? defaultValue : parsed;
    } catch ( NumberFormatException e ) {
      return defaultValue;
    }
  }

  @Override public Session getSession( Credentials creds ) throws RepositoryException {
    sweep();

    // Aquire from cache
    Session session;

    if ( sessionCache == null ) {
      logger.debug( "Caching is switched off, creating a new session: {}", creds );
      return super.getSession( creds );
    }

    if ( transactionManager == null || !transactionManager.isCreatingTransaction() ) {
      if ( logger.isDebugEnabled() ) {
        logger.debug( "Thread is not transacted, checking cache for session: " + creds );
      }
      try {
        session = lendFromCache( new CacheKey( creds ) );
      } catch ( Exception e ) {
        logger.error( "Error obtaining session from cache. Creating one directly instead: " + creds, e );
        session = super.getSession( creds );
      }
    } else {
      if ( logger.isDebugEnabled() ) {
        logger.debug( "Thread is transacted, obtaining session directly, not cached: " + creds );
      }
      session = super.getSession( creds );
    }
    return session;
  }

  private Session lendFromCache( CacheKey key ) throws Exception {
    for ( int attempt = 0; attempt < MAX_LEND_ATTEMPTS; attempt++ ) {
      // find or create
      PooledSession pooled = sessionCache.get( key );
      Session loan = pooled.lend();
      if ( loan == null ) {
        // retired by another thread or no longer alive, e.g. closed by the repository
        if ( logger.isDebugEnabled() ) {
          logger.debug( "Cached session is not longer usable. disposing: " + key.creds );
        }
        sessionCache.asMap().remove( key, pooled );
        pooled.retire( false );
        continue;
      }
      try {
        if ( SessionFactoryUtils.isSessionThreadBound( loan, credentialsStrategySessionFactory ) ) {
          if ( logger.isDebugEnabled() ) {
            logger.debug(
              "Session is bound to a transaction. This should never happen, ignoring this session and creating a new "
                + "session: " + key.creds );
          }
          loan.logout();
          sessionCache.asMap().remove( key, pooled );
          continue;
        }
        loan.refresh( false );
        return loan;
      } catch ( Exception | Error e ) {
        loan.logout();
        throw e;
      }
    }
    throw new RepositoryException( "Could not obtain a usable cached session" );
  }

  /** Logs out retired sessions whose grace period is over. */
  private void sweep() {
    if ( sessionCache != null ) {
      sessionCache.cleanUp();
    }
    pending.removeIf( PooledSession::closeIfDue );
  }

  /** Drops every cached session. Each one is logged out once it is unused. */
  void clear() {
    if ( sessionCache != null ) {
      sessionCache.invalidateAll();
      sessionCache.cleanUp();
    }
    sweep();
  }

  int getCacheSize() {
    return cacheSize;
  }

  int getCacheDuration() {
    return cacheDuration;
  }

  /**
   * Used by the sessionCache as a key for Jcr Sessions.
   */
  private class CacheKey {
    SimpleCredentials creds;
    Long threadId;

    private CacheKey( Credentials creds ) {
      this.creds = (SimpleCredentials) creds;
      this.threadId = Thread.currentThread().getId();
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

      return true;
    }

    @Override
    public int hashCode() {
      int result = creds != null ? creds.getUserID().hashCode() : 0;
      result = 31 * result + ( threadId != null ? threadId.hashCode() : 0 );
      return result;
    }
  }

}
