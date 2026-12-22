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
import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

public class PluginTogglesTest {

  @Rule
  public TemporaryFolder tmp = new TemporaryFolder();

  static final Clock CLOCK = Clock.fixed( Instant.parse( "2026-12-22T10:00:00Z" ), ZoneOffset.UTC );
  Path system;

  @Before
  public void setUp() throws Exception {
    PluginToggles.reset();
    system = tmp.newFolder( "system" ).toPath();
    Path dir = Files.createDirectories( system.resolve( "sales" ) );
    Files.writeString( dir.resolve( "plugin.xml" ), "<plugin name=\"sales\"/>" );
    Files.writeString( dir.resolve( "settings.xml" ), "<settings/>" );
  }

  @After
  public void tearDown() {
    PluginToggles.reset();
  }

  InstalledPlugin listed( List<String> running ) throws Exception {
    return new PluginInventory( system, () -> running, List::of ).list().get( 0 );
  }

  @Test
  public void turningOffWaitsForTheRestartAndKeepsTheFiles() throws Exception {
    assertTrue( PluginToggles.set( system, "sales", false, "admin", CLOCK ) );
    assertTrue( Files.exists( system.resolve( "sales/" + PluginToggles.MARKER ) ) );
    assertTrue( Files.exists( system.resolve( "sales/settings.xml" ) ) );
    assertEquals( InstalledPlugin.Status.RESTART_NEEDED, listed( List.of( "sales" ) ).status() );
    assertTrue( new PluginInventory( system, List::of, List::of ).restartNeeded() );
    // after the restart: not loaded, listed as turned off
    PluginToggles.reset();
    assertEquals( InstalledPlugin.Status.DISABLED, listed( List.of() ).status() );
    JsonNode e = new ObjectMapper().readTree( Layoutless.state( system ).toFile() ).get( "history" ).get( 0 );
    assertEquals( "disable", e.get( "action" ).asText() );
    assertEquals( "admin", e.get( "by" ).asText() );
  }

  @Test
  public void turningOnAgainBeforeTheRestartChangesNothing() throws Exception {
    PluginToggles.set( system, "sales", false, "admin", CLOCK );
    assertTrue( PluginToggles.set( system, "sales", true, "admin", CLOCK ) );
    assertFalse( Files.exists( system.resolve( "sales/" + PluginToggles.MARKER ) ) );
    assertEquals( InstalledPlugin.Status.RUNNING, listed( List.of( "sales" ) ).status() );
    assertFalse( new PluginInventory( system, List::of, List::of ).restartNeeded() );
  }

  @Test
  public void theSameStateTwiceIsNoChange() throws Exception {
    assertFalse( PluginToggles.set( system, "sales", true, "admin", CLOCK ) );
    assertTrue( PluginToggles.set( system, "sales", false, "admin", CLOCK ) );
    assertFalse( PluginToggles.set( system, "sales", false, "admin", CLOCK ) );
  }

  @Test
  public void waitingTogglesAreListedAsPendingChanges() throws Exception {
    PluginToggles.set( system, "sales", false, "admin", CLOCK );
    List<java.util.Map<String, String>> pending = new PluginInventory( system, List::of, List::of ).pendingChanges();
    assertEquals( 1, pending.size() );
    assertEquals( "sales", pending.get( 0 ).get( "id" ) );
    assertEquals( "disable", pending.get( 0 ).get( "action" ) );
  }

  @Test
  public void onlyInstalledPlugins() {
    assertThrows( NoSuchFileException.class, () -> PluginToggles.set( system, "nothing", false, "admin", CLOCK ) );
  }

  /** state.json, as helix-plugin-core places it. */
  static final class Layoutless {
    static Path state( Path system ) {
      return org.pentaho.helix.plugins.stage.Layout.server( system ).state();
    }
  }
}
