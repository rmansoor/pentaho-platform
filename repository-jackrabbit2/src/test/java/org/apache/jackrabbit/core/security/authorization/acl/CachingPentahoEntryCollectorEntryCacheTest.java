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

package org.apache.jackrabbit.core.security.authorization.acl;

import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;

import java.util.Collections;

import org.apache.jackrabbit.core.id.NodeId;
import org.apache.jackrabbit.core.security.authorization.acl.CachingPentahoEntryCollector.EntryCache;
import org.apache.jackrabbit.core.security.authorization.acl.PentahoEntryCollector.PentahoEntries;
import org.junit.Test;

/**
 * Entries read before an ACL change must not be cached after the change cleared the cache (CWBA-117): a reader that
 * started before a revoke would otherwise put the pre-revoke entries back, and the session would keep the revoked
 * access until logout.
 */
public class CachingPentahoEntryCollectorEntryCacheTest {

  private static final NodeId ROOT = new NodeId( 0L, 1L );
  private static final NodeId FILE = new NodeId( 0L, 2L );

  private static PentahoEntries entries() {
    return new PentahoEntries( Collections.emptyList(), null );
  }

  @Test
  public void cachesEntriesWhenNothingChangedWhileReading() {
    EntryCache cache = new EntryCache( ROOT );
    PentahoEntries read = entries();
    cache.put( FILE, read, cache.generation() );
    assertSame( read, cache.get( FILE ) );
  }

  @Test
  public void dropsEntriesReadBeforeTheCacheWasCleared() {
    EntryCache cache = new EntryCache( ROOT );
    long generation = cache.generation(); // reader starts
    cache.clear();                        // an ACL change commits meanwhile
    cache.put( FILE, entries(), generation );
    assertNull( "entries read before the ACL change were cached", cache.get( FILE ) );
  }

  @Test
  public void dropsRootEntriesReadBeforeTheCacheWasCleared() {
    EntryCache cache = new EntryCache( ROOT );
    long generation = cache.generation();
    cache.clear();
    cache.put( ROOT, entries(), generation );
    assertNull( cache.get( ROOT ) );
  }
}
