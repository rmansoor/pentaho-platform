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
import org.pentaho.helix.plugins.PackageRefusedException;
import org.pentaho.helix.plugins.Refusal.Reason;
import org.pentaho.helix.plugins.pkg.Limits;
import org.pentaho.helix.plugins.sign.TrustedKeys;
import org.pentaho.helix.plugins.stage.Applier;
import org.pentaho.helix.plugins.stage.Layout;

import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPair;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

/** CWBA-589: a package's pdi/ part goes into the server's Kettle plugins folder, and comes out with the rest. */
public class PluginPartsTest {

  @Rule
  public TemporaryFolder tmp = new TemporaryFolder();

  static final Clock CLOCK = Clock.fixed( Instant.parse( "2026-12-22T10:00:00Z" ), ZoneOffset.UTC );

  Path system;
  Path kettle;
  Path uploads;
  PluginManagerFolders folders;
  KeyPair key;
  PluginStager stager;

  @Before
  public void setUp() throws Exception {
    system = tmp.newFolder( "system" ).toPath();
    kettle = system.resolve( "kettle/plugins" );
    uploads = tmp.newFolder( "uploads" ).toPath();
    folders = new PluginManagerFolders( system );
    key = TestHpk.newKey();
    Files.createDirectories( folders.root() );
    Files.writeString( folders.trustedKeys(), TestHpk.trustedKeysJson( "test-key", key ) );
    Files.writeString( folders.provides(), "{\"schema\":1,\"product\":\"helix-server\",\"helix\":\"1.0.0\","
      + "\"platform\":\"11.1.0.0\",\"kettle\":\"11.1.0.0\",\"libraries\":[]}" );
    stager = new PluginStager( folders, TrustedKeys.read( folders.trustedKeys() ), false, Limits.DEFAULT, CLOCK );
  }

  PluginStager.Staged stage( TestHpk p, PluginStager.Action action ) throws Exception {
    TestHpk signed = p.signedBy( key );
    return stager.stage( signed.write( uploads ), signed.fileName(), action, "admin", "upload:" + signed.fileName() );
  }

  List<Applier.Result> start() {
    return PluginStartup.apply( system, CLOCK );
  }

  InstalledPlugin listed( String id ) throws Exception {
    return new PluginInventory( system, List::of, List::of ).list().stream().filter( p -> p.id().equals( id ) )
      .findFirst().orElseThrow();
  }

  @Test
  public void aPdiPackageGoesIntoTheServersKettlePluginsAtTheNextStart() throws Exception {
    stage( TestHpk.pdi( "steps", "1.0.0", false ), PluginStager.Action.INSTALL );
    // staged in the Kettle folder's own manager folder; nothing in system/ or Kettle's plugins changes yet
    assertTrue( Files.exists( kettle.resolve( ".plugin-manager/pending/steps.json" ) ) );
    assertFalse( Files.exists( folders.action( "steps" ) ) );
    assertFalse( Files.exists( kettle.resolve( "steps" ) ) );
    // Kettle skips the manager's own folder when it looks for plugins
    assertTrue( Files.exists( kettle.resolve( ".plugin-manager/" + Layout.KETTLE_IGNORE ) ) );
    assertEquals( "restart-needed", listed( "steps" ).status().json() );
    assertTrue( new PluginInventory( system, List::of, List::of ).restartNeeded() );

    List<Applier.Result> results = start();
    assertEquals( 1, results.size() );
    assertEquals( Applier.Outcome.APPLIED, results.get( 0 ).outcome() );
    assertEquals( "step jar bytes 1.0.0", Files.readString( kettle.resolve( "steps/steps-steps.jar" ) ) );
    assertFalse( Files.exists( system.resolve( "steps" ) ) );

    InstalledPlugin p = listed( "steps" );
    assertEquals( "pdi", p.kind() );
    assertEquals( "1.0.0", p.version() );
    assertEquals( "running", p.status().json() );
    assertFalse( p.builtIn() );
    assertFalse( new PluginInventory( system, List::of, List::of ).restartNeeded() );
  }

  @Test
  public void aBothPackagePutsEachPartInItsPlace() throws Exception {
    stage( TestHpk.pdi( "pipelines", "1.0.0", true ), PluginStager.Action.INSTALL );
    assertTrue( Files.exists( folders.action( "pipelines" ) ) );
    assertTrue( Files.exists( kettle.resolve( ".plugin-manager/pending/pipelines.json" ) ) );
    assertEquals( 1, new PluginInventory( system, List::of, List::of ).pendingChanges().size() );

    assertEquals( 2, start().size() );
    assertTrue( Files.isRegularFile( system.resolve( "pipelines/plugin.xml" ) ) );
    assertTrue( Files.isRegularFile( kettle.resolve( "pipelines/pipelines-steps.jar" ) ) );
    // only the server part registers with the platform, so only it is checked after the plugins load
    assertEquals( List.of(), PluginStartup.checkHealth( system, List.of( "pipelines" ), CLOCK ) );
  }

