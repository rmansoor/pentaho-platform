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

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.ws.rs.core.Response;
import jakarta.ws.rs.core.StreamingOutput;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.Signature;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.pentaho.helix.grants.GrantScope;
import org.pentaho.helix.grants.GrantSignatures;
import org.pentaho.helix.plugins.connector.runtime.ConnectionResolver;
import org.pentaho.helix.plugins.connector.runtime.ConnectorRegistry;
import org.pentaho.helix.plugins.connector.runtime.CustomerDrivers;
import org.pentaho.platform.plugin.services.connectors.ServerConnectionResolver;
import org.pentaho.platform.plugin.services.grants.RunGrants;
import org.pentaho.platform.plugin.services.grants.RunGrantsTestAccess;

/**
 * CWBA-772: a worker gets the customer-installed driver of a connection its run's grant covers, from the server, and
 * nothing else.
 */
public class RunGrantsDriversTest {

  private static final ObjectMapper JSON = new ObjectMapper();
  private static final String PATH = "/pentaho/api/grants/v1/";

  @Rule
  public TemporaryFolder tmp = new TemporaryFolder();

  private final Clock clock = Clock.fixed( Instant.parse( "2026-12-23T09:00:00Z" ), ZoneOffset.UTC );
  private RunGrants grants;
  private RunGrantsResource resource;
  private ConnectorRegistry registry;
  private Path system;
  private Path h2;
  private final List<String> asOwner = new ArrayList<>();
  private KeyPair key;
  private int nonce;

  @Before
  public void setUp() throws Exception {
    system = tmp.newFolder( "system" ).toPath();
    h2 = Path.of( org.h2.Driver.class.getProtectionDomain().getCodeSource().getLocation().toURI() );
    connector( "h2", "\"customer\",\"files\":[\"h2-*.jar\"],\"accepted\":{\"versions\":\">=1.0.0\"}" );
    connector( "bundled", "\"bundled\"" );
    Files.createDirectories( system.resolve( "connector-bundled/connectors/bundled/lib" ) );
    Files.copy( h2, system.resolve( "connector-bundled/connectors/bundled/lib/h2.jar" ) );
    Files.createDirectories( system.resolve( "connector-drivers/h2" ) );
    Files.copy( h2, system.resolve( "connector-drivers/h2/h2-2.jar" ) );
    registry = ConnectorRegistry.load( system, ConnectorRegistry.Options.defaults() );
    assertEquals( String.valueOf( registry.problems() ), 2, registry.connectors().size() );
    grants = RunGrantsTestAccess.create( clock, Duration.ofHours( 24 ) );
    RunGrantsResource.CALLS.clear();
    resource = new RunGrantsResource( grants, ( owner, connector, name ) -> {
      asOwner.add( owner + ":" + connector + "/" + name );
      return switch ( name ) {
        case "shop", "plain" -> Optional.of( new ConnectionResolver.Resolved( "jdbc:h2:mem:shop", Map.of() ) );
        case "vault" -> throw new ServerConnectionResolver.ServerOnlyException();
        default -> Optional.empty();
      };
    }, clock );
    resource.connectors = () -> Optional.of( registry );
    resource.driversRoot = () -> Optional.of( system.resolve( "connector-drivers" ) );
    key = KeyPairGenerator.getInstance( "Ed25519" ).generateKeyPair();
  }

  @After
  public void tearDown() {
    registry.close();
  }

  private void connector( String id, String source ) throws Exception {
    Path folder = Files.createDirectories( system.resolve( "connector-" + id + "/connectors/" + id ) );
    Files.writeString( folder.resolve( "connector.json" ), """
      {"descriptorVersion":1,"id":"%s","name":"%s","category":"database","kind":"jdbc",
       "jdbc":{"driverClass":"org.h2.Driver","urlTemplate":"jdbc:h2:mem:{database}","urlPrefixes":["jdbc:h2:mem:"]},
       "driver":{"source":%s,"downloadUrl":"https://h2database.com/"},
       "properties":[{"name":"database","label":"Database","type":"string","required":true}],
       "capabilities":["read","test"]}
      """.formatted( id, id, source ) );
  }

  private String bound() throws Exception {
    GrantScope scope = GrantScope.of( List.of(
      new GrantScope.Entry( GrantScope.Kind.JDBC, "shop", GrantScope.Access.READ ),
      new GrantScope.Entry( GrantScope.Kind.JDBC, "plain", GrantScope.Access.READ ),
      new GrantScope.Entry( GrantScope.Kind.JDBC, "vault", GrantScope.Access.READ ),
      new GrantScope.Entry( GrantScope.Kind.JDBC, "gone", GrantScope.Access.READ ) ), List.of() );
    String grant = grants.mint( "run-9", "suzy", RunGrants.Family.CONNECTORS, scope );
    byte[] body = JSON.writeValueAsBytes( Map.of( "publicKey", GrantSignatures.encodeKey( key.getPublic() ) ) );
    Response r = resource.bind( body, request( "POST", "bind", null, body, grant, null ) );
    assertEquals( (String) r.getEntity(), 200, r.getStatus() );
    return JSON.readTree( (String) r.getEntity() ).get( "grantId" ).asText();
  }

