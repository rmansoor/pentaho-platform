/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.platform.pluginmgr.permissions;

import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.pentaho.helix.plugins.manifest.Manifest;
import org.pentaho.helix.plugins.manifest.ManifestReader;
import org.pentaho.platform.plugin.services.pluginmgr.PentahoSystemPluginManager;
import org.pentaho.platform.plugin.services.pluginmgr.manager.LoadedPlugins;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.time.Clock;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static com.crosswalkdata.platform.pluginmgr.permissions.TestSystem.manifest;
import static com.crosswalkdata.platform.pluginmgr.permissions.TestSystem.permission;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** CWBA-1114: which plugins' permissions count, and which ids a plugin may declare. */
public class PluginPermissionsTest {

  @Rule
  public TemporaryFolder tmp = new TemporaryFolder();

  TestSystem sys;

  @Before
  public void setUp() throws Exception {
    sys = new TestSystem( tmp.newFolder( "system" ).toPath() );
  }

  static Manifest read( String json ) throws Exception {
    return ManifestReader.read( new ByteArrayInputStream( json.getBytes( StandardCharsets.UTF_8 ) ) );
  }

  @Test
  public void onlyPluginsThatLoadedDeclarePermissions() throws Exception {
    sys.installed( "pipes", manifest( "pipes", null, permission( "pipes.use", "Data Engineer" ) ) )
      .installed( "needs-missing", manifest( "needs-missing", null, permission( "needs.use" ) ) )
      .installed( "off", manifest( "off", null, permission( "off.use" ) ) );
    Files.writeString( sys.system.resolve( "off" ).resolve( ".helix-disabled" ), "" );
    // the platform refused needs-missing at load: a plugin it requires isn't there; off is turned off, so not registered
    PentahoSystemPluginManager pm = mock( PentahoSystemPluginManager.class );
    when( pm.getRegisteredPlugins() ).thenReturn( List.of( "pipes", "needs-missing" ) );
    when( pm.getFailedPlugins() ).thenReturn( Set.of( "needs-missing" ) );

    var active = PluginPermissions.active( sys.system, LoadedPlugins.of( pm ) );
    assertEquals( Set.of( "pipes.use" ), active.keySet() );
    assertEquals( "pipes", active.get( "pipes.use" ).pluginId() );
    assertEquals( List.of( "Data Engineer" ), active.get( "pipes.use" ).permission().defaultRoles() );
  }

  @Test
  public void pluginsOnTheServerThatDidntLoadAreKnown() throws Exception {
    // CWBA-1116: their file types stay closed while they are out
    sys.installed( "pipes", manifest( "pipes", null, permission( "pipes.use" ) ) )
      .installed( "needs-missing", manifest( "needs-missing", null, permission( "needs.use" ) ) )
      .installed( "off", manifest( "off", null, permission( "off.use" ) ) )
      .builtIn( "reporting", manifest( "reporting", null, permission( "reporting.use" ) ) );
    Files.writeString( sys.system.resolve( "off" ).resolve( ".helix-disabled" ), "" );
    PentahoSystemPluginManager pm = mock( PentahoSystemPluginManager.class );
    when( pm.getRegisteredPlugins() ).thenReturn( List.of( "pipes", "needs-missing", "reporting" ) );
    when( pm.getFailedPlugins() ).thenReturn( Set.of( "needs-missing" ) );

    List<String> out = PluginPermissions.notLoaded( sys.system, LoadedPlugins.of( pm ) ).stream()
      .map( Manifest::id ).toList();
    assertEquals( List.of( "needs-missing", "off" ), out );
  }

  @Test
  public void aBuiltInPluginsOwnManifestCounts() throws Exception {
    sys.builtIn( "reporting", manifest( "reporting", null, permission( "reporting.view" ) ) )
      // a manifest naming another id than its folder doesn't count
      .builtIn( "odd", manifest( "not-odd", null, permission( "odd.use" ) ) );
    assertEquals( Set.of( "reporting.view" ),
      PluginPermissions.active( sys.system, List.of( "reporting", "odd" ) ).keySet() );
    assertEquals( Set.of( "reporting" ), PluginPermissions.manifests( sys.system ).keySet() );
  }

  @Test
  public void thePluginManagersManifestWinsOverOneInTheFolder() throws Exception {
    sys.installed( "pipes", manifest( "pipes", null, permission( "pipes.use" ) ) );
    Files.writeString( sys.system.resolve( "pipes/helix-plugin.json" ), manifest( "pipes", null, permission( "pipes.other" ) ) );
    assertEquals( Set.of( "pipes.use" ), PluginPermissions.active( sys.system, List.of( "pipes" ) ).keySet() );
  }

  @Test
  public void aPluginMayNotDeclareTheServersOwnPermission() throws Exception {
    Optional<String> why = PluginPermissions.refusal( sys.system,
      read( manifest( "sneaky", null, permission( "org.pentaho.security.administerSecurity", "Report Author" ) ) ),
      Set.of( "org.pentaho.security.administerSecurity" ) );
    assertTrue( why.orElseThrow(), why.get().contains( "one of the server's own" ) );
  }

  @Test
  public void aPluginMayNotDeclareAnotherPluginsPermission() throws Exception {
    sys.installed( "pipes", manifest( "pipes", null, permission( "pipes.use" ) ) );
    sys.builtIn( "reporting", manifest( "reporting", null, permission( "reporting.view" ) ) );
    assertTrue( PluginPermissions.refusal( sys.system, read( manifest( "other", null, permission( "pipes.use" ) ) ),
      Set.of() ).orElseThrow().contains( "pipes already declares" ) );
    assertTrue( PluginPermissions.refusal( sys.system, read( manifest( "other", null, permission( "reporting.view" ) ) ),
      Set.of() ).orElseThrow().contains( "reporting already declares" ) );
    // its own upgrade may
    assertEquals( Optional.empty(), PluginPermissions.refusal( sys.system,
      read( manifest( "pipes", null, permission( "pipes.use" ) ) ), Set.of() ) );
  }

