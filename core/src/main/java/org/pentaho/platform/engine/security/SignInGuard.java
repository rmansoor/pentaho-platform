/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package org.pentaho.platform.engine.security;

import org.pentaho.platform.api.security.ILoginAttemptService;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Collections;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/**
 * Counts failed password sign-ins per account and per address and locks them for a short time that grows (CWBA-956,
 * CWBA-948). Keys are made with {@link #accountKey(String)} and {@link #addressKey(String)}; the address must be the
 * one the server sees ({@code getRemoteAddr()}), never a request header.
 * <ul>
 *   <li>A key locks after {@code threshold} failures (within {@code window}, when set). Once a key has been locked,
 *   its next failure locks it again for twice as long, up to {@code maxLock}.</li>
 *   <li>While a key is locked, failures are not counted and do not make the lock longer.</li>
 *   <li>After {@code quietReset} without a failure, a key starts again from nothing.</li>
 *   <li>At most {@code maxKeys} keys are kept. When full, the oldest key that is not locked makes room; a locked key is
 *   never dropped, so filling the table can't clear a lock.</li>
 * </ul>
 */
public class SignInGuard implements ILoginAttemptService {

  public static final String ACCOUNT = "account:";
  public static final String ADDRESS = "address:";

  /** Longest account name kept in a key. */
  static final int NAME_LIMIT = 100;

  /** How far into the oldest keys a full table looks for one it may drop. */
  static final int EVICTION_SCAN = 1024;

  /** When and for how long one kind of key locks. */
  public static final class Policy {
    final int threshold;
    final Duration window;
    final Duration firstLock;
    final Duration maxLock;

    /**
     * @param threshold failures before the first lock
     * @param window    failures older than this no longer count toward the first lock; null for none
     * @param firstLock length of the first lock; each further lock is twice the one before
     * @param maxLock   longest lock
     */
    public Policy( int threshold, Duration window, Duration firstLock, Duration maxLock ) {
      if ( threshold < 1 || firstLock.isNegative() || firstLock.isZero() || maxLock.compareTo( firstLock ) < 0 ) {
        throw new IllegalArgumentException( "A policy needs a threshold of at least 1 and 0 < firstLock <= maxLock" );
      }
      this.threshold = threshold;
      this.window = window;
      this.firstLock = firstLock;
      this.maxLock = maxLock;
    }
  }

  private static final class Entry {
    int failures;
    long windowStart;
    long lastFailure;
    int locks;
    long lockedUntil;
  }

  private final Policy accountPolicy;
  private final Policy addressPolicy;
  private final Duration quietReset;
  private final int maxKeys;
  private final Clock clock;

  /** Insertion order, refreshed on every failure: the eldest entries are the least recently failed. */
  private final LinkedHashMap<String, Entry> entries = new LinkedHashMap<>();

  /** The shipped numbers: account 5 then 1..15 minutes; address 20 in 15 minutes then 5..60 minutes. */
  public SignInGuard() {
    this( 5, 1, 15, 20, 15, 5, 60, 1440, 100_000 );
  }

  /** For Spring: all lengths in minutes. */
  public SignInGuard( int accountThreshold, int accountFirstLockMinutes, int accountMaxLockMinutes,
                      int addressThreshold, int addressWindowMinutes, int addressFirstLockMinutes,
                      int addressMaxLockMinutes, int quietResetMinutes, int maxKeys ) {
    this( new Policy( accountThreshold, null, Duration.ofMinutes( accountFirstLockMinutes ),
        Duration.ofMinutes( accountMaxLockMinutes ) ),
      new Policy( addressThreshold, Duration.ofMinutes( addressWindowMinutes ),
        Duration.ofMinutes( addressFirstLockMinutes ), Duration.ofMinutes( addressMaxLockMinutes ) ),
      Duration.ofMinutes( quietResetMinutes ), maxKeys, Clock.systemUTC() );
  }

  public SignInGuard( Policy accountPolicy, Policy addressPolicy, Duration quietReset, int maxKeys, Clock clock ) {
    if ( maxKeys < 1 ) {
      throw new IllegalArgumentException( "maxKeys must be at least 1" );
    }
    this.accountPolicy = accountPolicy;
    this.addressPolicy = addressPolicy;
    this.quietReset = quietReset;
    this.maxKeys = maxKeys;
    this.clock = clock;
  }

  /** The key for an account name as typed: trimmed, lower case, at most {@value #NAME_LIMIT} characters. */
  public static String accountKey( String name ) {
    String n = name == null ? "" : name.trim().toLowerCase( Locale.ROOT );
    return ACCOUNT + ( n.length() > NAME_LIMIT ? n.substring( 0, NAME_LIMIT ) : n );
  }

  /** The key for the address the server sees ({@code getRemoteAddr()}). */
  public static String addressKey( String remoteAddr ) {
    return ADDRESS + ( remoteAddr == null ? "" : remoteAddr );
  }

