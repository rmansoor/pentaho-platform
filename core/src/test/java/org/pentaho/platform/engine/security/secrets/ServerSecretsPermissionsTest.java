/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package org.pentaho.platform.engine.security.secrets;

import org.junit.Assume;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;

/** The key for stored secrets is owner-only: when made, and when a key made before is first read. */
public class ServerSecretsPermissionsTest {
  @Rule
  public TemporaryFolder folder = new TemporaryFolder();
  private Path dir;
  private Path key;

  @Before
  public void setUp() {
    Assume.assumeTrue( folder.getRoot().toPath().getFileSystem().supportedFileAttributeViews().contains( "posix" ) );
    dir = folder.getRoot().toPath().resolve( "system/keys" );
    key = dir.resolve( "secrets.key" );
  }

  private static String perms( Path p ) throws Exception {
    return PosixFilePermissions.toString( Files.getPosixFilePermissions( p ) );
  }

  @Test
  public void aNewKeyAndTheFolderMadeForItAreOwnerOnly() throws Exception {
    String sealed = new ServerSecrets( () -> key ).seal( "x", "c" );
    assertEquals( "x", new ServerSecrets( () -> key ).unseal( sealed, "c" ) );
    assertEquals( "rw-------", perms( key ) );
    assertEquals( "rwx------", perms( dir ) );
  }

  @Test
  public void anExistingFolderIsLeftAsItIs() throws Exception {
    Files.createDirectories( dir );
    Files.setPosixFilePermissions( dir, PosixFilePermissions.fromString( "rwxr-xr-x" ) );
    new ServerSecrets( () -> key ).seal( "x", "c" );
    assertEquals( "rw-------", perms( key ) );
    assertEquals( "rwxr-xr-x", perms( dir ) );
  }

  @Test
  public void aKeyMadeBeforeIsTightenedWhenFirstReadAndStaysTheSame() throws Exception {
    String sealed = new ServerSecrets( () -> key ).seal( "x", "c" );
    byte[] before = Files.readAllBytes( key );
    Files.setPosixFilePermissions( key, PosixFilePermissions.fromString( "rw-r--r--" ) );

    assertEquals( "x", new ServerSecrets( () -> key ).unseal( sealed, "c" ) );

    assertEquals( "rw-------", perms( key ) );
    assertArrayEquals( before, Files.readAllBytes( key ) );
  }

  @Test
  public void tighteningNoKeyDoesNothing() {
    ServerSecrets.tighten( key );
    assertFalse( Files.exists( key ) );
  }
}
