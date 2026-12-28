/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.platform.web;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;

/** CWBA-1230: plugin files are revalidated by ETag. */
public class PluginFileCachingTest {

  @Test
  public void theTagFollowsTheBytes() {
    String a = PluginFileCaching.etag( "console.log('1.0.0')" );
    assertEquals( a, PluginFileCaching.etag( "console.log('1.0.0')" ) );
    assertNotEquals( a, PluginFileCaching.etag( "console.log('1.1.0')" ) );
    assertTrue( a, a.matches( "^\"[0-9a-f]{32}\"$" ) );
  }

  @Test
  public void ifNoneMatchAsBrowsersSendIt() {
    String tag = PluginFileCaching.etag( "x" );
    assertTrue( PluginFileCaching.notModified( tag, tag ) );
    assertTrue( "weak form", PluginFileCaching.notModified( "W/" + tag, tag ) );
    assertTrue( "in a list", PluginFileCaching.notModified( "\"other\", " + tag, tag ) );
    assertTrue( PluginFileCaching.notModified( "*", tag ) );
    assertFalse( PluginFileCaching.notModified( "\"other\"", tag ) );
    assertFalse( PluginFileCaching.notModified( null, tag ) );
    assertFalse( PluginFileCaching.notModified( "", tag ) );
  }

  @Test
  public void aCachedCopyIsHashedOnceAndANewCopyAgain() {
    byte[] v1 = "console.log('1.0.0')".getBytes( java.nio.charset.StandardCharsets.UTF_8 );
    int[] hashed = { 0 };
    java.util.function.Supplier<byte[]> read = () -> {
      hashed[ 0 ]++;
      return v1;
    };
    String tag = PluginFileCaching.etag( v1, read );
    for ( int i = 0; i < 100; i++ ) {
      assertEquals( tag, PluginFileCaching.etag( v1, read ) );
    }
    assertEquals( 1, hashed[ 0 ] );
    assertEquals( PluginFileCaching.etag( v1 ), tag );

    // after an upgrade the server reads the file again: a new copy, its own tag
    byte[] v2 = "console.log('1.1.0')".getBytes( java.nio.charset.StandardCharsets.UTF_8 );
    assertNotEquals( tag, PluginFileCaching.etag( v2, () -> v2 ) );
  }
}
