/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package org.pentaho.platform.plugin.services.pluginmgr.manager;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.pentaho.helix.plugins.PackageRefusedException;
import org.pentaho.helix.plugins.Refusal.Reason;
import org.pentaho.helix.plugins.sign.TrustedKeys;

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
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

public class PluginStagerTest {

  @Rule
  public TemporaryFolder tmp = new TemporaryFolder();

  static final ObjectMapper JSON = new ObjectMapper();
  static final Clock CLOCK = Clock.fixed( Instant.parse( "2026-12-22T10:00:00Z" ), ZoneOffset.UTC );

  Path system;
  Path uploads;
  PluginManagerFolders folders;
  KeyPair key;
  TrustedKeys trusted;

  @Before
  public void setUp() throws Exception {
    system = tmp.newFolder( "system" ).toPath();
    uploads = tmp.newFolder( "uploads" ).toPath();
    folders = new PluginManagerFolders( system );
    key = TestHpk.newKey();
    Files.createDirectories( folders.root() );
    Files.writeString( folders.trustedKeys(), TestHpk.trustedKeysJson( "test-key", key ) );
    trusted = TrustedKeys.read( folders.trustedKeys() );
    provides( "1.0.0" );
  }

  void provides( String helix ) throws Exception {
    Files.writeString( folders.provides(), "{\"schema\":1,\"product\":\"helix-server\",\"helix\":\"" + helix
      + "\",\"platform\":\"11.1.0.0\",\"kettle\":\"11.1.0.0\",\"libraries\":[]}" );
  }

  PluginStager stager( boolean allowUnsigned ) {
    return new PluginStager( folders, trusted, allowUnsigned, CLOCK );
  }

  PluginStager.Staged stage( TestHpk p, PluginStager.Action action ) throws Exception {
    return stager( false ).stage( p.write( uploads ), p.fileName(), action, "admin", "upload:" + p.fileName() );
  }

  Reason refusal( TestHpk p, PluginStager.Action action, boolean allowUnsigned ) throws Exception {
    Path file = p.write( uploads );
    PackageRefusedException e = assertThrows( PackageRefusedException.class,
      () -> stager( allowUnsigned ).stage( file, p.fileName(), action, "admin", "upload" ) );
    return e.refusals().get( 0 ).reason();
  }

  void installed( String id, String version ) throws Exception {
    Path dir = Files.createDirectories( system.resolve( id ) );
    Files.writeString( dir.resolve( "plugin.xml" ), "<plugin name=\"" + id + "\"/>" );
    Files.createDirectories( folders.manifest( id ).getParent() );
    Files.writeString( folders.manifest( id ), "{\"manifestVersion\":1,\"id\":\"" + id + "\",\"name\":\"" + id
      + "\",\"version\":\"" + version + "\",\"vendor\":\"Test\",\"kind\":\"server\",\"license\":\"none\",\"requires\":{\"helix\":\">=1.0.0\"}}" );
  }

  void assertNothingStaged() throws Exception {
    if ( Files.isDirectory( folders.pending() ) ) {
      try ( Stream<Path> s = Files.list( folders.pending() ) ) {
        assertEquals( List.of(), s.toList() );
      }
    }
  }

  /** A plugin that ships with the server: its folder and its own manifest, not installed by the manager. */
  void builtIn( String id, String permissions ) throws Exception {
    Path dir = Files.createDirectories( system.resolve( id ) );
    Files.writeString( dir.resolve( "plugin.xml" ), "<plugin name=\"" + id + "\"/>" );
    Files.writeString( dir.resolve( "helix-plugin.json" ), "{\"manifestVersion\":1,\"id\":\"" + id + "\",\"name\":\""
      + id + "\",\"version\":\"1.0.0\",\"vendor\":\"Test\",\"kind\":\"server\",\"license\":\"none\","
      + "\"requires\":{\"helix\":\">=1.0.0\"},\"permissions\":[" + permissions + "]}" );
  }

