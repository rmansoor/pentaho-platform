/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.platform.tray;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import org.junit.Test;
import org.pentaho.helix.plugins.manifest.Manifest;
import org.pentaho.helix.plugins.manifest.ManifestReader;

/**
 * helix-tray declares Administer Tray (tray.admin) and guards its menu, admin tab and API with it (CWBA-1191), read
 * with the server's own manifest reader, so a manifest the server would refuse fails here.
 */
public class ManifestPermissionsTest {

  static Manifest manifest() throws Exception {
    try ( InputStream in = Files.newInputStream( Path.of( "helix-plugin.json" ) ) ) {
      return ManifestReader.read( in );
    }
  }

  @Test
  public void declaresTrayAdminForAdministratorsInFiveLanguages() throws Exception {
    Manifest.Permission p = manifest().permission( TrayResource.PERMISSION ).orElseThrow();
    assertEquals( "Administer Tray", p.name() );
    // no default role: a fresh install gives it to nobody but administrators
    assertEquals( List.of(), p.defaultRoles() );
    for ( String lang : List.of( "de", "es", "fr", "zh-CN" ) ) {
      assertTrue( lang, p.labels().getOrDefault( lang, "" ).length() > 0 );
      assertTrue( lang, p.descriptions().getOrDefault( lang, "" ).length() > 0 );
    }
  }

  @Test
  public void onAnUpgradeOnlyTheHoldersOfAdministerSecurityKeepIt() throws Exception {
    // who used the Tray page before: Administer Security, not Read Content (that would open it to everyone)
    Manifest.Permission p = manifest().permission( TrayResource.PERMISSION ).orElseThrow();
    assertTrue( p.keepAccess() );
    assertEquals( List.of( "org.pentaho.security.administerSecurity" ), p.keptFrom() );
  }

  @Test
  public void theMenuTheAdminTabAndTheApiNeedIt() throws Exception {
    Manifest.Provides pr = manifest().provides();
    assertEquals( List.of( "admin.perspective.overlay.helix-tray" ), pr.menus() );
    assertEquals( List.of( "tray" ), pr.adminTabs() );
    assertEquals( List.of( "/plugin/helix-tray/api" ), pr.restPaths() );
    Map<Manifest.Action, String> view = Map.of( Manifest.Action.VIEW, TrayResource.PERMISSION );
    assertEquals( 3, pr.guarded().size() );
    for ( Manifest.Guarded g : pr.guarded() ) {
      assertEquals( g.id(), view, g.guards() );
      // every method of the API, writes too, needs it (edit and run follow view)
      assertEquals( g.id(), java.util.Set.of( TrayResource.PERMISSION ), g.required( Manifest.Action.EDIT ) );
    }
  }
}
