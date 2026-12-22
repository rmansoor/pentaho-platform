/*! ******************************************************************************
 *
 * Pentaho
 *
 * Copyright (C) 2026 by Hitachi Vantara, LLC : http://www.pentaho.com
 *
 * Use of this software is governed by the Business Source License included
 * in the LICENSE.TXT file.
 *
 * Change Date: 2029-07-20
 ******************************************************************************/

package org.pentaho.platform.plugin.cloudstorage;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.ws.rs.core.Response;
import org.junit.Test;

import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/** The connections API answers as it did in data-access: {@code {code, message, path?, problems?}} with the status. */
public class ConnectionsResourceTest {
  private final ObjectMapper mapper = new ObjectMapper();

  private JsonNode body( Response r ) throws Exception {
    return mapper.readTree( (String) r.getEntity() );
  }

  @Test
  public void refusalsKeepTheirCodePathAndProblems() throws Exception {
    Response r = ConnectionsResource.respond( () -> {
      throw new ApiException( ApiException.Code.IN_USE, "", "1 dataset reads from Sales",
        List.of( new ApiException.Problem( "datasets.d1", "D1 (suzy)" ) ), null );
    } );
    assertEquals( 409, r.getStatus() );
    JsonNode b = body( r );
    assertEquals( "in-use", b.get( "code" ).asText() );
    assertEquals( "datasets.d1", b.get( "problems" ).get( 0 ).get( "path" ).asText() );
    assertTrue( !b.has( "path" ) );
  }

  @Test
  public void anythingElseIsInternalAndSaysNoMore() throws Exception {
    Response r = ConnectionsResource.respond( () -> {
      throw new IllegalStateException( "a detail that stays in the log" );
    } );
    assertEquals( 500, r.getStatus() );
    assertEquals( "internal", body( r ).get( "code" ).asText() );
    assertTrue( !body( r ).toString().contains( "detail" ) );
  }

  @Test
  public void aBodyThatIsntTheConnectionNamesTheField() throws Exception {
    Response r = ConnectionsResource.respond( () -> {
      ConnectionsResource.read( "{\"name\":\"x\",\"settings\":[ 1 ]}" );
      return null;
    } );
    assertEquals( 400, r.getStatus() );
    assertEquals( "settings", body( r ).get( "path" ).asText() );
    assertTrue( body( r ).get( "message" ).asText().startsWith( "settings: has the wrong type" ) );
    assertEquals( 400, ConnectionsResource.respond( () -> {
      ConnectionsResource.read( "{ not json" );
      return null;
    } ).getStatus() );
  }

  @Test
  public void withoutItsServiceEveryRequestSaysWhy() throws Exception {
    Response r = new ConnectionsResource( () -> null ).list();
    assertEquals( 409, r.getStatus() );
    assertTrue( body( r ).get( "message" ).asText().contains( "older data-access" ) );
  }
}
