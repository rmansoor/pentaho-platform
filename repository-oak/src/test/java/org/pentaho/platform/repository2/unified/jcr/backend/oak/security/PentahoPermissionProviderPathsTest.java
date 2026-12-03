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

package org.pentaho.platform.repository2.unified.jcr.backend.oak.security;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.util.Map;

import org.junit.Test;

/** CWBA-125 review of #20: the path checks without PathUtils, and the bounded per-snapshot caches. */
public class PentahoPermissionProviderPathsTest {

  @Test
  public void readAndDeniedPathsMatchWholeSegmentsOnly() {
    assertTrue( PentahoPermissionProvider.isReadPath( "/jcr:system/jcr:nodeTypes" ) );
    assertTrue( PentahoPermissionProvider.isReadPath( "/jcr:system/jcr:nodeTypes/nt:file" ) );
    assertFalse( PentahoPermissionProvider.isReadPath( "/jcr:system/jcr:nodeTypesX" ) );
    assertFalse( PentahoPermissionProvider.isReadPath( "/jcr:system" ) );
    assertFalse( PentahoPermissionProvider.isReadPath( "/" ) );

    assertTrue( PentahoPermissionProvider.isDenied( "/oak:index" ) );
    assertTrue( PentahoPermissionProvider.isDenied( "/oak:index/uuid" ) );
    assertTrue( PentahoPermissionProvider.isDenied( "/jcr:system/rep:permissionStore/default/everyone" ) );
    assertFalse( "a sibling with a longer name", PentahoPermissionProvider.isDenied( "/oak:indexes" ) );
    assertFalse( PentahoPermissionProvider.isDenied( "/public/oak:index" ) );
  }

  @Test
  public void theCachesKeepTheMostRecentlyUsedPathsUpToTheLimit() {
    Map<String, Long> cache = PentahoPermissionProvider.boundedCache();
    for ( int i = 0; i < PentahoPermissionProvider.CACHE_LIMIT; i++ ) {
      cache.put( "/p" + i, (long) i );
    }
    cache.get( "/p0" ); // used again: stays
    cache.put( "/new", 1L );
    assertEquals( PentahoPermissionProvider.CACHE_LIMIT, cache.size() );
    assertTrue( cache.containsKey( "/p0" ) );
    assertFalse( "the least recently used went", cache.containsKey( "/p1" ) );
    assertTrue( cache.containsKey( "/new" ) );
  }
}
