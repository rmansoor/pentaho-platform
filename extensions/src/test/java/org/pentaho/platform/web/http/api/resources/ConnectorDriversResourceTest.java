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

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.ws.rs.core.Response;
import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.util.HashSet;
import java.util.Optional;
import java.util.Properties;
import java.util.Set;
import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.pentaho.helix.plugins.connector.runtime.ConnectorRegistry;
import org.pentaho.platform.security.policy.rolebased.actions.ManagePluginsAction;

/** CWBA-623: an administrator uploads a customer-supplied driver; only accepted builds are kept. */
public class ConnectorDriversResourceTest {

  @Rule
  public TemporaryFolder tmp = new TemporaryFolder();

  private Path system;
  private Path h2;
  private ConnectorRegistry registry;
  private final Set<String> granted = new HashSet<>( Set.of( ManagePluginsAction.NAME ) );

  private void connector( String accepted ) throws Exception {
    Path folder = Files.createDirectories( system.resolve( "connector-h2/connectors/h2" ) );
    Files.writeString( folder.resolve( "connector.json" ), """
      {"descriptorVersion":1,"id":"h2","name":"H2 (customer driver)","category":"database","kind":"jdbc",
       "jdbc":{"driverClass":"org.h2.Driver","urlTemplate":"jdbc:h2:mem:{database}","urlPrefixes":["jdbc:h2:mem:"]},
       "driver":{"source":"customer","files":["h2-*.jar"],"accepted":%s,"downloadUrl":"https://h2database.com/",
                 "name":"H2 JDBC","className":"org.h2.Driver","licence":"MPL-2.0 or EPL-1.0"},
       "properties":[{"name":"database","label":"Database","type":"string","required":true}],
       "capabilities":["read","test"]}
      """.formatted( accepted ) );
  }

  private ConnectorRegistry reload() throws Exception {
    if ( registry != null ) {
      registry.close();
    }
    registry = ConnectorRegistry.load( system, ConnectorRegistry.Options.defaults() );
    return registry;
  }

  private ConnectorDriversResource resource() {
    return new ConnectorDriversResource( () -> Optional.of( registry ),
      () -> Optional.of( system.resolve( "connector-drivers" ) ), granted::contains,
      java.time.Clock.fixed( java.time.Instant.parse( "2026-12-22T21:00:00Z" ), java.time.ZoneOffset.UTC ) );
  }

  private static JsonNode json( Response r ) throws Exception {
    return new ObjectMapper().readTree( (String) r.getEntity() );
  }

  private InputStream h2Bytes() throws Exception {
    return Files.newInputStream( h2 );
  }

  @Before
  public void setUp() throws Exception {
    system = tmp.newFolder( "system" ).toPath();
    h2 = Path.of( org.h2.Driver.class.getProtectionDomain().getCodeSource().getLocation().toURI() );
  }

  @After
  public void tearDown() {
    if ( registry != null ) {
      registry.close();
    }
  }

  @Test
  public void anAcceptedDriverIsKeptAndTheConnectorLoadsAtTheNextStart() throws Exception {
    connector( "{\"versions\":\">=1.0.0\"}" );
    reload();
    JsonNode before = json( resource().list() ).get( "connectors" ).get( 0 );
    assertEquals( "waiting", before.get( "status" ).asText() );
    assertEquals( "[\"h2-*.jar\"]", before.get( "files" ).toString() );
    assertEquals( "h2-*.jar", before.get( "missing" ).get( 0 ).asText() );
    assertEquals( "https://h2database.com/", before.get( "downloadUrl" ).asText() );
    assertFalse( before.get( "restartToLoad" ).asBoolean() );

    Response r = resource().upload( "h2", "h2-2.jar", h2Bytes() );
    assertEquals( 200, r.getStatus() );
    assertTrue( json( r ).get( "accepted" ).asBoolean() );
    assertTrue( Files.isRegularFile( system.resolve( "connector-drivers/h2/h2-2.jar" ) ) );
    assertTrue( json( resource().list() ).get( "connectors" ).get( 0 ).get( "restartToLoad" ).asBoolean() );

    // the next start loads it
    reload();
    Properties p = new Properties();
    try ( Connection c = registry.connector( "h2" ).orElseThrow().connect( "jdbc:h2:mem:t623", p ) ) {
      assertFalse( c.isClosed() );
    }
    JsonNode after = json( resource().list() ).get( "connectors" ).get( 0 );
    assertEquals( "loaded", after.get( "status" ).asText() );
    assertTrue( after.get( "found" ).get( 0 ).get( "accepted" ).asBoolean() );
    // CWBA-772: the driver, its licence and who installed it, when and how
    assertEquals( "H2 JDBC", after.get( "driver" ).asText() );
    assertEquals( "org.h2.Driver", after.get( "className" ).asText() );
    assertEquals( "MPL-2.0 or EPL-1.0", after.get( "licence" ).asText() );
    assertEquals( "2026-12-22T21:00:00Z", after.get( "found" ).get( 0 ).get( "installedAt" ).asText() );
    assertEquals( "upload", after.get( "found" ).get( 0 ).get( "source" ).asText() );
    // while it is loaded, a file of the same name can't be uploaded over it: replace stages it for the next start
    assertEquals( 409, resource().upload( "h2", "h2-2.jar", h2Bytes() ).getStatus() );
  }