  @Test
  public void anUpgradeReplacesBothPartsAndRollBackPutsBothBack() throws Exception {
    stage( TestHpk.pdi( "pipelines", "1.0.0", true ), PluginStager.Action.INSTALL );
    start();
    stage( TestHpk.pdi( "pipelines", "1.1.0", true ), PluginStager.Action.UPGRADE );
    start();
    assertEquals( "step jar bytes 1.1.0", Files.readString( kettle.resolve( "pipelines/pipelines-steps.jar" ) ) );
    assertEquals( "jar bytes 1.1.0", Files.readString( system.resolve( "pipelines/lib/pipelines.jar" ) ) );
    assertTrue( listed( "pipelines" ).canRollBack() );

    PluginParts.stageRollback( system, "pipelines", "admin", CLOCK );
    start();
    assertEquals( "step jar bytes 1.0.0", Files.readString( kettle.resolve( "pipelines/pipelines-steps.jar" ) ) );
    assertEquals( "jar bytes 1.0.0", Files.readString( system.resolve( "pipelines/lib/pipelines.jar" ) ) );
  }

  @Test
  public void anUpgradeOfAPdiPluginChecksTheVersionInTheKettleFolder() throws Exception {
    stage( TestHpk.pdi( "steps", "1.1.0", false ), PluginStager.Action.INSTALL );
    start();
    PackageRefusedException e = assertThrows( PackageRefusedException.class,
      () -> stage( TestHpk.pdi( "steps", "1.1.0", false ), PluginStager.Action.UPGRADE ) );
    assertEquals( Reason.CLASH, e.refusals().get( 0 ).reason() );
    e = assertThrows( PackageRefusedException.class,
      () -> stage( TestHpk.pdi( "steps", "1.0.0", false ), PluginStager.Action.UPGRADE ) );
    assertEquals( Reason.CLASH, e.refusals().get( 0 ).reason() );
    e = assertThrows( PackageRefusedException.class,
      () -> stage( TestHpk.pdi( "steps", "1.2.0", false ), PluginStager.Action.INSTALL ) );
    assertEquals( Reason.CLASH, e.refusals().get( 0 ).reason() );
    assertEquals( "upgrade", stage( TestHpk.pdi( "steps", "1.2.0", false ), PluginStager.Action.UPGRADE ).action().json() );
  }

  @Test
  public void removeTakesOutBothPartsAndKeepsThemForRollBack() throws Exception {
    stage( TestHpk.pdi( "pipelines", "1.0.0", true ), PluginStager.Action.INSTALL );
    start();
    PluginParts.stageRemove( system, "pipelines", false, "admin", CLOCK );
    assertEquals( "restart-needed", listed( "pipelines" ).status().json() );
    start();
    assertFalse( Files.exists( system.resolve( "pipelines" ) ) );
    assertFalse( Files.exists( kettle.resolve( "pipelines" ) ) );
    assertTrue( PluginParts.hasPrevious( system, "pipelines" ) );

    PluginParts.stageRollback( system, "pipelines", "admin", CLOCK );
    start();
    assertTrue( Files.isRegularFile( system.resolve( "pipelines/plugin.xml" ) ) );
    assertTrue( Files.isRegularFile( kettle.resolve( "pipelines/pipelines-steps.jar" ) ) );
  }

  @Test
  public void removeOfAPdiOnlyPluginAndOfOneThatIsNotThere() throws Exception {
    stage( TestHpk.pdi( "steps", "1.0.0", false ), PluginStager.Action.INSTALL );
    start();
    PluginParts.stageRemove( system, "steps", false, "admin", CLOCK );
    start();
    assertFalse( Files.exists( kettle.resolve( "steps" ) ) );
    PackageRefusedException e = assertThrows( PackageRefusedException.class,
      () -> PluginParts.stageRemove( system, "steps", false, "admin", CLOCK ) );
    assertEquals( Reason.MISSING_PLUGIN, e.refusals().get( 0 ).reason() );
  }

  @Test
  public void cancelTakesBackBothParts() throws Exception {
    stage( TestHpk.pdi( "pipelines", "1.0.0", true ), PluginStager.Action.INSTALL );
    assertTrue( PluginParts.cancel( system, "pipelines", "admin", CLOCK ) );
    assertFalse( PluginParts.waiting( system, "pipelines" ) );
    assertFalse( PluginParts.cancel( system, "pipelines", "admin", CLOCK ) );
    assertEquals( List.of(), start() );
  }

  @Test
  public void aKettleFolderThatIsTakenRefusesTheWholePackage() throws Exception {
    // a plugin copied into Kettle's plugins by hand, under the folder the package wants
    Files.createDirectories( kettle.resolve( "pipelines" ) );
    PackageRefusedException e = assertThrows( PackageRefusedException.class,
      () -> stage( TestHpk.pdi( "pipelines", "1.0.0", true ), PluginStager.Action.INSTALL ) );
    assertEquals( Reason.CLASH, e.refusals().get( 0 ).reason() );
    // the server part staged first was taken back: nothing waits anywhere
    assertFalse( PluginParts.waiting( system, "pipelines" ) );
    assertEquals( List.of(), start() );
  }

  @Test
  public void aPdiPackageForAnotherKettleLineIsRefused() throws Exception {
    Files.writeString( folders.provides(), "{\"schema\":1,\"product\":\"helix-server\",\"helix\":\"1.0.0\","
      + "\"platform\":\"11.1.0.0\",\"kettle\":\"10.1.0.0\",\"libraries\":[]}" );
    PackageRefusedException e = assertThrows( PackageRefusedException.class,
      () -> stage( TestHpk.pdi( "steps", "1.0.0", false ), PluginStager.Action.INSTALL ) );
    assertEquals( Reason.KETTLE_LINE, e.refusals().get( 0 ).reason() );
    assertFalse( PluginParts.waiting( system, "steps" ) );
  }
}
