/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.platform.util;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class ServerFolderDenyListTest {

  @Rule public TemporaryFolder tmp = new TemporaryFolder();

  @Test
  public void aPathInsideADeniedFolderIsHitAndOneBesideItIsNot() throws Exception {
    Path server = tmp.newFolder( "pentaho-server" ).toPath().toRealPath();
    Path data = tmp.newFolder( "data" ).toPath().toRealPath();
    ServerFolderDenyList deny = new ServerFolderDenyList( List.of( server ) );
    assertEquals( server, deny.hit( server.resolve( "tomcat/conf" ) ) );
    assertTrue( deny.denies( server ) );
    assertFalse( deny.denies( data ) );
    assertNull( deny.overlap( data.resolve( "sales" ) ) );
  }

  @Test
  public void overlapAlsoFindsADeniedFolderThatAPathContains() throws Exception {
    Path opt = tmp.newFolder( "opt" ).toPath().toRealPath();
    Path server = Files.createDirectories( opt.resolve( "pentaho/server" ) );
    ServerFolderDenyList deny = new ServerFolderDenyList( List.of( server ) );
    assertNull( "the file browser's rule: /opt itself isn't inside the server", deny.hit( opt ) );
    assertEquals( "but it contains the server", server, deny.overlap( opt ) );
    assertEquals( server, deny.overlap( server.resolve( "x" ) ) );
  }

  @Test
  public void aSymbolicLinkCantHideADeniedFolder() throws Exception {
    Path server = tmp.newFolder( "server" ).toPath().toRealPath();
    Path link = Files.createSymbolicLink( tmp.getRoot().toPath().resolve( "innocent" ), server );
    ServerFolderDenyList deny = new ServerFolderDenyList( List.of( server ) );
    assertEquals( server, deny.overlap( ServerFolderDenyList.canonical( link ) ) );
    // and a denied folder given through a link is kept as its real path
    assertEquals( List.of( server ), new ServerFolderDenyList( List.of( link ) ).paths() );
  }

  @Test
  public void aFolderThatDoesntExistYetIsCanonicalThroughItsExistingParent() throws Exception {
    Path base = tmp.newFolder( "base" ).toPath().toRealPath();
    Path link = Files.createSymbolicLink( tmp.getRoot().toPath().resolve( "via" ), base );
    assertEquals( base.resolve( "not/yet" ), ServerFolderDenyList.canonical( link.resolve( "not/yet" ) ) );
  }

  @Test
  public void theServersFoldersComeFromPentahoSolutions() throws Exception {
    Path install = tmp.newFolder( "pentaho-server" ).toPath().toRealPath();
    Path solutions = Files.createDirectories( install.resolve( "pentaho-solutions/system" ) ).getParent();
    ServerFolderDenyList deny = ServerFolderDenyList.forServer( solutions.toString() );
    assertTrue( deny.paths().contains( install ) );
    assertTrue( deny.paths().contains( solutions ) );
    assertTrue( deny.paths().contains( solutions.resolve( "system" ) ) );
    assertTrue( deny.paths().contains( install.resolve( "tomcat" ) ) );
  }

  /** CWBA-1285: with no solution path yet, the server's list isn't built partial: it refuses. */
  @org.junit.Test
  public void withoutASolutionPathTheServersListRefusesInsteadOfBeingPartial() {
    com.crosswalkdata.platform.access.PlatformAccess.install( new com.crosswalkdata.platform.access.MapBridge() );
    try {
      IllegalStateException e = org.junit.Assert.assertThrows( IllegalStateException.class, ServerFolderDenyList::forServer );
      org.junit.Assert.assertTrue( e.getMessage(), e.getMessage().contains( "no solution path" ) );
    } finally {
      com.crosswalkdata.platform.access.PlatformAccess.reset();
    }
  }
}
