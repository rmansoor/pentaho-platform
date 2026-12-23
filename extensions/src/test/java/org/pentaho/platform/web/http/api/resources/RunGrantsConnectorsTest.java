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
import static org.junit.Assert.assertTrue;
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
import org.pentaho.helix.plugins.pkg.InstalledFiles;
import org.pentaho.platform.plugin.services.connectors.ServerConnectionResolver;
import org.pentaho.platform.plugin.services.grants.RunGrants;
import org.pentaho.platform.plugin.services.grants.RunGrantsTestAccess;

/**
 * CWBA-802: a worker on another machine gets a connector type it lacks from the server, for a run whose grant covers a
 * connection of that connector: only an installed plugin in use, only the files its package installed.
 */
public class RunGrantsConnectorsTest {

  private static final ObjectMapper JSON = new ObjectMapper();
  private static final String PATH = "/pentaho/api/grants/v1/";
  private static final String TYPE = "CONNECTOR_BUNDLED";
  private static final String JAR = "connectors/bundled/lib/h2.jar";
  private static final String DESCRIPTOR = "connectors/bundled/connector.json";

  @Rule
  public TemporaryFolder tmp = new TemporaryFolder();

  private final Clock clock = Clock.fixed( Instant.parse( "2026-12-23T09:00:00Z" ), ZoneOffset.UTC );
  private RunGrants grants;
  private RunGrantsResource resource;
  private ConnectorRegistry registry;
  private Path system;
  private Path plugin;
  private Path h2;
  private final List<String> asOwner = new ArrayList<>();
  private KeyPair key;
  private int nonce;

  @Before
  public void setUp() throws Exception {
    system = tmp.newFolder( "system" ).toPath();
    h2 = Path.of( org.h2.Driver.class.getProtectionDomain().getCodeSource().getLocation().toURI() );
    plugin = system.resolve( "connector-bundled" );
    Path folder = Files.createDirectories( plugin.resolve( "connectors/bundled/lib" ) ).getParent();
    Files.writeString( folder.resolve( "connector.json" ), """
      {"descriptorVersion":1,"id":"bundled","name":"bundled","category":"database","kind":"jdbc",
       "jdbc":{"driverClass":"org.h2.Driver","urlTemplate":"jdbc:h2:mem:{database}","urlPrefixes":["jdbc:h2:mem:"]},
       "driver":{"source":"bundled"},
       "properties":[{"name":"database","label":"Database","type":"string","required":true}],
       "capabilities":["read","test"]}
      """ );
    Files.copy( h2, plugin.resolve( JAR ) );
    // as the plugin manager writes it at install (CWBA-799)
    Files.writeString( plugin.resolve( InstalledFiles.FILE ), CustomerDrivers.sha256( plugin.resolve( DESCRIPTOR ) )
      + "  " + DESCRIPTOR + "\n" + CustomerDrivers.sha256( h2 ) + "  " + JAR + "\n" );
    registry = ConnectorRegistry.load( system, ConnectorRegistry.Options.defaults() );
    assertEquals( String.valueOf( registry.problems() ), 1, registry.connectors().size() );
    grants = RunGrantsTestAccess.create( clock, Duration.ofHours( 24 ) );
    RunGrantsResource.CALLS.clear();
    resource = new RunGrantsResource( grants, ( owner, connector, name ) -> {
      asOwner.add( owner + ":" + connector + "/" + name );
      return switch ( name ) {
        case "shop" -> "bundled".equals( connector )
          ? Optional.of( new ConnectionResolver.Resolved( "jdbc:h2:mem:shop", Map.of() ) ) : Optional.empty();
        case "vault" -> throw new ServerConnectionResolver.ServerOnlyException();
        default -> Optional.empty();
      };
    }, clock );
    resource.connectors = () -> Optional.of( registry );
    resource.systemRoot = () -> Optional.of( system );
    key = KeyPairGenerator.getInstance( "Ed25519" ).generateKeyPair();
  }

  @After
  public void tearDown() {
    registry.close();
  }