  /** A designer that requires the runtime and guards its API with the runtime's reporting.use. */
  static TestHpk designerUsing( String permission ) {
    return TestHpk.server( "studio-designer", "1.0.0" ).text( "helix-plugin.json", "{\"manifestVersion\":1,"
      + "\"id\":\"studio-designer\",\"name\":\"Designer\",\"version\":\"1.0.0\",\"vendor\":\"Test\",\"kind\":\"server\","
      + "\"license\":\"none\",\"requires\":{\"helix\":\">=1.0.0 <2.0.0\",\"plugins\":[{\"id\":\"runtime\","
      + "\"permissions\":[\"" + permission + "\"]}]},\"provides\":{\"restPaths\":[{\"path\":\"/plugin/studio-designer/api\","
      + "\"guards\":{\"view\":\"" + permission + "\"}}]}}" );
  }

  @Test
  public void aPluginMayRequireABuiltInPluginAndUseItsPermissions() throws Exception {
    // CWBA-1116: the runtime ships with the server; the designer is installed through the manager
    builtIn( "runtime", "{\"id\":\"reporting.use\",\"name\":\"Use reports\"}" );
    stage( designerUsing( "reporting.use" ).signedBy( key ), PluginStager.Action.INSTALL );
  }

  @Test
  public void aRequiredPluginThatDoesntDeclareTheListedPermissionIsRefused() throws Exception {
    builtIn( "runtime", "{\"id\":\"reporting.use\",\"name\":\"Use reports\"}" );
    PackageRefusedException e = assertThrows( PackageRefusedException.class, () -> stage(
      designerUsing( "reporting.design" ).signedBy( key ), PluginStager.Action.INSTALL ) );
    assertEquals( Reason.MISSING_PLUGIN, e.refusals().get( 0 ).reason() );
    assertTrue( e.refusals().get( 0 ).message(), e.refusals().get( 0 ).message().contains( "reporting.design" ) );
  }

  @Test
  public void aBuiltInPluginTurnedOffDoesntCountAsInstalled() throws Exception {
    builtIn( "runtime", "{\"id\":\"reporting.use\",\"name\":\"Use reports\"}" );
    Files.delete( system.resolve( "runtime" ).resolve( "plugin.xml" ) );
    assertEquals( Reason.MISSING_PLUGIN, refusal( designerUsing( "reporting.use" ).signedBy( key ),
      PluginStager.Action.INSTALL, false ) );
  }

  @Test
  public void stagesASignedPackageWithoutTouchingTheLiveFolder() throws Exception {
    PluginStager.Staged s = stage( TestHpk.server( "sales", "1.0.0" ).signedBy( key ), PluginStager.Action.INSTALL );
    assertEquals( "sales", s.id() );
    assertEquals( "test-key", s.signedBy() );
    assertFalse( Files.exists( system.resolve( "sales" ) ) );
    assertTrue( Files.isRegularFile( folders.pending( "sales" ).resolve( "plugin.xml" ) ) );
    assertTrue( Files.isRegularFile( folders.pending( "sales" ).resolve( "lib/sales.jar" ) ) );

    JsonNode a = JSON.readTree( folders.action( "sales" ).toFile() );
    assertEquals( "install", a.get( "action" ).asText() );
    assertEquals( "1.0.0", a.get( "pluginVersion" ).asText() );
    assertEquals( "admin", a.get( "stagedBy" ).asText() );
    assertEquals( "2026-12-22T10:00:00Z", a.get( "stagedAt" ).asText() );
    assertEquals( "test-key", a.get( "signedBy" ).asText() );
    assertEquals( s.sha256(), a.get( "sha256" ).asText() );
    assertEquals( "Plugin sales", a.get( "manifest" ).get( "name" ).asText() );

    JsonNode history = JSON.readTree( folders.state().toFile() ).get( "history" );
    assertEquals( 1, history.size() );
    assertEquals( "stage-install", history.get( 0 ).get( "action" ).asText() );
    assertEquals( "upload:sales-1.0.0.hpk", history.get( 0 ).get( "source" ).asText() );
    // the staged plugin is listed as waiting for a restart, with its manifest's name
    InstalledPlugin listed = new PluginInventory( system, List::of, List::of ).list().get( 0 );
    assertEquals( InstalledPlugin.Status.RESTART_NEEDED, listed.status() );
    assertEquals( "Plugin sales", listed.name() );
  }

