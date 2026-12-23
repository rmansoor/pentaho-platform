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

package org.pentaho.platform.plugin.action.defaultcontent;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class PluginDefaultContentTest {

  @Rule
  public TemporaryFolder tmp = new TemporaryFolder();

  private Path zip( Path system, String plugin, String name, String content ) throws Exception {
    Path dir = Files.createDirectories( system.resolve( plugin ).resolve( "default-content" ) );
    return Files.writeString( dir.resolve( name ), content );
  }

  @Test
  public void aRegisteredPluginsZipsAreImportedOnceAndKeptInPlace() throws Exception {
    Path system = tmp.newFolder( "system" ).toPath();
    Path cdf = zip( system, "pentaho-cdf", "pentaho-cdf-samples.zip", "v1" );
    zip( system, "cda", "cda-samples.zip", "c1" );
    zip( system, "not-registered", "x.zip", "x" );
    Files.writeString( system.resolve( "pentaho-cdf/default-content/readme.txt" ), "not a zip" );
    List<Path> seen = new ArrayList<>();

    assertEquals( List.of( "cda/cda-samples.zip", "pentaho-cdf/pentaho-cdf-samples.zip" ),
      PluginDefaultContent.importNew( system, Set.of( "pentaho-cdf", "cda" ), seen::add ) );
    assertEquals( 2, seen.size() );
    assertTrue( "the plugin's folder is not changed", Files.isRegularFile( cdf ) );

    assertEquals( "the second start imports nothing", List.of(),
      PluginDefaultContent.importNew( system, Set.of( "pentaho-cdf", "cda" ), seen::add ) );

    Files.writeString( cdf, "v2" );
    assertEquals( "a new version of the plugin brings a changed zip", List.of( "pentaho-cdf/pentaho-cdf-samples.zip" ),
      PluginDefaultContent.importNew( system, Set.of( "pentaho-cdf", "cda" ), seen::add ) );
    assertEquals( 3, seen.size() );
  }

  @Test
  public void aFailedImportIsTriedAgainAtTheNextStart() throws Exception {
    Path system = tmp.newFolder( "system" ).toPath();
    zip( system, "cda", "cda-samples.zip", "c1" );
    assertEquals( List.of(), PluginDefaultContent.importNew( system, Set.of( "cda" ), z -> {
      throw new IllegalStateException( "repository not ready" );
    } ) );
    assertEquals( List.of( "cda/cda-samples.zip" ), PluginDefaultContent.importNew( system, Set.of( "cda" ), z -> {
    } ) );
  }

  @Test
  public void idsThatLeaveTheSystemFolderAreIgnored() throws Exception {
    Path system = tmp.newFolder( "system" ).toPath();
    zip( system, ".plugin-manager", "x.zip", "x" );
    List<Path> seen = new ArrayList<>();
    assertEquals( List.of(), PluginDefaultContent.importNew( system, Set.of( "../system", ".plugin-manager", "a/b", "" ),
      seen::add ) );
    assertEquals( 0, seen.size() );
  }
}
