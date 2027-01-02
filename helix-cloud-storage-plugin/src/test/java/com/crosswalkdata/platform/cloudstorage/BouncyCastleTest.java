/* SPDX-FileCopyrightText: 2027 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.platform.cloudstorage;

import io.github.rmansoor.vfs.VfsProvider;
import io.github.rmansoor.vfs.smb.SmbProvider;
import org.junit.Test;

import java.net.URL;
import java.net.URLClassLoader;
import java.util.List;
import java.util.Optional;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/** SMB is offered only with a Bouncy Castle of 1.79 or later on the server (CWBA-1046). */
public class BouncyCastleTest {

  @Test
  public void versionsFrom179AreEnough() {
    for ( String ok : new String[] { "1.79", "1.85", "1.85.2", "BC 1.80", "2.0" } ) {
      assertNull( ok, BouncyCastle.problemOf( ok ) );
    }
    for ( String old : new String[] { "1.78", "1.78.1", "1.70", "0.99" } ) {
      String p = BouncyCastle.problemOf( old );
      assertNotNull( old, p );
      assertTrue( p, p.contains( old ) && p.contains( "1.79 or later" ) );
    }
    assertNotNull( BouncyCastle.problemOf( null ) );
    assertNotNull( BouncyCastle.problemOf( "unknown" ) );
  }

  @Test
  public void theServersCopyIsFound() {
    // the tests run with the webapp's bcprov-jdk15to18, as the plugin does on the server
    assertNull( BouncyCastle.problem( getClass().getClassLoader() ) );
  }

  @Test
  public void withoutBouncyCastleItSaysWhatIsMissing() throws Exception {
    try ( URLClassLoader none = new URLClassLoader( new URL[ 0 ], null ) ) {
      String p = BouncyCastle.problem( none );
      assertTrue( p, p.contains( "isn't on the server" ) && p.contains( "1.79 or later" ) );
    }
  }

  @Test
  public void smbIsOfferedOnlyWhenItCanRun() {
    CloudStorageRegistrarTest.Registry registry = new CloudStorageRegistrarTest.Registry();
    List<VfsProvider> providers = List.of( new MemoryProvider(), new SmbProvider() );

    CloudStorageRegistrar with = new CloudStorageRegistrar( Optional::empty, () -> providers, registry, u -> List.of(),
      "Administrator", CloudStorageRegistrar.SERVER );
    with.register();
    assertEquals( List.of( "mem", "smb" ), with.all().stream().map( VfsProvider::type ).sorted().toList() );
    with.unregister();

    CloudStorageRegistrar without = new CloudStorageRegistrar( Optional::empty, () -> providers, registry, u -> List.of(),
      "Administrator", CloudStorageRegistrar.SERVER );
    without.bouncyCastle = () -> "the server's Bouncy Castle is 1.78";
    without.register();
    assertEquals( List.of( "mem" ), without.all().stream().map( VfsProvider::type ).toList() );
    without.unregister();
  }
}
