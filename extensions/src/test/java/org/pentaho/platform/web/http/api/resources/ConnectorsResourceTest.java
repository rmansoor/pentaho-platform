/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package org.pentaho.platform.web.http.api.resources;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.ws.rs.core.Response;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.Optional;
import java.util.Set;
import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.pentaho.helix.plugins.connector.runtime.ConnectorRegistry;

/** CWBA-622: the installed connectors as the console's connection form needs them; never a secret's value. */
public class ConnectorsResourceTest {

  @Rule
  public TemporaryFolder tmp = new TemporaryFolder();

  private ConnectorRegistry registry;
  private final Set<String> granted = new HashSet<>( Set.of( ConnectorsResource.MANAGE_DATA_SOURCES, "org.pentaho.repository.create" ) );

  private static void connector( Path system, String plugin, String id, String name, String category, boolean icon ) throws Exception {
    Path folder = Files.createDirectories( system.resolve( plugin + "/connectors/" + id ) );
    Files.writeString( folder.resolve( "connector.json" ), """
      {"descriptorVersion":1,"id":"%s","name":"%s","category":"%s","kind":"jdbc",
       "jdbc":{"driverClass":"org.h2.Driver","urlTemplate":"jdbc:h2:mem:{database}","urlPrefixes":["jdbc:h2:mem:"]},
       "properties":[{"name":"database","label":"Database","type":"string","required":true,"group":"basic"},
                     {"name":"user","label":"User","type":"string","group":"auth"},
                     {"name":"password","label":"Password","type":"string","secret":true,"group":"auth"},
                     {"name":"mode","label":"Mode","type":"enum","values":["fast","safe"],"default":"safe","group":"advanced",
                      "showWhen":{"property":"database","equals":["x"]},"help":"How to run"}],
       "auth":[{"id":"password","label":"User and password","properties":["user","password"]}],
       "capabilities":["read","write","test"]}
      """.formatted( id, name, category ) );
    Files.createDirectories( folder.resolve( "lib" ) );
    Path h2 = Path.of( org.h2.Driver.class.getProtectionDomain().getCodeSource().getLocation().toURI() );
    Files.copy( h2, folder.resolve( "lib/h2.jar" ) );
    if ( icon ) {
      Files.writeString( folder.resolve( "icon.svg" ), "<svg xmlns=\"http://www.w3.org/2000/svg\"/>" );
    }
  }

  @Before
  public void setUp() throws Exception {
    Path system = tmp.newFolder( "system" ).toPath();
    connector( system, "connector-h2", "h2", "H2 (test connector)", "database", true );
    connector( system, "connector-h2b", "h2-files", "A files test connector", "files", false );
    connector( system, "connector-h2c", "h2-two", "Another database", "database", false );
    // CWBA-772: a connector whose driver the customer installs, not installed yet
    Path vendor = Files.createDirectories( system.resolve( "connector-vendor/connectors/vendordb" ) );
    Files.writeString( vendor.resolve( "connector.json" ), """
      {"descriptorVersion":1,"id":"vendordb","name":"Vendor DB","category":"database","kind":"jdbc",
       "jdbc":{"driverClass":"com.vendor.Driver","urlTemplate":"jdbc:vendor:{database}","urlPrefixes":["jdbc:vendor:"]},
       "driver":{"source":"customer","files":["vendordb-*.jar"],"accepted":{"versions":">=8.0.33 <10.0.0"},
                 "name":"Vendor JDBC","className":"com.vendor.Driver","licence":"GPL-2.0-only",
                 "downloadUrl":"https://vendor.example.com/jdbc"},
       "properties":[{"name":"database","label":"Database","type":"string","required":true}],
       "capabilities":["read"]}
      """ );
    registry = ConnectorRegistry.load( system, ConnectorRegistry.Options.defaults() );
  }

  @After
  public void tearDown() {
    registry.close();
  }

  private ConnectorsResource resource() {
    return new ConnectorsResource( () -> Optional.of( registry ), granted::contains );
  }

