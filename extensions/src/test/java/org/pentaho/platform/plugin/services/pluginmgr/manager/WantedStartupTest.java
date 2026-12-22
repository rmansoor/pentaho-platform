/*! ******************************************************************************
 *
 * Pentaho
 *
 * Copyright (C) 2026 by Pentaho Canada Inc. : http://www.pentaho.com
 *
 * Use of this software is governed by the Business Source License included
 * in the LICENSE.TXT file.
 *
 * Change Date: 2030-06-15
 ******************************************************************************/

package org.pentaho.platform.plugin.services.pluginmgr.manager;

import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.pentaho.helix.plugins.stage.Applier;

import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPair;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/** plugins.yaml at start-up (CWBA-566). */
public class WantedStartupTest {

  @Rule
  public TemporaryFolder tmp = new TemporaryFolder();

  static final Clock CLOCK = Clock.fixed( Instant.parse( "2026-12-22T10:00:00Z" ), ZoneOffset.UTC );

  Path system;
  Path packages;
  PluginManagerFolders folders;
  KeyPair key;

  @Before
  public void setUp() throws Exception {
    system = tmp.newFolder( "system" ).toPath();
    packages = tmp.newFolder( "packages" ).toPath();
    folders = new PluginManagerFolders( system );
    key = TestHpk.newKey();
    Files.createDirectories( folders.root() );
    Files.writeString( folders.trustedKeys(), TestHpk.trustedKeysJson( "test-key", key ) );
    Files.writeString( folders.provides(), "{\"schema\":1,\"product\":\"helix-server\",\"helix\":\"1.0.0\","
      + "\"platform\":\"11.1.0.0\",\"kettle\":\"11.1.0.0\",\"libraries\":[]}" );
  }

  void pkg( String id, String version, boolean signed ) throws Exception {
    TestHpk p = TestHpk.server( id, version );
    ( signed ? p.signedBy( key ) : p ).write( packages );
  }

  void wanted( String yaml ) throws Exception {
    Files.writeString( system.resolve( WantedStartup.FILE ), "packages: " + packages + "\n" + yaml );
  }

  static String installedVersion( Path system, String id ) throws Exception {
    return new PluginInventory( system, () -> List.of( id ), List::of ).list().stream()
      .filter( p -> p.id().equals( id ) ).map( InstalledPlugin::version ).findFirst().orElse( null );
  }

  @SuppressWarnings( "unchecked" )
  List<Map<String, Object>> reportSteps() {
    return (List<Map<String, Object>>) WantedStartup.lastReport( system ).orElseThrow().get( "steps" );
  }

  @Test
  public void theWantedPluginsAreInstalledAndUpgradedInTheSameStart() throws Exception {
    pkg( "sales", "1.0.0", true );
    wanted( "plugins:\n  sales: 1.0.x\n" );
    List<Applier.Result> results = PluginStartup.apply( system, CLOCK );
    assertEquals( 1, results.size() );
    assertEquals( "1.0.0", installedVersion( system, "sales" ) );

    pkg( "sales", "1.1.0", true );
    wanted( "plugins:\n  sales: 1.1.x\n" );
    PluginStartup.apply( system, CLOCK );
    assertEquals( "1.1.0", installedVersion( system, "sales" ) );
    assertEquals( "upgrade", reportSteps().get( 0 ).get( "kind" ) );
    assertTrue( "nothing is done when all is in place", PluginStartup.apply( system, CLOCK ).isEmpty() );
    assertEquals( "keep", reportSteps().get( 0 ).get( "kind" ) );
  }

  @Test
  public void aRefusedPackageOrABadFileIsReportedAndTheRestGoesAhead() throws Exception {
    pkg( "sales", "1.0.0", false );
    pkg( "hr", "1.0.0", true );
    wanted( "plugins:\n  sales: '*'\n  hr: '*'\n  missing: '*'\n" );
    PluginStartup.apply( system, CLOCK );
    assertEquals( "1.0.0", installedVersion( system, "hr" ) );
    assertFalse( Files.exists( system.resolve( "sales" ) ) );
    List<Map<String, Object>> steps = reportSteps();
    assertEquals( List.of( "install hr", "problem missing", "problem sales" ),
      steps.stream().map( s -> s.get( "kind" ) + " " + s.get( "id" ) ).toList() );
    assertTrue( String.valueOf( steps.get( 2 ).get( "message" ) ).toLowerCase().contains( "sign" ) );

    Files.writeString( system.resolve( WantedStartup.FILE ), "plugin:\n  hr: '*'\n" );
    PluginStartup.apply( system, CLOCK );
    assertTrue( String.valueOf( WantedStartup.lastReport( system ).orElseThrow().get( "error" ) )
      .contains( "unknown key 'plugin'" ) );
    assertEquals( "1.0.0", installedVersion( system, "hr" ) );
  }

  @Test
  public void removeOthersIsOffByDefault() throws Exception {
    pkg( "sales", "1.0.0", true );
    pkg( "hr", "1.0.0", true );
    wanted( "plugins:\n  sales: '*'\n  hr: '*'\n" );
    PluginStartup.apply( system, CLOCK );
    wanted( "plugins:\n  sales: '*'\n" );
    PluginStartup.apply( system, CLOCK );
    assertEquals( "1.0.0", installedVersion( system, "hr" ) );
    wanted( "plugins:\n  sales: '*'\nremove-others: true\n" );
    PluginStartup.apply( system, CLOCK );
    assertFalse( Files.exists( system.resolve( "hr" ) ) );
    assertEquals( "1.0.0", installedVersion( system, "sales" ) );
  }

  @Test
  public void withoutAFileNothingIsReadOrWritten() throws Exception {
    PluginStartup.apply( system, CLOCK );
    assertFalse( WantedStartup.lastReport( system ).isPresent() );
    assertEquals( system.resolve( "plugins.yaml" ), WantedStartup.file( system, Map.of() ) );
    assertEquals( Path.of( "/etc/helix/plugins.yaml" ), WantedStartup.file( system,
      Map.of( WantedStartup.ENV, "/etc/helix/plugins.yaml" ) ) );
  }
}
