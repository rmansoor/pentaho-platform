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

package org.pentaho.platform.repository2.unified.jcr;

import java.util.Calendar;

import javax.jcr.RepositoryException;

/**
 * Values Pentaho asks the repository to record that JCR leaves to the implementation (CWBA-122): the lock owner info
 * passed to LockManager#lock (JCR 2.0 17.3: implementations may ignore it) and the date of a version made by a
 * checkin. Jackrabbit 2 records both itself (ownerInfo as jcr:lockOwner; VersionManagerImpl#checkin(path, date)), so
 * this does nothing there. Oak ignores them; its backend reads them from here, for the thread doing the operation,
 * while that operation commits.
 */
public final class JcrIntendedValues {

  private static final ThreadLocal<String> LOCK_OWNER = new ThreadLocal<>();

  private static final ThreadLocal<Calendar> VERSION_CREATED = new ThreadLocal<>();

  private JcrIntendedValues() {
  }

  /** A repository operation. */
  public interface Operation<T> {
    T run() throws RepositoryException;
  }

  /** Runs a lock operation that should record this owner info as the lock's owner. */
  public static <T> T withLockOwner( final String ownerInfo, final Operation<T> lock ) throws RepositoryException {
    return with( LOCK_OWNER, ownerInfo, lock );
  }

  /** Runs a checkin that should date the new version so. */
  public static <T> T withVersionCreated( final Calendar created, final Operation<T> checkin )
    throws RepositoryException {
    return with( VERSION_CREATED, created, checkin );
  }

  /** The owner info the current thread's lock operation should record, or null. */
  public static String lockOwner() {
    return LOCK_OWNER.get();
  }

  /** The date the current thread's checkin should give its version, or null. */
  public static Calendar versionCreated() {
    return VERSION_CREATED.get();
  }

  private static <V, T> T with( final ThreadLocal<V> slot, final V value, final Operation<T> op )
    throws RepositoryException {
    V previous = slot.get();
    slot.set( value );
    try {
      return op.run();
    } finally {
      if ( previous == null ) {
        slot.remove();
      } else {
        slot.set( previous );
      }
    }
  }
}