  @Test
  public void historyIsOnlyAppendedTo() throws Exception {
    stage( TestHpk.server( "alpha", "1.0.0" ).signedBy( key ), PluginStager.Action.INSTALL );
    stage( TestHpk.server( "bravo", "1.0.0" ).signedBy( key ), PluginStager.Action.INSTALL );
    JsonNode history = JSON.readTree( folders.state().toFile() ).get( "history" );
    assertEquals( List.of( "alpha", "bravo" ), List.of( history.get( 0 ).get( "id" ).asText(), history.get( 1 ).get( "id" ).asText() ) );
  }

  @Test
  public void unsignedPackagesAreRefusedUnlessAllowed() throws Exception {
    assertEquals( Reason.UNSIGNED, refusal( TestHpk.server( "sales", "1.0.0" ), PluginStager.Action.INSTALL, false ) );
    assertNothingStaged();
    PluginStager.Staged s = stager( true ).stage( TestHpk.server( "sales", "1.0.0" ).write( uploads ),
      "sales-1.0.0.hpk", PluginStager.Action.INSTALL, "admin", "upload" );
    assertNull( s.signedBy() );
    assertFalse( JSON.readTree( folders.action( "sales" ).toFile() ).has( "signedBy" ) );
  }

  @Test
  public void aSignatureByAnUntrustedKeyIsRefusedEvenWhenUnsignedIsAllowed() throws Exception {
    TestHpk p = TestHpk.server( "sales", "1.0.0" ).signedBy( TestHpk.newKey() );
    assertEquals( Reason.SIGNATURE, refusal( p, PluginStager.Action.INSTALL, true ) );
    assertNothingStaged();
  }

  @Test
  public void aTamperedPackageIsRefused() throws Exception {
    TestHpk p = TestHpk.server( "sales", "1.0.0" ).signedBy( key );
    p.text( "server/lib/sales.jar", "changed after signing" );
    // the sums are made again from the files, so the signature over them no longer checks
    assertEquals( Reason.SIGNATURE, refusal( p, PluginStager.Action.INSTALL, false ) );
  }

  @Test
  public void installNeedsTheIdToBeFreeAndUpgradeNeedsItInstalled() throws Exception {
    installed( "sales", "1.0.0" );
    assertEquals( Reason.CLASH, refusal( TestHpk.server( "sales", "1.1.0" ).signedBy( key ), PluginStager.Action.INSTALL, false ) );
    assertEquals( Reason.MISSING_PLUGIN, refusal( TestHpk.server( "other", "1.0.0" ).signedBy( key ), PluginStager.Action.UPGRADE, false ) );
  }

  @Test
  public void upgradeTakesANewerVersionAndRefusesTheSameOne() throws Exception {
    installed( "sales", "1.0.0" );
    assertEquals( Reason.CLASH, refusal( TestHpk.server( "sales", "1.0.0" ).signedBy( key ), PluginStager.Action.UPGRADE, false ) );
    PluginStager.Staged s = stage( TestHpk.server( "sales", "1.1.0" ).signedBy( key ), PluginStager.Action.UPGRADE );
    assertEquals( PluginStager.Action.UPGRADE, s.action() );
    assertEquals( "upgrade", JSON.readTree( folders.action( "sales" ).toFile() ).get( "action" ).asText() );
  }

