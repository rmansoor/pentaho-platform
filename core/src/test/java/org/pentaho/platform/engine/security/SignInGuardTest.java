/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package org.pentaho.platform.engine.security;

import org.junit.Before;
import org.junit.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.Optional;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class SignInGuardTest {

  /** A clock the test moves by hand. */
  private static final class Hand extends Clock {
    long now = 1_800_000_000_000L;

    @Override public ZoneId getZone() {
      return ZoneId.of( "UTC" );
    }

    @Override public Clock withZone( ZoneId zone ) {
      return this;
    }

    @Override public Instant instant() {
      return Instant.ofEpochMilli( now );
    }

    void add( Duration d ) {
      now += d.toMillis();
    }
  }

  private Hand clock;
  private SignInGuard guard;

  private static final String KIM = SignInGuard.accountKey( "kim" );
  private static final String HOME = SignInGuard.addressKey( "203.0.113.7" );

  @Before
  public void setUp() {
    clock = new Hand();
    guard = shipped( 100_000 );
  }

  private SignInGuard shipped( int maxKeys ) {
    return new SignInGuard(
      new SignInGuard.Policy( 5, null, Duration.ofMinutes( 1 ), Duration.ofMinutes( 15 ) ),
      new SignInGuard.Policy( 20, Duration.ofMinutes( 15 ), Duration.ofMinutes( 5 ), Duration.ofMinutes( 60 ) ),
      Duration.ofHours( 24 ), maxKeys, clock );
  }

  private Optional<Instant> fail( String key, int times ) {
    Optional<Instant> last = Optional.empty();
    for ( int i = 0; i < times; i++ ) {
      Optional<Instant> lock = guard.failed( key );
      if ( lock.isPresent() ) {
        last = lock;
      }
    }
    return last;
  }

  private long minutesLocked( String key ) {
    return Duration.between( clock.instant(), guard.lockedUntil( key ).orElseThrow() ).toMinutes();
  }

  @Test
  public void anAccountLocksForOneMinuteAfterFiveFailures() {
    assertFalse( fail( KIM, 4 ).isPresent() );
    assertFalse( guard.isBlocked( KIM ) );
    assertTrue( fail( KIM, 1 ).isPresent() );
    assertTrue( guard.isBlocked( KIM ) );
    assertEquals( 1, minutesLocked( KIM ) );
    clock.add( Duration.ofSeconds( 61 ) );
    assertFalse( guard.isBlocked( KIM ) );
  }

  @Test
  public void eachFurtherAccountLockDoublesUpToFifteenMinutes() {
    fail( KIM, 5 );
    long[] expected = { 2, 4, 8, 15, 15 };
    for ( long minutes : expected ) {
      clock.add( Duration.ofMinutes( 16 ) );
      assertTrue( "one more failure after a lock locks again", fail( KIM, 1 ).isPresent() );
      assertEquals( minutes, minutesLocked( KIM ) );
    }
  }

  @Test
  public void failuresDuringALockNeitherCountNorExtendIt() {
    Instant until = fail( KIM, 5 ).orElseThrow();
    clock.add( Duration.ofSeconds( 30 ) );
    assertFalse( fail( KIM, 50 ).isPresent() );
    assertEquals( until, guard.lockedUntil( KIM ).orElseThrow() );
  }

  @Test
  public void anAddressLocksAfterTwentyFailuresWithinFifteenMinutes() {
    fail( HOME, 19 );
    assertFalse( guard.isBlocked( HOME ) );
    fail( HOME, 1 );
    assertEquals( 5, minutesLocked( HOME ) );
  }

  @Test
  public void addressFailuresSpreadOverMoreThanTheWindowDoNotLock() {
    fail( HOME, 19 );
    clock.add( Duration.ofMinutes( 16 ) );
    fail( HOME, 19 );
    assertFalse( guard.isBlocked( HOME ) );
  }

  @Test
  public void eachFurtherAddressLockDoublesUpToSixtyMinutes() {
    fail( HOME, 20 );
    for ( long minutes : new long[] { 10, 20, 40, 60, 60 } ) {
      clock.add( Duration.ofMinutes( 61 ) );
      fail( HOME, 1 );
      assertEquals( minutes, minutesLocked( HOME ) );
    }
  }

  @Test
  public void aDayWithoutFailuresStartsAgain() {
    fail( KIM, 5 );
    clock.add( Duration.ofMinutes( 2 ) );
    fail( KIM, 1 );
    clock.add( Duration.ofHours( 25 ) );
    assertFalse( "four failures after a quiet day are below the threshold again", fail( KIM, 4 ).isPresent() );
    assertFalse( guard.isBlocked( KIM ) );
    assertTrue( fail( KIM, 1 ).isPresent() );
    assertEquals( "back to the first step", 1, minutesLocked( KIM ) );
  }

  @Test
  public void aSuccessClearsTheAccount() {
    fail( KIM, 4 );
    guard.succeeded( KIM );
    assertFalse( fail( KIM, 4 ).isPresent() );
  }

  @Test
  public void accountNamesAreTrimmedLowerCasedAndCut() {
    assertEquals( SignInGuard.accountKey( "kim" ), SignInGuard.accountKey( "  KIM " ) );
    String longName = "x".repeat( 500 );
    assertEquals( SignInGuard.ACCOUNT.length() + SignInGuard.NAME_LIMIT, SignInGuard.accountKey( longName ).length() );
    assertEquals( SignInGuard.ACCOUNT, SignInGuard.accountKey( null ) );
  }

  @Test
  public void accountAndAddressKeysCannotCollide() {
    assertFalse( SignInGuard.accountKey( "203.0.113.7" ).equals( SignInGuard.addressKey( "203.0.113.7" ) ) );
  }

  @Test
  public void lockedUntilForBothGivesTheLaterEnd() {
    fail( KIM, 5 );
    fail( HOME, 20 );
    assertEquals( guard.lockedUntil( HOME ), guard.lockedUntil( "kim", "203.0.113.7" ) );
    assertTrue( guard.lockedUntil( "someone-else", "198.51.100.1" ).isEmpty() );
  }

  @Test
  public void fillingTheTableWithOtherNamesCannotClearALock() {
    guard = shipped( 50 );
    Instant until = fail( KIM, 5 ).orElseThrow();
    for ( int i = 0; i < 10_000; i++ ) {
      guard.failed( SignInGuard.accountKey( "junk" + i ) );
    }
    assertTrue( guard.size() <= 50 );
    assertEquals( until, guard.lockedUntil( KIM ).orElseThrow() );
  }

  @Test
  public void aFullTableOfLockedKeysStopsCountingNewOnesButKeepsTheLocks() {
    guard = shipped( 3 );
    for ( String name : new String[] { "a", "b", "c" } ) {
      fail( SignInGuard.accountKey( name ), 5 );
    }
    fail( KIM, 5 );
    assertEquals( 3, guard.size() );
    assertTrue( guard.isBlocked( SignInGuard.accountKey( "a" ) ) );
    assertFalse( guard.isBlocked( KIM ) );
  }

  @Test
  public void theOldInterfaceStillWorks() {
    for ( int i = 0; i < 5; i++ ) {
      guard.loginFailed( KIM );
    }
    assertTrue( guard.isBlocked( KIM ) );
    guard.removeFromCache( KIM );
    assertFalse( guard.isBlocked( KIM ) );
    assertEquals( 20, guard.getMaxAttempt() );
    guard.loginFailed( HOME );
    assertEquals( Integer.valueOf( 1 ), guard.getAllAttempts().get( HOME ) );
    guard.clearCache();
    assertTrue( guard.getAllAttempts().isEmpty() );
  }

  @Test( expected = IllegalArgumentException.class )
  public void aPolicyNeedsAThreshold() {
    new SignInGuard.Policy( 0, null, Duration.ofMinutes( 1 ), Duration.ofMinutes( 1 ) );
  }

  // CWBA-1105

  @Test
  public void locksListsOnlyKeysLockedNow() {
    Optional<Instant> kim = fail( KIM, 5 );
    fail( SignInGuard.accountKey( "ana" ), 2 );
    fail( HOME, 20 );
    java.util.Map<String, Instant> locks = guard.locks();
    assertEquals( 2, locks.size() );
    assertEquals( kim.get(), locks.get( KIM ) );
    assertTrue( locks.containsKey( HOME ) );
    clock.add( Duration.ofMinutes( 6 ) );
    assertTrue( "ended locks aren't listed", guard.locks().isEmpty() );
  }

  @Test
  public void clearUnlocksAndForgetsTheStep() {
    fail( KIM, 5 );
    clock.add( Duration.ofMinutes( 2 ) );
    fail( KIM, 1 ); // the second lock: 2 minutes
    assertTrue( guard.clear( KIM ) );
    assertFalse( guard.isBlocked( KIM ) );
    Optional<Instant> next = fail( KIM, 5 );
    assertEquals( "back to the first step", Instant.ofEpochMilli( clock.now ).plus( Duration.ofMinutes( 1 ) ), next.get() );
    assertFalse( "not locked: nothing to clear", guard.clear( SignInGuard.accountKey( "ana" ) ) );
  }
}