  private HttpServletRequest request( String method, String path, String query, byte[] body, String grant,
                                      String grantId ) throws Exception {
    HttpServletRequest r = mock( HttpServletRequest.class );
    when( r.getMethod() ).thenReturn( method );
    when( r.getRequestURI() ).thenReturn( PATH + path );
    when( r.getQueryString() ).thenReturn( query );
    when( r.getRemoteAddr() ).thenReturn( "10.1.1.1" );
    when( r.getHeader( GrantSignatures.GRANT_HEADER ) ).thenReturn( grant );
    when( r.getHeader( GrantSignatures.GRANT_ID_HEADER ) ).thenReturn( grantId );
    long t = clock.millis() / 1000;
    String n = "nonce-nonce-nonce-" + ( ++nonce );
    Signature s = Signature.getInstance( "Ed25519" );
    s.initSign( key.getPrivate() );
    s.update( GrantSignatures.canonical( method, PATH + path, query, t, n, GrantSignatures.bodyHash( body ) )
      .getBytes( StandardCharsets.UTF_8 ) );
    when( r.getHeader( GrantSignatures.SIGNATURE_HEADER ) ).thenReturn( GrantSignatures.header( t, n, s.sign() ) );
    return r;
  }

  private Response list( String id, String connector, String name ) throws Exception {
    byte[] body = JSON.writeValueAsBytes( Map.of( "connector", connector, "name", name ) );
    return resource.drivers( body, request( "POST", "drivers", null, body, null, id ) );
  }

  private Response content( String id, String connector, String name, String file ) throws Exception {
    String q = "connector=" + connector + "&name=" + name + "&file=" + file;
    return resource.driverContent( connector, name, file,
      request( "GET", "drivers/content", q, new byte[ 0 ], null, id ) );
  }

  @Test
  public void aCoveredConnectionsDriverIsListedAndSent() throws Exception {
    String id = bound();
    Response r = list( id, "h2", "shop" );
    assertEquals( (String) r.getEntity(), 200, r.getStatus() );
    JsonNode files = JSON.readTree( (String) r.getEntity() ).get( "files" );
    assertEquals( 1, files.size() );
    assertEquals( "h2-2.jar", files.get( 0 ).get( "file" ).asText() );
    assertEquals( CustomerDrivers.sha256( h2 ), files.get( 0 ).get( "sha256" ).asText() );
    assertEquals( List.of( "suzy:h2/shop" ), asOwner );

    Response c = content( id, "h2", "shop", "h2-2.jar" );
    assertEquals( 200, c.getStatus() );
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    ( (StreamingOutput) c.getEntity() ).write( out );
    assertArrayEquals( Files.readAllBytes( h2 ), out.toByteArray() );
  }

  @Test
  public void onlyTheConnectorsOwnDriverFilesAreSent() throws Exception {
    String id = bound();
    assertEquals( 404, content( id, "h2", "shop", "../connector-h2/connectors/h2/connector.json" ).getStatus() );
    assertEquals( 404, content( id, "h2", "shop", "h2-3.jar" ).getStatus() );
  }

  @Test
  public void aBundledDriverOrAnUnknownConnectorIsNotSent() throws Exception {
    String id = bound();
    assertEquals( 404, list( id, "bundled", "plain" ).getStatus() );
    assertEquals( 404, list( id, "nosuch", "shop" ).getStatus() );
  }

  @Test
  public void theConnectionMustBeTheOwnersAndUsableByWorkers() throws Exception {
    String id = bound();
    assertEquals( 404, list( id, "h2", "gone" ).getStatus() );
    assertEquals( 403, list( id, "h2", "vault" ).getStatus() );
    assertEquals( 403, content( id, "h2", "vault", "h2-2.jar" ).getStatus() );
  }

  @Test
  public void aConnectionTheGrantDoesNotCoverIsRefusedBeforeAnythingIsLookedUp() throws Exception {
    String id = bound();
    Response r = list( id, "h2", "other" );
    assertEquals( 403, r.getStatus() );
    assertEquals( List.of(), asOwner );
    assertEquals( 401, list( "no-such-grant", "h2", "shop" ).getStatus() );
  }
}
