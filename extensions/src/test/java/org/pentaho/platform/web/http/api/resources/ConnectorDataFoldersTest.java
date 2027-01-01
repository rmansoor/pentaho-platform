/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package org.pentaho.platform.web.http.api.resources;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import com.crosswalkdata.platform.connectors.DataFolderSettings;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.ws.rs.core.Response;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.pentaho.helix.connector.spi.DataFolders;
import org.pentaho.helix.plugins.connector.runtime.ConnectorRegistry;

/** CWBA-1371: administrators see and choose the data folders of connectors that keep files on the server. */
public class ConnectorDataFoldersTest {

  @Rule
  public TemporaryFolder tmp = new TemporaryFolder();

  private static final String ADMIN = "org.pentaho.security.administerSecurity";
  private final Set<String> granted = new HashSet<>( Set.of( ADMIN ) );
  private ConnectorRegistry registry;
  private DataFolderSettings settings;
  private Path root;

  @Before
  public void setUp() throws Exception {
    root = tmp.getRoot().toPath().toRealPath();
    Path system = Files.createDirectories( root.resolve( "server/pentaho-solutions/system" ) );
    Path folder = Files.createDirectories( system.resolve( "connector-fake/connectors/fake" ) );
    Files.writeString( folder.resolve( "connector.json" ), """
      {"descriptorVersion":1,"id":"fake","name":"Fake files","category":"database","kind":"jdbc",
       "jdbc":{"driverClass":"org.pentaho.platform.web.http.api.resources.FakeDataFolderDriver",
               "urlTemplate":"jdbc:fake:{database}","urlPrefixes":["jdbc:fake:"]},
       "properties":[{"name":"database","label":"Database","type":"string","required":true,"group":"basic"}],
       "capabilities":["read","data-folder"]}
      """ );
    Path lib = Files.createDirectories( folder.resolve( "lib" ) );
    String entry = FakeDataFolderDriver.class.getName().replace( '.', '/' ) + ".class";
    try ( OutputStream out = Files.newOutputStream( lib.resolve( "fake.jar" ) );
          JarOutputStream jar = new JarOutputStream( out );
          InputStream in = FakeDataFolderDriver.class.getClassLoader().getResourceAsStream( entry ) ) {
      jar.putNextEntry( new JarEntry( entry ) );
      in.transferTo( jar );
      jar.closeEntry();
    }
    registry = ConnectorRegistry.load( system, ConnectorRegistry.Options.defaults() );
    settings = new DataFolderSettings( system, DataFolderSettings.serverFolders( system ), root.resolve( "home" ) );
    DataFolders.use( settings::chosen );
  }

  @After
  public void tearDown() {
    DataFolders.use( null );
    System.clearProperty( FakeDataFolderDriver.ROOT );
    registry.close();
  }

  private ConnectorsResource resource() {
    return new ConnectorsResource( () -> Optional.of( registry ), granted::contains, () -> Optional.of( settings ),
      () -> "admin" );
  }

  private static JsonNode json( Response r ) throws Exception {
    return new ObjectMapper().readTree( (String) r.getEntity() );
  }

  @Test
  public void listChooseAndClear() throws Exception {
    JsonNode list = json( resource().dataFolders( null ) );
    assertEquals( "fake", list.at( "/connectors/0/id" ).asText() );
    assertEquals( "default", list.at( "/connectors/0/source" ).asText() );
    assertTrue( list.at( "/connectors/0/chosen" ).isNull() );
    assertEquals( "FAKE_ROOT", list.at( "/connectors/0/environment" ).asText() );

    Path big = Files.createDirectories( root.resolve( "big-disk" ) );
    Response r = resource().chooseDataFolder( "fake", "{\"folder\":\"" + big + "\"}", null );
    assertEquals( 200, r.getStatus() );
    JsonNode chosen = json( r );
    assertEquals( "administration", chosen.at( "/source" ).asText() );
    assertEquals( big.toString(), chosen.at( "/folder" ).asText() );
    assertTrue( chosen.at( "/previous" ).isNull() );
    assertEquals( "no restart: the connector sees it at once", Optional.of( big ), DataFolders.chosen( "fake" ) );

    // the property still wins, and the screen can say so
    System.setProperty( FakeDataFolderDriver.ROOT, "/from/property" );
    JsonNode overridden = json( resource().dataFolders( null ) );
    assertEquals( "property", overridden.at( "/connectors/0/source" ).asText() );
    assertEquals( big.toString(), overridden.at( "/connectors/0/chosen" ).asText() );
    System.clearProperty( FakeDataFolderDriver.ROOT );

    JsonNode cleared = json( resource().clearDataFolder( "fake", null ) );
    assertEquals( "default", cleared.at( "/source" ).asText() );
    assertEquals( big.toString(), cleared.at( "/previous" ).asText() );
  }

  @Test
  public void aFolderThatCantBeUsedIsRefusedWithItsReason() throws Exception {
    Response r = resource().chooseDataFolder( "fake", "{\"folder\":\"relative/path\"}", null );
    assertEquals( 400, r.getStatus() );
    assertEquals( "NOT_ABSOLUTE", json( r ).at( "/code" ).asText() );
    Response own = resource().chooseDataFolder( "fake", "{\"folder\":\"" + root.resolve( "server/pentaho-solutions" )
      + "\"}", null );
    assertEquals( "SERVER_FOLDER", json( own ).at( "/code" ).asText() );
    assertEquals( 400, resource().chooseDataFolder( "fake", "not json", null ).getStatus() );
    assertEquals( Map.of(), settings.all() );
  }

  @Test
  public void anUnknownConnectorIsNotFound() throws Exception {
    Path big = Files.createDirectories( root.resolve( "big-disk" ) );
    assertEquals( 404, resource().chooseDataFolder( "postgresql", "{\"folder\":\"" + big + "\"}", null ).getStatus() );
    assertEquals( 404, resource().clearDataFolder( "../x", null ).getStatus() );
  }

  @Test
  public void onlyAdministratorsSeeOrChange() throws Exception {
    Path big = Files.createDirectories( root.resolve( "big-disk" ) );
    granted.clear();
    granted.add( ConnectorsResource.MANAGE_DATA_SOURCES );
    granted.add( "org.pentaho.repository.create" );
    granted.add( "org.pentaho.plugins.manage" );
    assertEquals( 403, resource().dataFolders( null ).getStatus() );
    assertEquals( 403, resource().chooseDataFolder( "fake", "{\"folder\":\"" + big + "\"}", null ).getStatus() );
    assertEquals( 403, resource().clearDataFolder( "fake", null ).getStatus() );
    assertEquals( Map.of(), settings.all() );
  }
}
