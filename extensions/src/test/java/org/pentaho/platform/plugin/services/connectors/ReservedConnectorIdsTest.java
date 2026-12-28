/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package org.pentaho.platform.plugin.services.connectors;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.After;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.pentaho.helix.plugins.connector.runtime.ConnectorRegistry;

/**
 * CWBA-1061: a connector reads its server settings as helix.&lt;id&gt;.*, so an id that is one of the server's own
 * setting names (sso, security, server, ...) never loads.
 */
public class ReservedConnectorIdsTest {

  @Rule
  public TemporaryFolder tmp = new TemporaryFolder();

  @After
  public void tearDown() {
    Connectors.stop();
  }

  private static Path connector( Path system, String plugin, String id ) throws Exception {
    Path folder = Files.createDirectories( system.resolve( plugin + "/connectors/" + id ) );
    Files.writeString( folder.resolve( "connector.json" ), """
      {"descriptorVersion":1,"id":"%s","name":"%s","category":"database","kind":"jdbc",
       "jdbc":{"driverClass":"org.h2.Driver","urlTemplate":"jdbc:h2:mem:{database}","urlPrefixes":["jdbc:h2:mem:"]},
       "properties":[{"name":"database","label":"Database","type":"string","required":true}],
       "capabilities":["read"]}
      """.formatted( id, id ) );
    Files.createDirectories( folder.resolve( "lib" ) );
    Files.copy( Path.of( org.h2.Driver.class.getProtectionDomain().getCodeSource().getLocation().toURI() ),
      folder.resolve( "lib/h2.jar" ) );
    return system.resolve( plugin );
  }

  @Test
  public void aPluginWithAReservedConnectorIdDoesNotLoad() throws Exception {
    Path system = tmp.newFolder( "system" ).toPath();
    connector( system, "connector-good", "lake" );
    connector( system, "connector-sso", "sso" );
    connector( system, "connector-security", "Security" );
    List<Path> plugins = Connectors.plugins( system );
    assertEquals( List.of( system.resolve( "connector-good" ) ), plugins );
    ConnectorRegistry r = Connectors.start( system );
    assertTrue( r.connector( "lake" ).isPresent() );
    assertFalse( r.connector( "sso" ).isPresent() );
  }

  @Test
  public void aReservedConnectorIdIsRefusedWhenAddedLive() throws Exception {
    Path system = tmp.newFolder( "live" ).toPath();
    connector( system, "connector-good", "lake" );
    Connectors.start( system );
    Path sso = connector( system, "connector-server", "server" );
    java.io.IOException e = assertThrows( java.io.IOException.class, () -> Connectors.addLive( sso ) );
    assertTrue( e.getMessage(), e.getMessage().contains( "kept for the server's own settings" ) );
    assertFalse( Connectors.registry().orElseThrow().connector( "server" ).isPresent() );
  }

  @Test
  public void theServersOwnNamesAreReserved() {
    for ( String id : List.of( "sso", "security", "server", "platform", "plugin", "plugins", "connector", "connectors",
      "audit", "tray", "console" ) ) {
      assertTrue( id, Connectors.RESERVED_IDS.contains( id ) );
    }
    assertFalse( Connectors.RESERVED_IDS.contains( "duckdb" ) );
    assertFalse( Connectors.RESERVED_IDS.contains( "postgresql" ) );
  }

  @Test
  public void noShippedConnectorIdIsReserved() throws Exception {
    // the ids of helix-connectors' connectors (CWBA-616) at the time of writing
    for ( String id : List.of( "bigquery-jdbc", "bigquery", "clickhouse", "databricks", "druid", "duckdb", "elasticsearch",
      "exasol", "files", "mongodb", "mariadb", "mysql", "singlestore", "opensearch", "pinot", "alloydb", "cockroachdb",
      "greenplum", "postgresql", "redshift", "rest", "snowflake", "spanner", "sqlite", "azuresql", "sqlserver", "synapse",
      "trino", "vertica" ) ) {
      assertFalse( id, Connectors.RESERVED_IDS.contains( id ) );
    }
    assertNull( Connectors.reservedConnector( connector( tmp.newFolder( "x" ).toPath(), "connector-duck", "duckdb" ) ) );
  }
}
