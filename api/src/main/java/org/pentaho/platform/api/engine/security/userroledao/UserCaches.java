/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package org.pentaho.platform.api.engine.security.userroledao;

import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;

import java.lang.ref.WeakReference;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicLong;

/**
 * The server's caches of users: what it remembers of a user (details, password hash, roles) and the repository
 * sessions opened with the roles a user had. When a user's account changes, here or on another server of a cluster,
 * {@link #forget(String)} makes every cache drop what it holds of that user, so the next sign-in and the next
 * repository session use the account as it is now.
 * <p>
 * Caches register themselves ({@link #register(Cache)}); they are held weakly, so a cache that is no longer used
 * goes away with its owner.
 */
public final class UserCaches {
  private static final Log LOG = LogFactory.getLog( UserCaches.class );

  /** What a cache of users must be able to do. Both must be quick and must not throw. */
  public interface Cache {
    /** Drop what is held of this user; the name may or may not carry the tenant ({@link #sameUser}). */
    void forget( String user );

    /** Drop everything held. */
    void forgetAll();
  }

  private static final List<WeakReference<Cache>> CACHES = new CopyOnWriteArrayList<>();

  private static final AtomicLong GENERATION = new AtomicLong();

  private UserCaches() {
  }

  /** Adds a cache; it is told of every change from now on, until it is garbage collected. */
  public static void register( Cache cache ) {
    if ( cache != null ) {
      CACHES.removeIf( r -> r.get() == null );
      CACHES.add( new WeakReference<>( cache ) );
    }
  }

  /** Stops telling a cache. */
  public static void unregister( Cache cache ) {
    CACHES.removeIf( r -> r.get() == null || r.get() == cache );
  }

  /**
   * Changes with every forget. A cache that loads a user reads this first and keeps what it loaded only if it is
   * unchanged afterwards: a load that may have read the account before a change must not outlive the change.
   */
  public static long generation() {
    return GENERATION.get();
  }

  /** Every cache drops what it holds of this user. */
  public static void forget( String user ) {
    if ( user == null || user.isEmpty() ) {
      return;
    }
    GENERATION.incrementAndGet();
    for ( WeakReference<Cache> r : CACHES ) {
      Cache c = r.get();
      if ( c != null ) {
        try {
          c.forget( user );
        } catch ( RuntimeException e ) {
          LOG.warn( "A user cache (" + c.getClass().getName() + ") couldn't drop a user; dropping all it holds: "
            + e.getClass().getSimpleName() );
          forgetAllOf( c );
        }
      }
    }
    GENERATION.incrementAndGet();
  }

  /** Every cache drops everything: when it is not known whose account changed. */
  public static void forgetAll() {
    GENERATION.incrementAndGet();
    for ( WeakReference<Cache> r : CACHES ) {
      Cache c = r.get();
      if ( c != null ) {
        forgetAllOf( c );
      }
    }
    GENERATION.incrementAndGet();
  }

  private static void forgetAllOf( Cache c ) {
    try {
      c.forgetAll();
    } catch ( RuntimeException e ) {
      LOG.warn( "A user cache (" + c.getClass().getName() + ") couldn't be cleared: " + e.getClass().getSimpleName() );
    }
  }

  /**
   * Whether two user names are the same user, with or without a tenant ({@code suzy} and
   * {@code suzy-/pentaho/tenant0}). Names in different tenants count as the same: a cache then drops a little more
   * than it needs to, never less.
   */
  public static boolean sameUser( String a, String b ) {
    if ( a == null || b == null ) {
      return false;
    }
    return a.equals( b ) || bare( a ).equals( bare( b ) );
  }

  /** The name without its tenant, as the platform's default name resolver writes it ({@code name-/tenant/path}). */
  static String bare( String name ) {
    int at = name.lastIndexOf( "-/" );
    return at > 0 ? name.substring( 0, at ) : name;
  }
}