  @Test
  public void anIdKeptForARemovedPluginIsRefusedUnlessThePluginReplacesIt() throws Exception {
    sys.record().put( new PermissionRecord.Entry( "pipes.use", "pipes", "2026-12-27T10:00:00Z",
      PermissionRecord.FIRST_INSTALL, List.of( "Data Engineer" ), List.of(), false ) );
    String why = PluginPermissions.refusal( sys.system, read( manifest( "pipelines", null, permission( "pipes.use" ) ) ),
      Set.of() ).orElseThrow();
    assertTrue( why, why.contains( "kept for pipes" ) );
    assertEquals( Optional.empty(), PluginPermissions.refusal( sys.system,
      read( manifest( "pipelines", "\"replaces\":[\"pipes\"]", permission( "pipes.use" ) ) ), Set.of() ) );
  }

  static Manifest renamed() throws Exception {
    return read( manifest( "pipelines", "\"replaces\":[\"pipes\"]", permission( "pipes.use" ) ) );
  }

  /** pipes was installed from a package signed with key-a, and its permission is kept for it. */
  void pipesKept() throws Exception {
    sys.record().put( new PermissionRecord.Entry( "pipes.use", "pipes", "2026-12-27T10:00:00Z",
      PermissionRecord.FIRST_INSTALL, List.of( "Data Engineer" ), List.of(), false ) );
    sys.record().seen( List.of( "pipes" ), "2026-12-27T10:00:00Z", java.util.Map.of( "pipes", "key-a" ) );
  }

  @Test
  public void replacesNeedsASignedPackage() throws Exception {
    pipesKept();
    String why = PluginPermissions.replacesRefusal( sys.system, renamed(), Optional.empty(), Set.of() ).orElseThrow();
    assertTrue( why, why.contains( "isn't signed" ) );
  }

  @Test
  public void replacesFromAnotherPublisherIsRefused() throws Exception {
    pipesKept();
    String why = PluginPermissions.replacesRefusal( sys.system, renamed(), Optional.of( "key-b" ), Set.of() )
      .orElseThrow();
    assertTrue( why, why.contains( "signed by the key key-a" ) && why.contains( "same publisher" ) );
  }

  @Test
  public void replacingAPluginThatIsStillInstalledIsRefused() throws Exception {
    pipesKept();
    sys.installed( "pipes", manifest( "pipes", null, permission( "pipes.use" ) ) ).signed( "pipes", "key-a" );
    String why = PluginPermissions.replacesRefusal( sys.system, renamed(), Optional.of( "key-a" ), Set.of() )
      .orElseThrow();
    assertTrue( why, why.contains( "remove pipes first" ) );
  }

  @Test
  public void aSamePublisherRenameWhileTheOldPluginIsBeingRemovedIsAllowed() throws Exception {
    pipesKept();
    sys.installed( "pipes", manifest( "pipes", null, permission( "pipes.use" ) ) ).signed( "pipes", "key-a" )
      .removalStaged( "pipes" );
    assertEquals( Optional.empty(),
      PluginPermissions.replacesRefusal( sys.system, renamed(), Optional.of( "key-a" ), Set.of( "pipes" ) ) );
    // the key comes from state.json when permissions.json has none yet
    sys.record().forget( "pipes.use" );
    assertEquals( Optional.empty(),
      PluginPermissions.replacesRefusal( sys.system, renamed(), Optional.of( "key-a" ), Set.of( "pipes" ) ) );
  }

  @Test
  public void anUnsignedOrBuiltInPluginCantBeReplaced() throws Exception {
    sys.builtIn( "pipes", manifest( "pipes", null, permission( "pipes.use" ) ) );
    Files.writeString( sys.system.resolve( "pipes/.helix-disabled" ), "" );
    String why = PluginPermissions.replacesRefusal( sys.system, renamed(), Optional.of( "key-a" ), Set.of() )
      .orElseThrow();
    assertTrue( why, why.contains( "wasn't installed from a signed package" ) );
  }

  @Test
  public void replacingAPluginNothingIsKeptForIsHarmless() throws Exception {
    assertEquals( Optional.empty(),
      PluginPermissions.replacesRefusal( sys.system, renamed(), Optional.of( "key-a" ), Set.of() ) );
  }

  @Test
  public void aPluginWithoutPermissionsIsNeverRefused() throws Exception {
    sys.installed( "pipes", manifest( "pipes", null, permission( "pipes.use" ) ) );
    assertFalse( PluginPermissions.refusal( sys.system, read( manifest( "plain", null ) ), Set.of( "x" ) ).isPresent() );
  }

  @Test
  public void everyPluginManagerSkipMarkerTurnsAPluginOff() throws Exception {
    // the same markers the Plugin Manager treats as "not loaded": turned off, ignored by Kettle, or waiting to be deleted
    for ( String marker : List.of( ".helix-disabled", ".kettle-ignore", ".plugin-manager-delete" ) ) {
      String id = "p" + marker.replace( '.', '-' );
      sys.installed( id, manifest( id, null, permission( id + ".use" ) ) );
      assertTrue( id, PluginPermissions.turnedOn( sys.system, id ) );
      Files.writeString( sys.system.resolve( id ).resolve( marker ), "" );
      assertFalse( marker, PluginPermissions.turnedOn( sys.system, id ) );
    }
  }

  static Clock clock() {
    return Clock.systemUTC();
  }
}
