/* SPDX-FileCopyrightText: 2027 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.platform.web;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.ws.rs.core.Response;
import org.junit.After;
import org.junit.Test;
import org.pentaho.platform.api.engine.IPentahoSession;
import org.pentaho.platform.engine.core.system.PentahoSessionHolder;

import java.util.List;
import java.util.Map;

/** CWBA-1131: GET /api/helix/hidden serves the bootstrap's hidden block alone, for the signed-in user. */
public class HelixHiddenResourceTest {

  @After
  public void noSession() {
    PentahoSessionHolder.removeSession();
  }

  private static void signedIn( boolean authenticated ) {
    IPentahoSession session = mock( IPentahoSession.class );
    when( session.isAuthenticated() ).thenReturn( authenticated );
    when( session.getName() ).thenReturn( "suzy" );
    PentahoSessionHolder.setSession( session );
  }

  @Test
  public void servesTheHiddenBlockAndIsNeverCached() throws Exception {
    signedIn( true );
    Response r = new HelixHiddenResource( () -> Map.of( "menus", List.of( Map.of( "id", "admin.perspective.overlay.x",
      "reason", "permission" ) ), "newItems", List.of(), "adminTabs", List.of(), "contentTypes", Map.of() ) ).hidden();
    assertEquals( 200, r.getStatus() );
    JsonNode body = new ObjectMapper().readTree( (String) r.getEntity() );
    assertEquals( "permission", body.get( "menus" ).get( 0 ).get( "reason" ).asText() );
    assertTrue( r.getHeaderString( "Cache-Control" ).contains( "no-store" ) );
    assertTrue( r.getHeaderString( "Cache-Control" ).contains( "private" ) );
  }

  @Test
  public void hidesNothingWhenTheBlockCantBeRead() throws Exception {
    signedIn( true );
    Response r = new HelixHiddenResource( () -> {
      throw new IllegalStateException( "no access rules" );
    } ).hidden();
    JsonNode body = new ObjectMapper().readTree( (String) r.getEntity() );
    assertEquals( 0, body.get( "menus" ).size() );
    assertEquals( 0, body.get( "contentTypes" ).size() );
  }

  @Test
  public void answers401WithoutASignedInUser() {
    assertEquals( 401, new HelixHiddenResource( Map::of ).hidden().getStatus() );
    signedIn( false );
    assertEquals( 401, new HelixHiddenResource( Map::of ).hidden().getStatus() );
  }
}
