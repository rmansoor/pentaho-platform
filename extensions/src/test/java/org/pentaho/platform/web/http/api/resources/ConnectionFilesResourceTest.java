/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package org.pentaho.platform.web.http.api.resources;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.crosswalkdata.platform.connectors.ConnectionFiles;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.ws.rs.core.Response;
import java.io.ByteArrayInputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.Optional;
import java.util.Set;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.pentaho.platform.api.engine.IPentahoSession;

/** CWBA-1370: the files of a connection's files folder, for people who may change connections. */
public class ConnectionFilesResourceTest {

  @Rule
  public TemporaryFolder tmp = new TemporaryFolder();

  private final Set<String> granted = new HashSet<>( Set.of( ConnectorsResource.MANAGE_DATA_SOURCES,
    "org.pentaho.repository.create" ) );
  private Path sales;
  private Path other;
  private IPentahoSession session;
  private HttpServletRequest request;

  @Before
  public void setUp() throws Exception {
    sales = tmp.newFolder( "duck", "sales" ).toPath();
    other = tmp.newFolder( "duck", "other" ).toPath();
    session = mock( IPentahoSession.class );
    when( session.getName() ).thenReturn( "suzy" );
    request = mock( HttpServletRequest.class );
    when( request.getRemoteAddr() ).thenReturn( "10.0.0.7" );
  }

  private ConnectorConnectionsResource resource() {
    return new ConnectorConnectionsResource( () -> session, Optional::empty, () -> null, granted::contains,
      ( n, a ) -> Optional.empty(), name -> switch ( name ) {
        case "sales" -> Optional.of( sales );
        case "other" -> Optional.of( other );
        case "postgres" -> throw new ConnectionFiles.Refused( 409, "NO_FILES", "no uploads" );
        default -> Optional.empty();
      }, () -> 1000L );
  }

  private Response put( String connection, String path, String content, boolean replace ) {
    byte[] b = content.getBytes( UTF_8 );
    return resource().upload( connection, path, replace, (long) b.length, new ByteArrayInputStream( b ), request );
  }

  private static JsonNode json( Response r ) throws Exception {
    return new ObjectMapper().readTree( (String) r.getEntity() );
  }

  @Test
  public void uploadListReplaceDelete() throws Exception {
    assertEquals( 200, put( "sales", "orders.csv", "id\n1\n", false ).getStatus() );
    JsonNode list = json( resource().files( "sales", request ) );
    assertEquals( "orders.csv", list.at( "/files/0/path" ).asText() );
    assertEquals( 5, list.at( "/files/0/size" ).asLong() );
    assertEquals( 1000, list.at( "/maxUploadBytes" ).asLong() );
    assertEquals( 409, put( "sales", "orders.csv", "id\n2\n", false ).getStatus() );
    assertEquals( 200, put( "sales", "orders.csv", "id\n2\n", true ).getStatus() );
    assertEquals( "id\n2\n", Files.readString( sales.resolve( "orders.csv" ) ) );
    assertEquals( 204, resource().deleteFile( "sales", "orders.csv", request ).getStatus() );
    assertFalse( Files.exists( sales.resolve( "orders.csv" ) ) );
    assertEquals( "no-store", resource().files( "sales", request ).getHeaderString( "Cache-Control" )
      .replaceAll( ".*(no-store).*", "$1" ) );
  }

  @Test
  public void eachConnectionHasOnlyItsOwnFolder() throws Exception {
    put( "other", "theirs.csv", "x", false );
    assertEquals( 400, put( "sales", "../other/theirs.csv", "y", true ).getStatus() );
    assertEquals( 400, resource().deleteFile( "sales", "../other/theirs.csv", request ).getStatus() );
    assertEquals( "x", Files.readString( other.resolve( "theirs.csv" ) ) );
    assertEquals( 0, json( resource().files( "sales", request ) ).at( "/files" ).size() );
  }

  @Test
  public void refusals() throws Exception {
    assertEquals( 400, put( "sales", "a\\b.csv", "x", false ).getStatus() );
    assertEquals( 400, put( "sales", "/tmp/a.csv", "x", false ).getStatus() );
    assertEquals( 415, put( "sales", "run.sh", "x", false ).getStatus() );
    assertEquals( "FILE_TYPE", json( put( "sales", "run.sh", "x", false ) ).at( "/code" ).asText() );
    assertEquals( 413, put( "sales", "big.csv", "x".repeat( 1001 ), false ).getStatus() );
    // a body longer than it said is still stopped at the limit
    assertEquals( 413, resource().upload( "sales", "big.csv", false, 10L,
      new ByteArrayInputStream( new byte[ 5000 ] ), request ).getStatus() );
    assertEquals( 404, put( "nothere", "a.csv", "x", false ).getStatus() );
    assertEquals( 404, resource().files( "nothere", request ).getStatus() );
    assertEquals( 409, put( "postgres", "a.csv", "x", false ).getStatus() );
    assertEquals( "NO_FILES", json( resource().files( "postgres", request ) ).at( "/code" ).asText() );
    try ( var s = Files.list( sales ) ) {
      assertEquals( 0, s.count() );
    }
  }

  /** Only Manage Data Sources, or only Create Content: listing, uploading and deleting are all refused. */
  private void refusedWithOnly( String kept ) throws Exception {
    put( "sales", "orders.csv", "x", false );
    granted.retainAll( Set.of( kept ) );
    Response list = resource().files( "sales", request );
    assertEquals( 403, list.getStatus() );
    assertEquals( "FORBIDDEN", json( list ).at( "/code" ).asText() );
    assertFalse( ( (String) list.getEntity() ).contains( "orders.csv" ) );
    assertEquals( 403, put( "sales", "new.csv", "x", false ).getStatus() );
    assertEquals( 403, resource().deleteFile( "sales", "orders.csv", request ).getStatus() );
    assertTrue( Files.exists( sales.resolve( "orders.csv" ) ) );
    assertFalse( Files.exists( sales.resolve( "new.csv" ) ) );
  }

  @Test
  public void onlyManageDataSourcesCantEvenList() throws Exception {
    refusedWithOnly( ConnectorsResource.MANAGE_DATA_SOURCES );
  }

  @Test
  public void onlyCreateContentCantEvenList() throws Exception {
    refusedWithOnly( "org.pentaho.repository.create" );
  }
}
