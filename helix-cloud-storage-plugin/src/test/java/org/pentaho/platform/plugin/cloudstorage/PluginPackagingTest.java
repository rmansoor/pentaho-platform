/*! ******************************************************************************
 *
 * Pentaho
 *
 * Copyright (C) 2026 by Hitachi Vantara, LLC : http://www.pentaho.com
 *
 * Use of this software is governed by the Business Source License included
 * in the LICENSE.TXT file.
 *
 * Change Date: 2029-07-20
 ******************************************************************************/

package org.pentaho.platform.plugin.cloudstorage;

import org.junit.Test;
import org.pentaho.helix.plugins.manifest.Manifest;
import org.pentaho.helix.plugins.manifest.ManifestReader;

import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/** The plugin's manifest is one the Plugin Manager accepts, and names the folder and the data it keeps. */
public class PluginPackagingTest {

  @Test
  public void theManifestIsAcceptedAndMatchesThePlugin() throws Exception {
    Manifest m;
    try ( InputStream in = Files.newInputStream( Path.of( "helix-plugin.json" ) ) ) {
      m = ManifestReader.read( in );
    }
    assertEquals( CloudStorageRegistrar.PLUGIN_ID, m.id() );
    assertEquals( Manifest.Kind.SERVER, m.kind() );
    assertTrue( m.data().stream().anyMatch( d -> "repository".equals( d.root() )
      && "etc/datasets/secure/vfs-connections.json".equals( d.path() ) && d.secret() ) );
    String pluginXml = Files.readString( Path.of( "src/main/plugin/plugin.xml" ) );
    assertTrue( pluginXml.contains( "name=\"" + CloudStorageRegistrar.PLUGIN_ID + "\"" ) );
  }
}