  @Test
  public void aBuiltInPluginIsUpgradedFromItsVersionXml() throws Exception {
    Path dir = Files.createDirectories( system.resolve( "sales" ) );
    Files.writeString( dir.resolve( "plugin.xml" ), "<plugin name=\"sales\"/>" );
    Files.writeString( dir.resolve( "version.xml" ), "<version>1.2.0</version>" );
    assertEquals( Reason.CLASH, refusal( TestHpk.server( "sales", "1.1.0" ).signedBy( key ), PluginStager.Action.UPGRADE, false ) );
    stage( TestHpk.server( "sales", "1.3.0" ).signedBy( key ), PluginStager.Action.UPGRADE );
  }

  @Test
  public void anOlderVersionIsRefusedEvenWhenSignedAndKeptAsPrevious() throws Exception {
    installed( "sales", "1.2.0" );
    assertEquals( Reason.CLASH, refusal( TestHpk.server( "sales", "1.1.0" ).signedBy( key ), PluginStager.Action.UPGRADE, false ) );
    // the kept previous version comes back only through roll back (CWBA-559), never through upgrade
    Files.createDirectories( folders.previous() );
    Files.writeString( folders.previousManifest( "sales" ), "{\"manifestVersion\":1,\"id\":\"sales\",\"name\":\"sales\","
      + "\"version\":\"1.1.0\",\"vendor\":\"Test\",\"kind\":\"server\",\"license\":\"none\",\"requires\":{\"helix\":\">=1.0.0\"}}" );
    assertEquals( Reason.CLASH, refusal( TestHpk.server( "sales", "1.1.0" ).signedBy( key ), PluginStager.Action.UPGRADE, false ) );
    assertEquals( Reason.CLASH, refusal( TestHpk.server( "sales", "1.1.0" ).signedBy( key ), PluginStager.Action.INSTALL, false ) );
    assertNothingStaged();
  }

  @Test
  public void oneChangeAtATimePerPlugin() throws Exception {
    stage( TestHpk.server( "sales", "1.0.0" ).signedBy( key ), PluginStager.Action.INSTALL );
    assertEquals( Reason.CLASH, refusal( TestHpk.server( "sales", "1.0.1" ).signedBy( key ), PluginStager.Action.INSTALL, false ) );
  }

  @Test
  public void theServersRequirementsAreChecked() throws Exception {
    provides( "2.0.0" );
    assertEquals( Reason.HELIX_VERSION, refusal( TestHpk.server( "sales", "1.0.0" ).signedBy( key ), PluginStager.Action.INSTALL, false ) );
    assertNothingStaged();
  }

  @Test
  public void withoutProvidesJsonNothingIsStaged() throws Exception {
    Files.delete( folders.provides() );
    assertEquals( Reason.HELIX_VERSION, refusal( TestHpk.server( "sales", "1.0.0" ).signedBy( key ), PluginStager.Action.INSTALL, false ) );
    assertNothingStaged();
  }

  @Test
  public void anUnreadableInstalledManifestBlocksAnUpgrade() throws Exception {
    installed( "sales", "1.2.0" );
    Files.writeString( folders.manifest( "sales" ), "{broken" );
    assertEquals( Reason.BAD_MANIFEST, refusal( TestHpk.server( "sales", "1.0.0" ).signedBy( key ), PluginStager.Action.UPGRADE, false ) );
  }

