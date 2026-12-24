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

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.pentaho.helix.plugins.sign.TrustedKeys;
import org.pentaho.helix.plugins.stage.Applier;

import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPair;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.stream.Stream;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class PluginStartupTest {

  @Rule
  public TemporaryFolder tmp = new TemporaryFolder();

  static final Clock CLOCK = Clock.fixed( Instant.parse( "2026-12-22T10:00:00Z" ), ZoneOffset.UTC );

  Path system;
  Path uploads;
  PluginManagerFolders folders;
  KeyPair key;
  PluginStager stager;

  @Before
  public void setUp() throws Exception {
    system = tmp.newFolder( "system" ).toPath();
    uploads = tmp.newFolder( "uploads" ).toPath();
    folders = new PluginManagerFolders( system );
    key = TestHpk.newKey();
    Files.createDirectories( folders.root() );
    Files.writeString( folders.trustedKeys(), TestHpk.trustedKeysJson( "test-key", key ) );
    Files.writeString( folders.provides(), "{\"schema\":1,\"product\":\"helix-server\",\"helix\":\"1.0.0\","
      + "\"platform\":\"11.1.0.0\",\"kettle\":\"11.1.0.0\",\"libraries\":[]}" );
    stager = new PluginStager( folders, TrustedKeys.read( folders.trustedKeys() ), false, CLOCK );
  }

  void stage( String id, String version, PluginStager.Action action ) throws Exception {
    TestHpk p = TestHpk.server( id, version ).signedBy( key );
    stager.stage( p.write( uploads ), p.fileName(), action, "admin", "upload:" + p.fileName() );
  }

  @Test
  public void aStagedInstallIsInPlaceAfterTheNextStart() throws Exception {
    stage( "sales", "1.0.0", PluginStager.Action.INSTALL );
    List<Applier.Result> results = PluginStartup.apply( system, CLOCK );
    assertEquals( 1, results.size() );
    assertEquals( Applier.Outcome.APPLIED, results.get( 0 ).outcome() );
    assertTrue( Files.isRegularFile( system.resolve( "sales/plugin.xml" ) ) );
    assertTrue( Files.isRegularFile( folders.manifest( "sales" ) ) );
    assertFalse( Files.exists( folders.action( "sales" ) ) );
    InstalledPlugin listed = new PluginInventory( system, () -> List.of( "sales" ), List::of ).list().get( 0 );
    assertFalse( listed.builtIn() );
    assertEquals( "1.0.0", listed.version() );
    assertEquals( "admin", listed.installedBy() );
    assertEquals( InstalledPlugin.Status.RUNNING, listed.status() );
  }

  @Test
  public void anUpgradeKeepsThePreviousVersion() throws Exception {
    stage( "sales", "1.0.0", PluginStager.Action.INSTALL );
    PluginStartup.apply( system, CLOCK );
    stage( "sales", "1.1.0", PluginStager.Action.UPGRADE );
    PluginStartup.apply( system, CLOCK );
    assertEquals( "jar bytes 1.1.0", Files.readString( system.resolve( "sales/lib/sales.jar" ) ) );
    assertEquals( "jar bytes 1.0.0", Files.readString( folders.previous().resolve( "sales/lib/sales.jar" ) ) );
  }

  @Test
  public void nothingStagedMeansNothingDone() throws Exception {
    assertEquals( List.of(), PluginStartup.apply( system, CLOCK ) );
  }

  private InstalledPlugin listed( String id ) throws Exception {
    return new PluginInventory( system, () -> List.of( id ), List::of ).list().stream()
      .filter( p -> p.id().equals( id ) ).findFirst().orElseThrow();
  }

  /** CWBA-841: the list says which version Roll back puts back. */
  @Test
  public void theKeptVersionIsNamed() throws Exception {
    stage( "sales", "1.0.0", PluginStager.Action.INSTALL );
    PluginStartup.apply( system, CLOCK );
    InstalledPlugin first = listed( "sales" );
    assertFalse( first.canRollBack() );
    assertEquals( null, first.previousVersion() );

    stage( "sales", "1.1.0", PluginStager.Action.UPGRADE );
    PluginStartup.apply( system, CLOCK );
    InstalledPlugin p = listed( "sales" );
    assertTrue( p.canRollBack() );
    assertEquals( "1.0.0", p.previousVersion() );
    assertFalse( p.previousFailed() );
  }

  /** CWBA-841: after rolling back a failed upgrade, the kept copy is the version that failed; the list says so. */
  @Test
  public void aKeptVersionThatFailedToLoadIsFlagged() throws Exception {
    stage( "sales", "1.0.0", PluginStager.Action.INSTALL );
    PluginStartup.apply( system, CLOCK );
    stage( "sales", "1.1.0", PluginStager.Action.UPGRADE );
    PluginStartup.apply( system, CLOCK );
    PluginStartup.checkHealth( system, List.of(), CLOCK ); // 1.1.0 didn't load
    new org.pentaho.helix.plugins.stage.Stager( org.pentaho.helix.plugins.stage.Layout.server( system ), CLOCK )
      .stageRollback( "sales", "admin" );
    PluginStartup.apply( system, CLOCK );
    InstalledPlugin p = listed( "sales" );
    assertEquals( "1.0.0", p.version() );
    assertEquals( "1.1.0", p.previousVersion() );
    assertTrue( p.previousFailed() );
    assertTrue( "still offered, with a warning", p.canRollBack() );
  }

  /** CWBA-841: removed and installed again, the kept copy is the same version: nothing to roll back to. */
  @Test
  public void noRollBackToTheSameVersion() throws Exception {
    stage( "sales", "1.0.0", PluginStager.Action.INSTALL );
    PluginStartup.apply( system, CLOCK );
    PluginParts.stageRemove( system, "sales", false, "admin", CLOCK );
    PluginStartup.apply( system, CLOCK );
    stage( "sales", "1.0.0", PluginStager.Action.INSTALL );
    PluginStartup.apply( system, CLOCK );
    InstalledPlugin p = listed( "sales" );
    assertEquals( "1.0.0", p.version() );
    assertFalse( p.canRollBack() );
    assertEquals( null, p.previousVersion() );
    assertFalse( p.previousFailed() );
  }

  /** CWBA-839: a change that can't be applied is undone, and stays listed until dismissed or applied later. */
  @Test
  public void aChangeThatCouldNotBeAppliedIsListedUntilDismissed() throws Exception {
    stage( "sales", "1.0.0", PluginStager.Action.INSTALL );
    Files.createDirectories( system.resolve( "sales" ) ); // something is in the way
    Files.writeString( system.resolve( "sales/by-hand.txt" ), "kept" );
    List<Applier.Result> results = PluginStartup.apply( system, CLOCK );
    assertEquals( Applier.Outcome.FAILED, results.get( 0 ).outcome() );
    assertEquals( "kept", Files.readString( system.resolve( "sales/by-hand.txt" ) ) );

    List<FailedChanges.Failed> failed = FailedChanges.list( system );
    assertEquals( 1, failed.size() );
    FailedChanges.Failed f = failed.get( 0 );
    assertEquals( "sales", f.id() );
    assertEquals( "1.0.0", f.version() );
    assertEquals( "install", f.action() );
    assertEquals( "server", f.part() );
    assertEquals( "2026-12-22T10:00:00Z", f.at() );
    assertTrue( f.message(), f.message() != null && !f.message().isBlank() );
    assertEquals( failed, new PluginInventory( system, List::of, List::of ).failedChanges() );

    assertFalse( "only a listed one can be dismissed", FailedChanges.dismiss( system, "other", "admin", CLOCK ) );
    assertTrue( FailedChanges.dismiss( system, "sales", "admin", CLOCK ) );
    assertEquals( List.of(), FailedChanges.list( system ) );
    assertFalse( FailedChanges.dismiss( system, "sales", "admin", CLOCK ) );
  }

  @Test
  public void aLaterApplyOfTheSamePluginEndsItsFailedChange() throws Exception {
    stage( "sales", "1.0.0", PluginStager.Action.INSTALL );
    Files.createDirectories( system.resolve( "sales" ) );
    PluginStartup.apply( system, CLOCK );
    assertEquals( 1, FailedChanges.list( system ).size() );

    Files.delete( system.resolve( "sales" ) );
    stage( "sales", "1.0.0", PluginStager.Action.INSTALL );
    PluginStartup.apply( system, CLOCK );
    assertTrue( Files.isRegularFile( system.resolve( "sales/plugin.xml" ) ) );
    assertEquals( List.of(), FailedChanges.list( system ) );
  }

  @Test
  public void aStateFileThatCantBeReadListsNothing() throws Exception {
    Files.writeString( folders.state(), "{ not json" );
    assertEquals( List.of(), FailedChanges.list( system ) );
  }

  @Test
  public void aPluginThatDidNotLoadIsRecordedAsFailed() throws Exception {
    stage( "sales", "1.0.0", PluginStager.Action.INSTALL );
    stage( "other", "1.0.0", PluginStager.Action.INSTALL );
    PluginStartup.apply( system, CLOCK );
    assertEquals( List.of( "sales" ), PluginStartup.checkHealth( system, List.of( "other" ), CLOCK ) );
    JsonNode history = new ObjectMapper().readTree( folders.state().toFile() ).get( "history" );
    JsonNode last = history.get( history.size() - 1 );
    assertEquals( "health-failed", last.get( "action" ).asText() );
    assertEquals( "sales", last.get( "id" ).asText() );
    // checked once per start
    assertEquals( List.of(), PluginStartup.checkHealth( system, List.of(), CLOCK ) );
  }

  @Test
  public void rollBackAfterAWorkingUpgradePutsThePreviousVersionBack() throws Exception {
    stage( "sales", "1.0.0", PluginStager.Action.INSTALL );
    PluginStartup.apply( system, CLOCK );
    stage( "sales", "1.1.0", PluginStager.Action.UPGRADE );
    PluginStartup.apply( system, CLOCK );
    new org.pentaho.helix.plugins.stage.Stager( org.pentaho.helix.plugins.stage.Layout.server( system ), CLOCK )
      .stageRollback( "sales", "admin" );
    assertEquals( InstalledPlugin.Status.RESTART_NEEDED,
      new PluginInventory( system, () -> List.of( "sales" ), List::of ).list().get( 0 ).status() );
    PluginStartup.apply( system, CLOCK );
    assertEquals( "jar bytes 1.0.0", Files.readString( system.resolve( "sales/lib/sales.jar" ) ) );
    assertEquals( "1.0.0", new PluginInventory( system, () -> List.of( "sales" ), List::of ).list().get( 0 ).version() );
  }

  @Test
  public void aFailedUpgradeRollsBackByItselfOnlyWhenSetUp() throws Exception {
    stage( "sales", "1.0.0", PluginStager.Action.INSTALL );
    PluginStartup.apply( system, CLOCK );
    stage( "sales", "1.1.0", PluginStager.Action.UPGRADE );
    PluginStartup.apply( system, CLOCK );
    PluginStartup.checkHealth( system, List.of(), CLOCK );
    assertFalse( "off by default", Files.exists( folders.action( "sales" ) ) );

    Files.writeString( folders.settings(), "auto-rollback=true\n" );
    stage( "sales", "1.2.0", PluginStager.Action.UPGRADE );
    PluginStartup.apply( system, CLOCK );
    PluginStartup.checkHealth( system, List.of(), CLOCK );
    JsonNode a = new ObjectMapper().readTree( folders.action( "sales" ).toFile() );
    assertEquals( "rollback", a.get( "action" ).asText() );
    assertEquals( PluginStartup.AUTO_ROLLBACK_USER, a.get( "stagedBy" ).asText() );
    PluginStartup.apply( system, CLOCK );
    assertEquals( "jar bytes 1.1.0", Files.readString( system.resolve( "sales/lib/sales.jar" ) ) );
  }

  @Test
  public void aFailedInstallIsNotRolledBack() throws Exception {
    Files.writeString( folders.settings(), "auto-rollback=true\n" );
    stage( "sales", "1.0.0", PluginStager.Action.INSTALL );
    PluginStartup.apply( system, CLOCK );
    assertEquals( List.of( "sales" ), PluginStartup.checkHealth( system, List.of(), CLOCK ) );
    assertFalse( Files.exists( folders.action( "sales" ) ) );
  }

  @Test
  public void withoutAPluginManagerFolderNothingIsReadOrWritten() throws Exception {
    Path bare = tmp.newFolder( "bare-system" ).toPath();
    Path cda = Files.createDirectories( bare.resolve( "cda" ) );
    Files.writeString( cda.resolve( "plugin.xml" ), "<plugin name=\"cda\"/>" );
    Path marked = Files.createDirectories( bare.resolve( "old-plugin" ) );
    Files.writeString( marked.resolve( ".plugin-manager-delete" ), "" );
    assertEquals( List.of(), PluginStartup.apply( bare, CLOCK ) );
    assertEquals( List.of(), PluginStartup.checkHealth( bare, List.of(), CLOCK ) );
    try ( Stream<Path> kids = Files.list( bare ) ) {
      assertEquals( List.of( "cda", "old-plugin" ), kids.map( p -> p.getFileName().toString() ).sorted().toList() );
    }
    assertTrue( Files.exists( marked.resolve( ".plugin-manager-delete" ) ) );
  }
}
