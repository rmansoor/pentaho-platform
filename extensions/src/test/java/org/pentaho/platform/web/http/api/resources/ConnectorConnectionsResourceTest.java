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
import static org.junit.Assert.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.ws.rs.core.Response;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.pentaho.helix.connector.spi.ConnectorException;
import org.pentaho.helix.plugins.connector.runtime.ConnectionResolver;
import org.pentaho.helix.plugins.connector.runtime.ConnectorRegistry;
import jakarta.servlet.http.HttpServletRequest;
import org.pentaho.platform.api.engine.IPentahoSession;
import org.pentaho.platform.plugin.services.connectors.ServerConnectionResolver;

/** CWBA-624c: the PDI designer gets a JDBC connection's details by name, as the signed-in user, never cached. */
public class ConnectorConnectionsResourceTest {

  @Rule
  public TemporaryFolder tmp = new TemporaryFolder();

  private ConnectorRegistry registry;
  private IPentahoSession session;
  private final Set<String> granted = new HashSet<>( Set.of( "org.pentaho.repository.create",
    "org.pentaho.repository.use-shared-connections" ) );
  private HttpServletRequest request;
  private final List<String> asked = new ArrayList<>();
  private ConnectionResolver resolver;

  @Before
  public void setUp() throws Exception {
    Path folder = Files.createDirectories( tmp.newFolder( "system" ).toPath().resolve( "connector-h2/connectors/h2" ) );
    Files.writeString( folder.resolve( "connector.json" ), """
      {"descriptorVersion":1,"id":"h2","name":"H2","category":"database","kind":"jdbc",
       "jdbc":{"driverClass":"org.h2.Driver","urlTemplate":"jdbc:h2:mem:{database}","urlPrefixes":["jdbc:h2:mem:"]},
       "properties":[{"name":"database","label":"Database","type":"string","required":true,"group":"basic"},
                     {"name":"password","label":"Password","type":"string","secret":true,"group":"auth"}],
       "capabilities":["read"]}
      """ );
    Files.createDirectories( folder.resolve( "lib" ) );
    Path h2 = Path.of( org.h2.Driver.class.getProtectionDomain().getCodeSource().getLocation().toURI() );
    Files.copy( h2, folder.resolve( "lib/h2.jar" ) );
    registry = ConnectorRegistry.load( folder.getParent().getParent().getParent(), ConnectorRegistry.Options.defaults() );
    session = mock( IPentahoSession.class );
    when( session.isAuthenticated() ).thenReturn( true );
    when( session.getName() ).thenReturn( "suzy" );
    request = mock( HttpServletRequest.class );
    when( request.getRemoteAddr() ).thenReturn( "10.0.0.7" );
    resolver = ( connector, name ) -> {
      asked.add( connector + "/" + name );
      return switch ( name ) {
        case "sales" -> Optional.of( new ConnectionResolver.Resolved( "jdbc:h2:mem:sales",
          Map.of( "user", "sa", "password", "pw" ) ) );
        case "locked" -> throw new ConnectorException( ConnectorException.Reason.AUTH, "you may not use it" );
        case "vault" -> throw new ServerConnectionResolver.ServerOnlyException();
        case "broken" -> throw new ConnectorException( ConnectorException.Reason.CONFIG, "its secret settings can't be read" );
        default -> Optional.empty();
      };
    };
  }

  @After
  public void tearDown() {
    registry.close();
  }

  private Response ask( String body ) {
    return new ConnectorConnectionsResource( () -> session, () -> Optional.of( registry ), () -> resolver,
      granted::contains ).resolve( body, request );
  }

  private static JsonNode json( Response r ) throws Exception {
    return new ObjectMapper().readTree( (String) r.getEntity() );
  }

  @Test
  public void aConnectionTheUserMayUseComesBackUncached() throws Exception {
    Response r = ask( "{\"connector\":\"h2\",\"name\":\"sales\"}" );
    assertEquals( 200, r.getStatus() );
    JsonNode body = json( r );
    assertEquals( "jdbc:h2:mem:sales", body.get( "url" ).asText() );
    assertEquals( "sa", body.get( "properties" ).get( "user" ).asText() );
    String cache = r.getHeaderString( "Cache-Control" );
    assertTrue( cache, cache.contains( "no-store" ) );
    assertEquals( "no-cache", r.getHeaderString( "Pragma" ) );
    assertEquals( List.of( "h2/sales" ), asked );
  }

  @Test
  public void anUnknownConnectionOrConnectorIs404() {
    assertEquals( 404, ask( "{\"connector\":\"h2\",\"name\":\"nobody\"}" ).getStatus() );
    assertEquals( 404, ask( "{\"connector\":\"oracle\",\"name\":\"sales\"}" ).getStatus() );
    assertEquals( List.of( "h2/nobody" ), asked );
  }

  @Test
  public void refusalsSayWhyWithoutValues() throws Exception {
    Response locked = ask( "{\"connector\":\"h2\",\"name\":\"locked\"}" );
    assertEquals( 403, locked.getStatus() );
    assertEquals( "you may not use it", json( locked ).get( "message" ).asText() );
    Response broken = ask( "{\"connector\":\"h2\",\"name\":\"broken\"}" );
    assertEquals( 409, broken.getStatus() );
    assertEquals( "CONFIG", json( broken ).get( "code" ).asText() );
  }

