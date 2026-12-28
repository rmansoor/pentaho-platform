/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package org.pentaho.platform.repository2.unified;

import org.pentaho.platform.api.repository2.unified.RepositoryFile;

import java.util.concurrent.atomic.AtomicLong;

/**
 * Counts the changes that can touch PDI's shared objects (database connections, slave servers, cluster and partition
 * schemas), which the repository keeps under {@code /etc/pdi}. A cache of them can then be kept until the count moves,
 * instead of being cleared on every read (CWDI-367).
 *
 * <p>The count is this server's own: a change that another server makes in a shared repository isn't counted here.
 * Whatever must see the newest shared objects, such as a run, clears its cache every time instead.</p>
 */
public final class SharedObjectsGeneration {
  static final String SHARED_OBJECTS = "/etc/pdi";

  private static final AtomicLong GENERATION = new AtomicLong();

  private SharedObjectsGeneration() {
  }

  /** The count now. */
  public static long current() {
    return GENERATION.get();
  }

  /** Something changed that may hold shared objects. */
  public static void changed() {
    GENERATION.incrementAndGet();
  }

  /** Under {@code /etc/pdi}, or not known. */
  static boolean isSharedObjects( String path ) {
    return path == null || path.equals( SHARED_OBJECTS ) || path.startsWith( SHARED_OBJECTS + RepositoryFile.SEPARATOR )
      // /etc itself: making or changing it can make /etc/pdi
      || path.equals( "/etc" ) || path.equals( RepositoryFile.SEPARATOR );
  }
}
