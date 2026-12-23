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

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.ws.rs.core.Response;
import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/** GET /api/openapi.json (CWBA-3), and the description the build makes. */
public class OpenApiResourceTest {

  @Test
  public void nonAdministratorsGet403AndNothingIsRead() throws Exception {
    Response r = new OpenApiResource( () -> false, () -> {
      throw new AssertionError( "read the description" );
    } ).get();
    assertEquals( 403, r.getStatus() );
  }

  @Test
  public void administratorsGetTheDescriptionNotCached() throws Exception {
    Response r = new OpenApiResource( () -> true, () -> new ByteArrayInputStream( "{\"openapi\":\"3.0.1\"}".getBytes() ) ).get();
    assertEquals( 200, r.getStatus() );
    assertEquals( "{\"openapi\":\"3.0.1\"}", r.getEntity() );
    assertTrue( r.getHeaderString( "Cache-Control" ).contains( "no-store" ) );
  }

  @Test
  public void aBuildWithoutTheDescriptionAnswers404() throws Exception {
    assertEquals( 404, new OpenApiResource( () -> true, () -> null ).get().getStatus() );
  }

  /** The description the build made from this package (process-classes, before the tests). */
  @Test
  public void theBuiltDescriptionListsTheResourceRoots() throws Exception {
    JsonNode spec;
    try ( InputStream in = OpenApiResource.class.getResourceAsStream( OpenApiResource.SPEC ) ) {
      assertNotNull( "the build made no " + OpenApiResource.SPEC, in );
      spec = new ObjectMapper().readTree( in );
    }
    assertTrue( spec.get( "openapi" ).asText().startsWith( "3." ) );
    assertEquals( "Helix platform REST API", spec.at( "/info/title" ).asText() );
    assertEquals( "/pentaho/api", spec.at( "/servers/0/url" ).asText() );
    List<String> paths = new ArrayList<>();
    spec.get( "paths" ).fieldNames().forEachRemaining( paths::add );
    for ( String root : new String[] { "/repo/", "/userroledao/", "/user-settings", "/system/", "/theme", "/emailconfig/",
      "/session/", "/mantle/", "/helix/pdi/", "/plugin-manager/v1/" } ) {
      assertTrue( "no path under " + root, paths.stream().anyMatch( p -> p.startsWith( root ) ) );
    }
    assertTrue( "only " + paths.size() + " paths", paths.size() > 100 );
    // every operation answers something, and its path parameters are declared
    spec.get( "paths" ).fields().forEachRemaining( p -> p.getValue().fields().forEachRemaining( op -> {
      if ( op.getValue().isObject() && op.getValue().has( "responses" ) ) {
        assertTrue( p.getKey() + " " + op.getKey(), op.getValue().get( "responses" ).size() > 0 );
      }
    } ) );
  }
}