  private JsonNode installed() throws Exception {
    Response r = resource().installed();
    assertEquals( 200, r.getStatus() );
    return new ObjectMapper().readTree( (String) r.getEntity() );
  }

  @Test
  public void aConnectionTypeWaitingForItsDriverIsListedAsDriverNeeded() throws Exception {
    JsonNode needed = installed().get( "driverNeeded" );
    assertEquals( 1, needed.size() );
    JsonNode v = needed.get( 0 );
    assertEquals( "vendordb", v.get( "id" ).asText() );
    assertEquals( "CONNECTOR_VENDORDB", v.get( "type" ).asText() );
    assertEquals( "driver-needed", v.get( "status" ).asText() );
    assertEquals( "Vendor JDBC", v.get( "driver" ).asText() );
    assertEquals( "com.vendor.Driver", v.get( "className" ).asText() );
    assertEquals( ">=8.0.33 <10.0.0", v.get( "acceptedVersions" ).asText() );
    assertEquals( "GPL-2.0-only", v.get( "licence" ).asText() );
    assertEquals( "https://vendor.example.com/jdbc", v.get( "downloadUrl" ).asText() );
  }

  @Test
  public void everyConnectorWithItsFormByCategoryAndName() throws Exception {
    JsonNode list = installed().get( "connectors" );
    assertEquals( 3, list.size() );
    assertEquals( "Another database", list.get( 0 ).get( "name" ).asText() );
    assertEquals( "H2 (test connector)", list.get( 1 ).get( "name" ).asText() );
    assertEquals( "files", list.get( 2 ).get( "category" ).asText() );

    JsonNode h2 = list.get( 1 );
    assertEquals( "h2", h2.get( "id" ).asText() );
    assertEquals( "CONNECTOR_H2", h2.get( "type" ).asText() );
    assertEquals( "connector-h2", h2.get( "plugin" ).asText() );
    assertEquals( "connectors/v1/h2/icon", h2.get( "icon" ).asText() );
    assertTrue( list.get( 0 ).get( "icon" ).isNull() );
    assertEquals( "CONNECTOR_H2_FILES", list.get( 2 ).get( "type" ).asText() );
    JsonNode props = h2.get( "properties" );
    assertEquals( 4, props.size() );
    JsonNode password = props.get( 2 );
    assertTrue( password.get( "secret" ).asBoolean() );
    assertTrue( password.get( "default" ).isNull() );
    JsonNode mode = props.get( 3 );
    assertEquals( "enum", mode.get( "type" ).asText() );
    assertEquals( "safe", mode.get( "default" ).asText() );
    assertEquals( "advanced", mode.get( "group" ).asText() );
    assertEquals( "database", mode.get( "showWhen" ).get( "property" ).asText() );
    assertEquals( "How to run", mode.get( "help" ).asText() );
    assertEquals( "password", h2.get( "auth" ).get( 0 ).get( "id" ).asText() );
    assertEquals( "[\"read\",\"write\",\"test\"]", h2.get( "capabilities" ).toString() );
  }

