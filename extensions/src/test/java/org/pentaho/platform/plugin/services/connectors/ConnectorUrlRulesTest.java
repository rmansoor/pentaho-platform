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

package org.pentaho.platform.plugin.services.connectors;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.After;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

/** CWBA-625: the report engine's JDBC policy learns the URL prefixes of the connectors that loaded, and only those. */
public class ConnectorUrlRulesTest {

  @Rule
  public TemporaryFolder tmp = new TemporaryFolder();

  @After
  public void tearDown() {
    Connectors.stop();
  }

  private static void connector( Path system, String id, String prefix, String driver, boolean bundled ) throws Exception {
    Path folder = Files.createDirectories( system.resolve( "connector-" + id + "/connectors/" + id ) );
    Files.writeString( folder.resolve( "connector.json" ), """
      {"descriptorVersion":1,"id":"%s","name":"%s","category":"database","kind":"jdbc",
       "jdbc":{"driverClass":"org.h2.Driver","urlTemplate":"%s{database}","urlPrefixes":["%s"]},%s
       "properties":[{"name":"database","label":"Database","type":"string","required":true}],
       "capabilities":["read"]}
      """.formatted( id, id, prefix, prefix, bundled ? ""
      : "\"driver\":{\"source\":\"customer\",\"files\":[\"" + driver + "-*.jar\"],\"accepted\":{\"versions\":\">=1.0.0\"}}," ) );
    if ( bundled ) {
      Path h2 = Path.of( org.h2.Driver.class.getProtectionDomain().getCodeSource().getLocation().toURI() );
      Files.createDirectories( folder.resolve( "lib" ) );
      Files.copy( h2, folder.resolve( "lib/h2.jar" ) );
    }
  }

  /** CWBA-632: a turned-off plugin's connectors don't load, nor do those of a plugin being removed. */
  @Test
  public void aTurnedOffPluginsConnectorsDontLoad() throws Exception {
    Path system = tmp.newFolder( "system" ).toPath();
    connector( system, "h2", "jdbc:h2:tcp:", "h2", true );
    connector( system, "h2off", "jdbc:h2:ssl:", "h2", true );
    Files.writeString( system.resolve( "connector-h2off" ).resolve(
      org.pentaho.platform.plugin.services.pluginmgr.manager.PluginToggles.MARKER ), "off" );
    connector( system, "h2gone", "jdbc:h2:mem:", "h2", true );
    Files.writeString( system.resolve( "connector-h2gone/.plugin-manager-delete" ), "" );

    Connectors.start( system );
    assertEquals( List.of( "h2" ), Connectors.registry().orElseThrow().connectors().stream()
      .map( c -> c.id() ).toList() );
    assertEquals( List.of( "h2" ), Connectors.urlRules().stream().map( r -> r.get( "id" ) ).toList() );
  }

  @Test
  public void onlyLoadedConnectorsGiveRules() throws Exception {
    Path system = tmp.newFolder( "system" ).toPath();
    connector( system, "h2", "jdbc:h2:tcp:", "h2", true );
    // waiting for a driver the customer supplies: no rules
    connector( system, "vendor", "jdbc:vendor:", "vendordb", false );
    // refused (an id that isn't its folder's name): no rules
    Path broken = Files.createDirectories( system.resolve( "connector-x/connectors/broken" ) );
    Files.writeString( broken.resolve( "connector.json" ), "{\"descriptorVersion\":1,\"id\":\"other\"}" );

    assertEquals( List.of(), Connectors.urlRules() );
    Connectors.start( system );
    assertEquals( List.of( Map.of( "id", "h2", "prefixes", List.of( "jdbc:h2:tcp:" ), "driverClass", "org.h2.Driver" ) ),
      Connectors.urlRules() );
    assertTrue( Connectors.registry().orElseThrow().waiting().stream().anyMatch( w -> w.descriptor().id().equals( "vendor" ) ) );

    Connectors.stop();
    assertEquals( List.of(), Connectors.urlRules() );
  }
}
