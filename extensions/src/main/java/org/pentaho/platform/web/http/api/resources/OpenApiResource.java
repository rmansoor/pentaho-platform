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

import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.CacheControl;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import org.codehaus.enunciate.Facet;
import org.pentaho.platform.api.engine.IAuthorizationPolicy;
import org.pentaho.platform.engine.core.system.PentahoSystem;
import org.pentaho.platform.security.policy.rolebased.actions.AdministerSecurityAction;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

/**
 * The OpenAPI description of this REST API (CWBA-3), for administrators. It is made from the resources in this package
 * when the platform is built (swagger-maven-plugin-jakarta in extensions/pom.xml) and kept in the jar, so it always
 * matches the code it ships with. Plugin APIs aren't in it.
 */
@Path( "/openapi.json" )
public class OpenApiResource {

  static final String SPEC = "/org/pentaho/platform/web/http/api/openapi/openapi.json";

  private final BooleanSupplier administrator;
  private final Supplier<InputStream> spec;

  public OpenApiResource() {
    this( () -> PentahoSystem.get( IAuthorizationPolicy.class ).isAllowed( AdministerSecurityAction.NAME ),
      () -> OpenApiResource.class.getResourceAsStream( SPEC ) );
  }

  OpenApiResource( BooleanSupplier administrator, Supplier<InputStream> spec ) {
    this.administrator = administrator;
    this.spec = spec;
  }

  @GET
  @Produces( MediaType.APPLICATION_JSON )
  @Facet( name = "Unsupported" )
  public Response get() throws IOException {
    if ( !administrator.getAsBoolean() ) {
      return Response.status( Response.Status.FORBIDDEN ).type( MediaType.APPLICATION_JSON )
        .entity( "{\"error\":\"forbidden\",\"message\":\"Only administrators can read the API description.\"}" ).build();
    }
    try ( InputStream in = spec.get() ) {
      if ( in == null ) {
        return Response.status( Response.Status.NOT_FOUND ).type( MediaType.APPLICATION_JSON )
          .entity( "{\"error\":\"not_built\",\"message\":\"This build has no API description.\"}" ).build();
      }
      CacheControl cache = new CacheControl();
      cache.setPrivate( true );
      cache.setNoStore( true );
      return Response.ok( new String( in.readAllBytes(), StandardCharsets.UTF_8 ), MediaType.APPLICATION_JSON )
        .cacheControl( cache ).build();
    }
  }
}