  private String bound( String... names ) throws Exception {
    List<GrantScope.Entry> entries = new ArrayList<>();
    for ( String n : names ) {
      entries.add( new GrantScope.Entry( GrantScope.Kind.JDBC, n, GrantScope.Access.READ ) );
    }
    String grant = grants.mint( "run-9", "suzy", RunGrants.Family.CONNECTORS, GrantScope.of( entries, List.of() ) );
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

  private Response list( String id, String type ) throws Exception {
    byte[] body = JSON.writeValueAsBytes( Map.of( "type", type ) );
    return resource.connectorFiles( body, request( "POST", "connectors", null, body, null, id ) );
  }

  private Response content( String id, String type, String file ) throws Exception {
    String q = "type=" + type + "&file=" + file;
    return resource.connectorContent( type, file, request( "GET", "connectors/content", q, new byte[ 0 ], null, id ) );
  }

  private static String code( Response r ) throws Exception {
    return JSON.readTree( (String) r.getEntity() ).get( "code" ).asText();
  }

  @Test
  public void aCoveredRunGetsThePluginsCheckedFiles() throws Exception {
    String id = bound( "vault", "shop" );
    Response r = list( id, TYPE );
    assertEquals( (String) r.getEntity(), 200, r.getStatus() );
    JsonNode answer = JSON.readTree( (String) r.getEntity() );
    assertEquals( "connector-bundled", answer.get( "plugin" ).asText() );
    assertEquals( "bundled", answer.get( "connector" ).asText() );
    assertEquals( 2, answer.get( "files" ).size() );
    Map<String, String> files = new java.util.TreeMap<>();
    answer.get( "files" ).forEach( f -> files.put( f.get( "path" ).asText(), f.get( "sha256" ).asText() ) );
    assertEquals( CustomerDrivers.sha256( h2 ), files.get( JAR ) );
    assertTrue( files.containsKey( DESCRIPTOR ) );

    Response c = content( id, TYPE, JAR );
    assertEquals( 200, c.getStatus() );
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    ( (StreamingOutput) c.getEntity() ).write( out );
    assertArrayEquals( Files.readAllBytes( h2 ), out.toByteArray() );
  }

  @Test
  public void aPluginTurnedOffOrBeingRemovedIsNotGiven() throws Exception {
    String id = bound( "shop" );
    for ( String marker : RunGrantsResource.NOT_IN_USE ) {
      Path m = Files.createFile( plugin.resolve( marker ) );
      Response r = list( id, TYPE );
      assertEquals( marker, 404, r.getStatus() );
      assertEquals( "NOT_IN_USE", code( r ) );
      assertTrue( ( (String) r.getEntity() ).contains( "turned off or removed" ) );
      assertEquals( marker, 404, content( id, TYPE, JAR ).getStatus() );
      Files.delete( m );
    }
    assertEquals( 200, list( id, TYPE ).getStatus() );
  }

  @Test
  public void aRunWhoseGrantCoversNoConnectionOfTheConnectorGetsNothing() throws Exception {
    String id = bound( "vault", "gone" );
    Response r = list( id, TYPE );
    assertEquals( 403, r.getStatus() );
    assertEquals( "NOT_COVERED", code( r ) );
    assertEquals( 403, content( id, TYPE, JAR ).getStatus() );
  }

  @Test
  public void onlyFilesThePackageInstalledAreGiven() throws Exception {
    String id = bound( "shop" );
    assertEquals( 404, content( id, TYPE, "../connector-bundled/" + JAR ).getStatus() );
    assertEquals( 404, content( id, TYPE, InstalledFiles.FILE ).getStatus() );
    Files.writeString( plugin.resolve( "connectors/bundled/lib/extra.jar" ), "x" );
    Response r = list( id, TYPE );
    assertEquals( 409, r.getStatus() );
    assertEquals( "NOT_CHECKED", code( r ) );
    Files.delete( plugin.resolve( "connectors/bundled/lib/extra.jar" ) );
    Files.delete( plugin.resolve( InstalledFiles.FILE ) );
    assertEquals( 409, list( id, TYPE ).getStatus() );
  }

  @Test
  public void anUnknownOrMalformedTypeAndABadGrantAreRefused() throws Exception {
    String id = bound( "shop" );
    assertEquals( 404, list( id, "CONNECTOR_NOSUCH" ).getStatus() );
    assertEquals( 400, list( id, "postgresql" ).getStatus() );
    assertEquals( 401, list( "no-such-grant", TYPE ).getStatus() );
    assertTrue( "no connection is looked at", asOwner.isEmpty() );
  }
}
