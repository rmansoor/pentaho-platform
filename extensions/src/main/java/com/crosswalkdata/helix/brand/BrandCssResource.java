/* SPDX-FileCopyrightText: 2027 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.helix.brand;

import jakarta.ws.rs.GET;
import jakarta.ws.rs.HeaderParam;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.EntityTag;
import jakarta.ws.rs.core.Response;
import org.codehaus.enunciate.Facet;

/**
 * GET /api/helix/brand.css (CWBA-1483): the published brand's --hx-* tokens, for anyone (the sign-in page loads it).
 * Its own root resource: /helix/brand.css is not under {@link BrandResource}'s /helix/brand.
 */
@Path( "/helix/brand.css" )
@Facet( name = "Unsupported" )
public class BrandCssResource {

  private final BrandService injected;

  public BrandCssResource() {
    this( null );
  }

  BrandCssResource( BrandService service ) {
    this.injected = service;
  }

  @GET
  @Produces( "text/css" )
  public Response getCss( @HeaderParam( "If-None-Match" ) String ifNoneMatch ) {
    BrandService.Snapshot s = ( injected != null ? injected : BrandService.forServer() ).published();
    if ( BrandResource.matches( ifNoneMatch, s.hash() ) ) {
      return Response.notModified( new EntityTag( s.hash() ) ).header( "Cache-Control", BrandResource.PUBLIC_CACHE )
        .build();
    }
    return Response.ok( s.css(), "text/css; charset=utf-8" ).tag( new EntityTag( s.hash() ) )
      .header( "Cache-Control", BrandResource.PUBLIC_CACHE ).header( "X-Content-Type-Options", "nosniff" ).build();
  }
}