  @Test
  public void aReplacementIsStagedAndCanBeRolledBack() throws Exception {
    connector( "{\"versions\":\">=1.0.0\"}" );
    reload();
    assertEquals( 200, resource().upload( "h2", "h2-2.jar", h2Bytes() ).getStatus() );
    reload();
    Response staged = resource().replace( "h2", "h2-3.jar", h2Bytes() );
    assertEquals( 200, staged.getStatus() );
    assertTrue( json( staged ).get( "staged" ).asBoolean() );
    assertEquals( "[\"h2-3.jar\"]", json( resource().list() ).get( "connectors" ).get( 0 ).get( "staged" ).toString() );
    assertEquals( 409, resource().rollback( "h2" ).getStatus() );
    reload(); // the next start applies it
    assertTrue( Files.isRegularFile( system.resolve( "connector-drivers/h2/h2-3.jar" ) ) );
    assertFalse( Files.exists( system.resolve( "connector-drivers/h2/h2-2.jar" ) ) );
    JsonNode c = json( resource().list() ).get( "connectors" ).get( 0 );
    assertEquals( "[\"h2-2.jar\"]", c.get( "previous" ).toString() );
    assertEquals( 200, resource().rollback( "h2" ).getStatus() );
    reload();
    assertTrue( Files.isRegularFile( system.resolve( "connector-drivers/h2/h2-2.jar" ) ) );
    assertEquals( 422, resource().replace( "h2", "evil.jar", h2Bytes() ).getStatus() );
  }

  @Test
  public void aLoadedConnectorsDriverCanBeRemovedAndItWaitsAfterTheNextStart() throws Exception {
    connector( "{\"versions\":\">=1.0.0\"}" );
    reload();
    assertEquals( 200, resource().upload( "h2", "h2-2.jar", h2Bytes() ).getStatus() );
    reload();
    Response r = resource().remove( "h2", "h2-2.jar" );
    assertEquals( 200, r.getStatus() );
    assertTrue( json( r ).get( "restartToUnload" ).asBoolean() );
    reload();
    assertEquals( "waiting", json( resource().list() ).get( "connectors" ).get( 0 ).get( "status" ).asText() );
  }

  @Test
  public void aBuildTheConnectorDoesNotAcceptIsRefusedWithTheReasonAndNotKept() throws Exception {
    connector( "{\"versions\":\">=99.0.0\"}" );
    reload();
    Response r = resource().upload( "h2", "h2-2.jar", h2Bytes() );
    assertEquals( 422, r.getStatus() );
    assertTrue( json( r ).get( "reason" ).asText().matches( "version .* is not one the connector accepts \\(>=99.0.0\\)" ) );
    assertEquals( 0, Files.list( system.resolve( "connector-drivers/h2" ) ).count() );

    Response name = resource().upload( "h2", "evil.jar", h2Bytes() );
    assertEquals( 422, name.getStatus() );
    assertEquals( "the connector expects h2-*.jar", json( name ).get( "reason" ).asText() );
    assertEquals( 422, resource().upload( "h2", "../h2-2.jar", h2Bytes() ).getStatus() );
    assertEquals( 422, resource().upload( "h2", "h2-x.jar", new ByteArrayInputStream( "not a jar".getBytes() ) )
      .getStatus() );
    assertEquals( 404, resource().upload( "nosuch", "h2-2.jar", h2Bytes() ).getStatus() );
  }

  @Test
  public void aFileTheWaitingConnectorDoesNotUseCanBeRemoved() throws Exception {
    connector( "{\"versions\":\">=99.0.0\"}" );
    Path folder = Files.createDirectories( system.resolve( "connector-drivers/h2" ) );
    Files.copy( h2, folder.resolve( "h2-old.jar" ) );
    reload();
    JsonNode c = json( resource().list() ).get( "connectors" ).get( 0 );
    assertFalse( c.get( "found" ).get( 0 ).get( "accepted" ).asBoolean() );
    assertTrue( c.get( "found" ).get( 0 ).get( "reason" ).asText().contains( "is not one the connector accepts" ) );
    // the start moved it aside with its reason (CWBA-772)
    assertTrue( Files.exists( folder.resolve( ".refused/h2-old.jar.reason.txt" ) ) );
    assertEquals( 200, resource().remove( "h2", "h2-old.jar" ).getStatus() );
    assertFalse( Files.exists( folder.resolve( ".refused/h2-old.jar" ) ) );
    assertEquals( 404, resource().remove( "h2", "../../connector-h2/connectors/h2/connector.json" ).getStatus() );
  }

  @Test
  public void onlyThoseWhoManagePlugins() throws Exception {
    connector( "{\"versions\":\">=1.0.0\"}" );
    reload();
    granted.clear();
    assertEquals( 403, resource().list().getStatus() );
    assertEquals( 403, resource().upload( "h2", "h2-2.jar", h2Bytes() ).getStatus() );
    assertEquals( 403, resource().remove( "h2", "h2-2.jar" ).getStatus() );
    assertFalse( Files.exists( system.resolve( "connector-drivers/h2/h2-2.jar" ) ) );
  }
}