  @Test
  public void onlySignedInUsersWithCreateContent() throws Exception {
    granted.clear();
    Response r = ask( "{\"connector\":\"h2\",\"name\":\"sales\"}" );
    assertEquals( 403, r.getStatus() );
    assertTrue( json( r ).get( "message" ).asText().contains( "Create Content" ) );
    when( session.isAuthenticated() ).thenReturn( false );
    assertEquals( 401, ask( "{\"connector\":\"h2\",\"name\":\"sales\"}" ).getStatus() );
    session = null;
    assertEquals( 401, ask( "{\"connector\":\"h2\",\"name\":\"sales\"}" ).getStatus() );
    assertTrue( asked.isEmpty() );
  }

  @Test
  public void aBadRequestIs400() {
    assertEquals( 400, ask( "" ).getStatus() );
    assertEquals( 400, ask( "{\"connector\":\"h2\"}" ).getStatus() );
    assertEquals( 400, ask( "{\"connector\":\"h2\",\"name\":7}" ).getStatus() );
    assertEquals( 400, ask( "not json" ).getStatus() );
  }

  @Test
  public void withoutUseSharedConnectionsTheAnswerIsTheNotFoundBody() throws Exception {
    Response missing = ask( "{\"connector\":\"h2\",\"name\":\"nobody\"}" );
    granted.remove( "org.pentaho.repository.use-shared-connections" );
    Response refused = ask( "{\"connector\":\"h2\",\"name\":\"sales\"}" );
    assertEquals( 404, missing.getStatus() );
    assertEquals( 403, refused.getStatus() );
    assertEquals( missing.getEntity(), refused.getEntity() );
    assertEquals( List.of( "h2/nobody" ), asked );
    // administrators may, as the repository unmasks passwords for them
    granted.add( "org.pentaho.security.administerSecurity" );
    assertEquals( 200, ask( "{\"connector\":\"h2\",\"name\":\"sales\"}" ).getStatus() );
    String cache = refused.getHeaderString( "Cache-Control" );
    assertTrue( cache, cache.contains( "no-store" ) );
  }

  @Test
  public void withUseSharedConnectionsItResolves() {
    assertEquals( 200, ask( "{\"connector\":\"h2\",\"name\":\"sales\"}" ).getStatus() );
  }

  @Test
  public void aConnectionKeptOnTheServerIsRefused() throws Exception {
    Response r = ask( "{\"connector\":\"h2\",\"name\":\"vault\"}" );
    assertEquals( 403, r.getStatus() );
    assertEquals( "SERVER_ONLY", json( r ).get( "code" ).asText() );
    assertTrue( r.getHeaderString( "Cache-Control" ).contains( "no-store" ) );
  }

  @Test
  public void theAuditNamesTheClientSafely() {
    assertEquals( "10.0.0.7", ConnectorConnectionsResource.client( request ) );
    when( request.getRemoteAddr() ).thenReturn( "1.2.3.4\nforged=1" );
    assertEquals( "1.2.3.4_forged_1", ConnectorConnectionsResource.client( request ) );
    assertEquals( "unknown", ConnectorConnectionsResource.client( null ) );
  }

  @Test
  public void theDesignerGetsANativeConnectionSharedWithTheUserForThatAccess() throws Exception {
    List<String> natives = new ArrayList<>();
    java.util.function.Function<String, Response> askNative = body -> new ConnectorConnectionsResource( () -> session,
      () -> Optional.of( registry ), () -> resolver, granted::contains, ( name, access ) -> {
        natives.add( name + ":" + access );
        return switch ( name ) {
          case "lake" -> Optional.of( new org.pentaho.helix.plugins.connector.runtime.NativeConnectionResolver.Resolved(
            "memkit", java.util.Map.of( "store", "s" ), java.util.Map.of( "token", "tok" ) ) );
          case "vault" -> throw new org.pentaho.platform.plugin.services.connectors.ServerConnectionResolver
            .ServerOnlyException();
          default -> Optional.empty();
        };
      } ).resolveNative( body, null );
    Response ok = askNative.apply( "{\"name\":\"lake\",\"access\":\"WRITE\"}" );
    assertEquals( 200, ok.getStatus() );
    assertEquals( "tok", json( ok ).get( "secrets" ).get( "token" ).asText() );
    assertTrue( ok.getHeaderString( "Cache-Control" ).contains( "no-store" ) );
    assertEquals( List.of( "lake:WRITE" ), natives );
    assertEquals( "SERVER_ONLY", json( askNative.apply( "{\"name\":\"vault\",\"access\":\"READ\"}" ) )
      .get( "code" ).asText() );
    assertEquals( 404, askNative.apply( "{\"name\":\"payroll\",\"access\":\"READ\"}" ).getStatus() );
    assertEquals( 400, askNative.apply( "{\"name\":\"lake\",\"access\":\"DELETE\"}" ).getStatus() );
    granted.remove( "org.pentaho.repository.create" );
    assertEquals( 403, askNative.apply( "{\"name\":\"lake\",\"access\":\"READ\"}" ).getStatus() );
  }
}
