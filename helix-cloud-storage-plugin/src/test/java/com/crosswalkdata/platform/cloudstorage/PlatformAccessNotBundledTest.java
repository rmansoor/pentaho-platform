/* SPDX-FileCopyrightText: 2027 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.platform.cloudstorage;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;

import com.crosswalkdata.platform.access.PlatformAccess;
import org.junit.Test;

/**
 * CWBA-1288: the platform accessor ships once, in the server's WEB-INF/lib. This plugin must never carry its classes:
 * a plugin with its own class loader would get a second PlatformBridge class, and no bridge. The pom's enforcer rule
 * keeps the jar out of the plugin zip; this test keeps the classes out of the plugin's own jar.
 */
public class PlatformAccessNotBundledTest {

  @Test
  public void theAccessorComesFromTheServersJarNotFromThisPlugin() throws Exception {
    Path classes = Path.of( CloudStorageRegistrar.class.getProtectionDomain().getCodeSource().getLocation().toURI() );
    assertTrue( String.valueOf( classes ), Files.isDirectory( classes ) || Files.isRegularFile( classes ) );
    if ( Files.isDirectory( classes ) ) {
      assertFalse( "the plugin's own classes hold the platform accessor",
        Files.exists( classes.resolve( "com/crosswalkdata/platform/access" ) ) );
    }
    String accessorJar = PlatformAccess.class.getProtectionDomain().getCodeSource().getLocation().getPath();
    assertTrue( accessorJar, accessorJar.matches( ".*/platform-access-[^/]*\\.jar" )
      || accessorJar.matches( ".*/platform-access/target/classes/?" ) );
  }
}
