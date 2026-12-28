/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package org.pentaho.platform.plugin.services.pluginmgr.manager;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.pentaho.helix.plugins.stage.Layout;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;

import static org.junit.Assert.assertEquals;

/** CWBA-1114: a remove with data marks the plugin's permissions to be forgotten, read before the apply runs. */
public class PluginStartupPermissionsTest {

  @Rule
  public TemporaryFolder tmp = new TemporaryFolder();

  @Test
  public void onlyRemovalsWithDataAreFound() throws Exception {
    Path system = tmp.newFolder( "system" ).toPath();
    Layout layout = PluginParts.server( system );
    Files.createDirectories( layout.pending() );
    Files.writeString( layout.action( "gone" ), "{\"action\":\"remove\",\"removeData\":true}" );
    Files.writeString( layout.action( "kept-data" ), "{\"action\":\"remove\",\"removeData\":false}" );
    Files.writeString( layout.action( "upgraded" ), "{\"action\":\"upgrade\",\"removeData\":true}" );
    Files.writeString( layout.action( "broken" ), "{not json" );
    assertEquals( Set.of( "gone" ), PluginStartup.removalsWithData( layout ) );
  }

  @Test
  public void nothingIsFoundWithoutPendingChanges() throws Exception {
    assertEquals( Set.of(), PluginStartup.removalsWithData( PluginParts.server( tmp.newFolder( "s" ).toPath() ) ) );
  }
}