  @Test
  public void aPackageNeedingANewerClassicCoreIsRefusedNamingTheLibraryAndVersions() throws Exception {
    Files.writeString( folders.provides(), "{\"schema\":1,\"product\":\"helix-server\",\"helix\":\"1.0.0\","
      + "\"platform\":\"11.1.0.0\",\"kettle\":\"11.1.0.0\",\"libraries\":[{\"name\":\"classic-core\","
      + "\"version\":\"11.1.0.0\",\"path\":\"webapps/pentaho/WEB-INF/lib/classic-core-11.1.0.0.jar\","
      + "\"sha256\":\"" + "a".repeat( 64 ) + "\"}]}" );
    TestHpk p = TestHpk.server( "reports", "1.0.0" ).text( "helix-plugin.json", "{\"manifestVersion\":1,\"id\":"
      + "\"reports\",\"name\":\"Reports\",\"version\":\"1.0.0\",\"vendor\":\"Test\",\"kind\":\"server\","
      + "\"license\":\"none\",\"requires\":{\"helix\":\">=1.0.0\",\"libraries\":[{\"name\":\"classic-core\","
      + "\"version\":\">=11.2.0.0\"}]}}" ).signedBy( key );
    PackageRefusedException e = assertThrows( PackageRefusedException.class,
      () -> stager( false ).stage( p.write( uploads ), p.fileName(), PluginStager.Action.INSTALL, "admin", "upload" ) );
    assertEquals( Reason.LIBRARY, e.refusals().get( 0 ).reason() );
    String m = e.refusals().get( 0 ).message();
    assertTrue( m, m.contains( "classic-core" ) && m.contains( "11.2.0.0" ) && m.contains( "11.1.0.0" ) );
    assertFalse( Files.exists( folders.action( "reports" ) ) );
  }

  @Test
  public void aPreviewSaysWhatWouldChangeAndStagesNothing() throws Exception {
    TestHpk first = TestHpk.server( "sales", "1.0.0" ).signedBy( key );
    PluginStager.Preview p = stager( false ).preview( first.write( uploads ), first.fileName() );
    assertEquals( PluginStager.Action.INSTALL, p.action() );
    assertEquals( null, p.from() );
    assertEquals( "1.0.0", p.version() );
    assertEquals( "test-key", p.signedBy() );
    assertEquals( List.of( "Helix >=1.0.0 <2.0.0" ), p.requires() );
    assertFalse( Files.exists( folders.action( "sales" ) ) );

    stage( first, PluginStager.Action.INSTALL );
    PluginStartup.apply( folders.system(), java.time.Clock.systemUTC() );
    TestHpk next = TestHpk.server( "sales", "1.2.0" ).signedBy( key );
    p = stager( false ).preview( next.write( uploads ), next.fileName() );
    assertEquals( PluginStager.Action.UPGRADE, p.action() );
    assertEquals( "1.0.0", p.from() );
    assertEquals( "1.2.0", p.version() );
    assertFalse( Files.exists( folders.action( "sales" ) ) );

    TestHpk older = TestHpk.server( "sales", "0.9.0" ).signedBy( key );
    assertThrows( PackageRefusedException.class, () -> stager( false ).preview( older.write( uploads ), older.fileName() ) );
  }

  @Test
  public void aLibraryHasNothingToInstall() throws Exception {
    // a pdi-only package is installed into the server's Kettle plugins (CWBA-589, PluginPartsTest)
    TestHpk p = TestHpk.of( "common", "1.0.0", "library" ).signedBy( key );
    assertEquals( Reason.BAD_MANIFEST, refusal( p, PluginStager.Action.INSTALL, false ) );
  }

  @Test
  public void theFileNameMustAgreeWithTheManifest() throws Exception {
    TestHpk p = TestHpk.server( "sales", "1.0.0" ).signedBy( key );
    Path file = p.write( uploads );
    PackageRefusedException e = assertThrows( PackageRefusedException.class,
      () -> stager( false ).stage( file, "other-1.0.0.hpk", PluginStager.Action.INSTALL, "admin", "upload" ) );
    assertEquals( Reason.WRONG_ID, e.refusals().get( 0 ).reason() );
  }

  @Test
  public void configReadsTrustedKeysAndAllowUnsigned() throws Exception {
    PluginManagerConfig c = PluginManagerConfig.load( folders );
    assertEquals( 1, c.trusted().active().size() );
    assertFalse( c.allowUnsigned() );
    Files.writeString( folders.settings(), "allow-unsigned = true\n" );
    assertTrue( PluginManagerConfig.load( folders ).allowUnsigned() );
    Files.writeString( folders.trustedKeys(), "{broken" );
    assertTrue( PluginManagerConfig.load( folders ).trusted().active().isEmpty() );
  }
}