  private Policy policyFor( String key ) {
    return key != null && key.startsWith( ACCOUNT ) ? accountPolicy : addressPolicy;
  }

  /**
   * Counts a failed sign-in for this key.
   *
   * @return when a lock that this failure started ends, or empty if it started none
   */
  public synchronized Optional<Instant> failed( String key ) {
    long now = clock.millis();
    Entry e = entries.get( key );
    if ( e != null && e.lockedUntil > now ) {
      return Optional.empty();
    }
    if ( e != null && now - e.lastFailure > quietReset.toMillis() ) {
      e = null;
      entries.remove( key );
    }
    if ( e == null ) {
      if ( entries.size() >= maxKeys && !makeRoom( now ) ) {
        return Optional.empty();
      }
      e = new Entry();
      e.windowStart = now;
    } else {
      entries.remove( key );
    }
    entries.put( key, e );

    Policy p = policyFor( key );
    if ( p.window != null && now - e.windowStart > p.window.toMillis() ) {
      e.failures = 0;
      e.windowStart = now;
    }
    e.failures++;
    e.lastFailure = now;
    if ( e.locks == 0 && e.failures < p.threshold ) {
      return Optional.empty();
    }
    long length = p.firstLock.toMillis() << Math.min( e.locks, 30 );
    length = Math.min( length, p.maxLock.toMillis() );
    e.locks++;
    e.failures = 0;
    e.windowStart = now;
    e.lockedUntil = now + length;
    return Optional.of( Instant.ofEpochMilli( e.lockedUntil ) );
  }

  /** Drops the oldest key that is not locked. False when every key it looked at is locked. */
  private boolean makeRoom( long now ) {
    Iterator<Map.Entry<String, Entry>> it = entries.entrySet().iterator();
    for ( int looked = 0; it.hasNext() && looked < EVICTION_SCAN; looked++ ) {
      if ( it.next().getValue().lockedUntil <= now ) {
        it.remove();
        return true;
      }
    }
    return false;
  }

  /** A successful sign-in: clears the key. Callers clear only the account, never the address. */
  public synchronized void succeeded( String key ) {
    entries.remove( key );
  }

  /** When the key's lock ends, or empty if it is not locked. */
  public synchronized Optional<Instant> lockedUntil( String key ) {
    Entry e = entries.get( key );
    long now = clock.millis();
    return e != null && e.lockedUntil > now ? Optional.of( Instant.ofEpochMilli( e.lockedUntil ) ) : Optional.empty();
  }

  /** CWBA-1105: every key locked now, with when its lock ends, for administrators. */
  public synchronized Map<String, Instant> locks() {
    long now = clock.millis();
    Map<String, Instant> out = new java.util.TreeMap<>();
    for ( Map.Entry<String, Entry> e : entries.entrySet() ) {
      if ( e.getValue().lockedUntil > now ) {
        out.put( e.getKey(), Instant.ofEpochMilli( e.getValue().lockedUntil ) );
      }
    }
    return out;
  }

  /**
   * CWBA-1105: an administrator's Unlock. Forgets the key: its lock, its count and how many times it was locked.
   *
   * @return whether the key was locked
   */
  public synchronized boolean clear( String key ) {
    Entry e = entries.remove( key );
    return e != null && e.lockedUntil > clock.millis();
  }

  /** When the later of the account's and the address's locks ends, or empty if neither is locked. */
  public Optional<Instant> lockedUntil( String accountName, String remoteAddr ) {
    Optional<Instant> account = lockedUntil( accountKey( accountName ) );
    Optional<Instant> address = lockedUntil( addressKey( remoteAddr ) );
    if ( account.isPresent() && address.isPresent() ) {
      return Optional.of( account.get().isAfter( address.get() ) ? account.get() : address.get() );
    }
    return account.isPresent() ? account : address;
  }

  // ILoginAttemptService, for callers of the old service

  @Override
  public void loginSucceeded( String key ) {
    succeeded( key );
  }

  @Override
  public void loginFailed( String key ) {
    failed( key );
  }

  @Override
  public boolean isBlocked( String key ) {
    return lockedUntil( key ).isPresent();
  }

  @Override
  public synchronized Map<String, Integer> getAllAttempts() {
    Map<String, Integer> out = new HashMap<>();
    entries.forEach( ( k, e ) -> out.put( k, e.failures ) );
    return Collections.unmodifiableMap( out );
  }

  @Override
  public synchronized void removeFromCache( String key ) {
    entries.remove( key );
  }

  @Override
  public synchronized void clearCache() {
    entries.clear();
  }

  /** The address threshold, the old service's single number. */
  @Override
  public int getMaxAttempt() {
    return addressPolicy.threshold;
  }

  synchronized int size() {
    return entries.size();
  }
}
