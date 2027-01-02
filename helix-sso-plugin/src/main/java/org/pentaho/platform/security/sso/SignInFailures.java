/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package org.pentaho.platform.security.sso;

import com.crosswalkdata.platform.security.tokens.AccessTokenStore;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Recent failed token sign-ins, per user and address, for {@link AccessTokenAuthenticationProvider}'s limit. Its size
 * is bounded:
 * <ul>
 *   <li>failures older than the window are dropped, and a key with none left is forgotten: each key when it is next
 *   looked at, and all of them at least once a minute;</li>
 *   <li>each key keeps at most {@code maxFailures} times;</li>
 *   <li>at most {@code maxKeys} keys are kept; past that, the one whose last failure is oldest is forgotten first;</li>
 *   <li>keys are kept as a hash of the user and address, so a long user name takes no more room than a short one.</li>
 * </ul>
 */
final class SignInFailures {

  static final int MAX_KEYS = 10_000;
  private static final Duration SWEEP_EVERY = Duration.ofMinutes( 1 );

  private final int maxFailures;
  private final Duration window;
  private final int maxKeys;
  private final Clock clock;
  /** In the order of each key's last failure, oldest first. */
  private final LinkedHashMap<String, ArrayDeque<Instant>> byKey = new LinkedHashMap<>();
  private Instant sweptAt;

  SignInFailures( int maxFailures, Duration window, int maxKeys, Clock clock ) {
    if ( maxFailures < 1 || maxKeys < 1 ) {
      throw new IllegalArgumentException( "maxFailures and maxKeys must be positive" );
    }
    this.maxFailures = maxFailures;
    this.window = window;
    this.maxKeys = maxKeys;
    this.clock = clock;
  }

  static String key( String user, String address ) {
    return AccessTokenStore.hash( user + "\n" + address );
  }

  /** Whether this key has had {@code maxFailures} failures within the window. */
  synchronized boolean blocked( String key ) {
    ArrayDeque<Instant> recent = byKey.get( key );
    if ( recent == null ) {
      return false;
    }
    prune( recent );
    if ( recent.isEmpty() ) {
      byKey.remove( key );
      return false;
    }
    return recent.size() >= maxFailures;
  }

  /** Counts a failure; how many this key has had within the window, this one included. */
  synchronized int failed( String key ) {
    Instant now = clock.instant();
    if ( sweptAt == null || !now.isBefore( sweptAt.plus( SWEEP_EVERY ) ) ) {
      sweep();
    }
    ArrayDeque<Instant> recent = byKey.remove( key ); // put back below, as the newest
    if ( recent == null ) {
      recent = new ArrayDeque<>();
    }
    prune( recent );
    recent.addLast( now );
    while ( recent.size() > maxFailures ) {
      recent.removeFirst();
    }
    byKey.put( key, recent );
    if ( byKey.size() > maxKeys ) {
      sweep();
      Iterator<String> oldest = byKey.keySet().iterator();
      while ( byKey.size() > maxKeys && oldest.hasNext() ) {
        oldest.next();
        oldest.remove();
      }
    }
    return recent.size();
  }

  /** A success: this key's failures are forgotten. */
  synchronized void succeeded( String key ) {
    byKey.remove( key );
  }

  /** How many keys are kept. */
  public synchronized int size() {
    return byKey.size();
  }

  private void sweep() {
    sweptAt = clock.instant();
    Iterator<Map.Entry<String, ArrayDeque<Instant>>> it = byKey.entrySet().iterator();
    while ( it.hasNext() ) {
      ArrayDeque<Instant> recent = it.next().getValue();
      prune( recent );
      if ( recent.isEmpty() ) {
        it.remove();
      }
    }
  }

  private void prune( ArrayDeque<Instant> recent ) {
    Instant cutoff = clock.instant().minus( window );
    while ( !recent.isEmpty() && recent.peekFirst().isBefore( cutoff ) ) {
      recent.removeFirst();
    }
  }
}