  /** CWBA-1061: a server-choice lists the names in its server setting only, never what they stand for. */
  @Test
  public void aServerChoiceListsTheNamesInItsServerSettingOnly() throws Exception {
    Path system = tmp.newFolder( "choices" ).toPath();
    Path folder = Files.createDirectories( system.resolve( "connector-lake/connectors/lake" ) );
    Files.writeString( folder.resolve( "connector.json" ), """
      {"descriptorVersion":1,"id":"lake","name":"Lake","category":"files","kind":"jdbc",
       "jdbc":{"driverClass":"org.h2.Driver","urlTemplate":"jdbc:h2:mem:{database}","urlPrefixes":["jdbc:h2:mem:"]},
       "properties":[{"name":"database","label":"Database","type":"string","required":true},
                     {"name":"endpoint","label":"Endpoint","type":"server-choice","choicesFrom":"helix.lake.endpoints",
                      "default":"aws","group":"advanced"}],
       "capabilities":["read"]}
      """ );
    Files.createDirectories( folder.resolve( "lib" ) );
    Files.copy( Path.of( org.h2.Driver.class.getProtectionDomain().getCodeSource().getLocation().toURI() ),
      folder.resolve( "lib/h2.jar" ) );
    String before = System.getProperty( "helix.lake.endpoints" );
    try ( ConnectorRegistry lake = ConnectorRegistry.load( system, ConnectorRegistry.Options.defaults() ) ) {
      ConnectorsResource r = new ConnectorsResource( () -> Optional.of( lake ), granted::contains );
      System.clearProperty( "helix.lake.endpoints" );
      JsonNode endpoint = endpoint( r );
      assertEquals( "server-choice", endpoint.get( "type" ).asText() );
      assertEquals( "[\"aws\"]", endpoint.get( "values" ).toString() );
      System.setProperty( "helix.lake.endpoints", "aws,minio=http://localhost:9000,r2=https://acct.r2.example.com" );
      endpoint = endpoint( r );
      assertEquals( "[\"aws\",\"minio\",\"r2\"]", endpoint.get( "values" ).toString() );
      String all = new ObjectMapper().writeValueAsString( new ObjectMapper().readTree( (String) r.installed().getEntity() ) );
      assertFalse( all.contains( "localhost:9000" ) );
      assertFalse( all.contains( "r2.example.com" ) );
      assertFalse( all.contains( "choicesFrom" ) );
    } finally {
      if ( before == null ) {
        System.clearProperty( "helix.lake.endpoints" );
      } else {
        System.setProperty( "helix.lake.endpoints", before );
      }
    }
  }

  @Test
  public void aServerChoiceNeverReadsTheServersOwnSettings() {
    System.setProperty( "helix.sso.endpoints", "a=1" );
    System.setProperty( "helix.lake2.endpoints", "b=2" );
    try {
      assertNull( ConnectorsResource.connectorSetting( "helix.sso.endpoints" ) );
      assertNull( ConnectorsResource.connectorSetting( "java.home" ) );
      assertNull( ConnectorsResource.connectorSetting( "helix.lake2" ) );
      assertEquals( "b=2", ConnectorsResource.connectorSetting( "helix.lake2.endpoints" ) );
    } finally {
      System.clearProperty( "helix.sso.endpoints" );
      System.clearProperty( "helix.lake2.endpoints" );
    }
  }

  private static JsonNode endpoint( ConnectorsResource r ) throws Exception {
    JsonNode lake = new ObjectMapper().readTree( (String) r.installed().getEntity() ).get( "connectors" ).get( 0 );
    return lake.get( "properties" ).get( 1 );
  }

  @Test
  public void noConnectorsIsAnEmptyList() throws Exception {
    Response r = new ConnectorsResource( Optional::empty, granted::contains ).installed();
    assertEquals( "{\"connectors\":[],\"driverNeeded\":[]}", r.getEntity() );
  }

  @Test
  public void onlyThoseWhoManageDataSources() throws Exception {
    granted.remove( "org.pentaho.repository.create" );
    assertEquals( 403, resource().installed().getStatus() );
    assertEquals( 403, resource().icon( "h2" ).getStatus() );
    granted.clear();
    granted.add( "org.pentaho.repository.create" );
    assertEquals( 403, resource().installed().getStatus() );
  }

  @Test
  public void theIconIsAPictureOnly() {
    Response r = resource().icon( "h2" );
    assertEquals( 200, r.getStatus() );
    assertEquals( ConnectorsResource.ICON_POLICY, r.getHeaderString( "Content-Security-Policy" ) );
    assertEquals( "nosniff", r.getHeaderString( "X-Content-Type-Options" ) );
    assertEquals( 404, resource().icon( "h2-two" ).getStatus() );
    assertEquals( 404, resource().icon( "../connector-h2/connectors/h2" ).getStatus() );
    assertEquals( 404, resource().icon( "nosuch" ).getStatus() );
  }
}
