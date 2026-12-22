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

package org.pentaho.platform.web.http.api.resources;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.pentaho.platform.plugin.services.pluginmgr.manager.PluginInventory;

import jakarta.ws.rs.Path;
import jakarta.ws.rs.core.Response;
import java.nio.file.Files;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class PluginManagerV1ResourceTest {

  @Rule
  public TemporaryFolder tmp = new TemporaryFolder();

  PluginManagerV1Resource resource( boolean admin, PluginInventory inventory ) {
    return new PluginManagerV1Resource() {
      @Override
      protected boolean allowed() {
        return admin;
      }

      @Override
      protected PluginInventory inventory() {
        return inventory;
      }
    };
  }

  @Test
  public void onlyAdministratorsMayList() {
    Response r = resource( false, null ).installed();
    assertEquals( 403, r.getStatus() );
  }

  @Test
  public void listsThePluginsAsJson() throws Exception {
    java.nio.file.Path system = tmp.newFolder( "system" ).toPath();
    Files.createDirectories( system.resolve( "cda" ) );
    Files.writeString( system.resolve( "cda/plugin.xml" ), "<plugin name=\"cda\"/>" );
    Response r = resource( true, new PluginInventory( system, () -> List.of( "cda" ), List::of ) ).installed();
    assertEquals( 200, r.getStatus() );
    JsonNode body = new ObjectMapper().readTree( (String) r.getEntity() );
    assertFalse( body.get( "restartNeeded" ).asBoolean() );
    JsonNode cda = body.get( "plugins" ).get( 0 );
    assertEquals( "cda", cda.get( "id" ).asText() );
    assertEquals( "running", cda.get( "status" ).asText() );
    assertTrue( cda.get( "builtIn" ).asBoolean() );
    assertTrue( cda.has( "sha256" ) );
  }

  @Test
  public void theOlderPluginManagerPathsAreLeftToTheirResource() throws Exception {
    assertEquals( "/plugin-manager/", PluginManagerResource.class.getAnnotation( Path.class ).value() );
    assertEquals( "/plugin-manager/v1", PluginManagerV1Resource.class.getAnnotation( Path.class ).value() );
    for ( String m : List.of( "getOverlays", "getPluginPerpectives", "getPluginIds", "getPluginSetting", "getPluginSettings" ) ) {
      assertTrue( m, java.util.Arrays.stream( PluginManagerResource.class.getMethods() ).anyMatch( x -> x.getName().equals( m ) ) );
    }
  }
}
