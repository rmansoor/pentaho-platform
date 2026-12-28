/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package org.pentaho.platform.web.http.api.resources.services;

import org.junit.Test;
import org.pentaho.di.core.bowl.Bowl;
import org.pentaho.platform.repository2.unified.SharedObjectsGeneration;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

/** CWDI-367: a bowl is cleared for a read only when shared objects may have changed since it was last cleared. */
public class BowlCachesTest {

  @Test
  public void aBowlNeverClearedIsClearedOnce() {
    Bowl bowl = mock( Bowl.class );
    assertTrue( BowlCaches.clearIfChanged( bowl ) );
    assertFalse( BowlCaches.clearIfChanged( bowl ) );
    assertFalse( BowlCaches.clearIfChanged( bowl ) );
    verify( bowl, times( 1 ) ).clearCache();
  }

  @Test
  public void aChangeClearsEveryBowlOnceMore() {
    // Two sessions' bowls: a change made in one session reaches the other.
    Bowl mine = mock( Bowl.class );
    Bowl theirs = mock( Bowl.class );
    BowlCaches.clearIfChanged( mine );
    BowlCaches.clearIfChanged( theirs );

    SharedObjectsGeneration.changed();

    assertTrue( BowlCaches.clearIfChanged( mine ) );
    assertTrue( BowlCaches.clearIfChanged( theirs ) );
    assertFalse( BowlCaches.clearIfChanged( theirs ) );
    verify( mine, times( 2 ) ).clearCache();
    verify( theirs, times( 2 ) ).clearCache();
  }

  @Test
  public void clearingAlwaysClearsAndCountsForLaterReads() {
    Bowl bowl = mock( Bowl.class );
    BowlCaches.clear( bowl );
    BowlCaches.clear( bowl );
    // Just cleared, with nothing changed since: a read keeps it.
    assertFalse( BowlCaches.clearIfChanged( bowl ) );
    verify( bowl, times( 2 ) ).clearCache();
  }

  @Test
  public void noBowlIsNothingToClear() {
    assertFalse( BowlCaches.clearIfChanged( null ) );
    BowlCaches.clear( null );
  }
}
