/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.helix.samples;

import static jakarta.ws.rs.core.MediaType.APPLICATION_JSON;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.CacheControl;
import jakarta.ws.rs.core.Response;
import java.io.IOException;
import java.nio.file.Paths;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.function.BooleanSupplier;
import org.codehaus.enunciate.Facet;
import org.pentaho.platform.api.engine.IAuthorizationPolicy;
import org.pentaho.platform.engine.core.system.PentahoSystem;
import org.pentaho.platform.security.policy.rolebased.actions.AdministerSecurityAction;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * CWBA-1123: the installed samples packages and the sample users they offer, for the console's Sample users dialog,
 * which is offered only when there is one.
 *
 * <p>{@code GET /api/system/sample-packages}: {@code {"packages": [{"id", "version", "business", "sampleUsers": [{"name",
 * "roles"}]}]}}. Names and roles only: no password, no file path. 403 for anyone without Administer Security.
 */
@Path( "/system/sample-packages" )
public class SamplePackagesResource {

  private static final Logger log = LoggerFactory.getLogger( SamplePackagesResource.class );
  private static final ObjectMapper JSON = new ObjectMapper();

  private final BooleanSupplier administrator;
  private final Callable<List<SamplePackages.Offer>> offers;

  public SamplePackagesResource() {
    this( SamplePackagesResource::canAdminister, () -> SamplePackages.offers( new PlatformSamplesEnvironment(
      Paths.get( PentahoSystem.getApplicationContext().getSolutionPath( "system" ) ), null ) ) );
  }

  SamplePackagesResource( BooleanSupplier administrator, Callable<List<SamplePackages.Offer>> offers ) {
    this.administrator = administrator;
    this.offers = offers;
  }

  @GET
  @Produces( APPLICATION_JSON )
  @Facet( name = "Unsupported" )
  public Response list() {
    if ( !administrator.getAsBoolean() ) {
      return Response.status( Response.Status.FORBIDDEN ).build();
    }
    List<SamplePackages.Offer> found;
    try {
      found = offers.call();
    } catch ( IOException | RuntimeException e ) {
      log.warn( "Samples packages: the installed packages can't be listed: {}", e.toString() );
      return Response.status( Response.Status.SERVICE_UNAVAILABLE ).build();
    } catch ( Exception e ) {
      log.warn( "Samples packages: the installed packages can't be listed: {}", e.toString() );
      return Response.status( Response.Status.SERVICE_UNAVAILABLE ).build();
    }
    ObjectNode out = JSON.createObjectNode();
    ArrayNode packages = out.putArray( "packages" );
    for ( SamplePackages.Offer o : found ) {
      ObjectNode p = packages.addObject();
      p.put( "id", o.id() );
      p.put( "version", o.version() );
      p.put( "business", o.business() );
      ArrayNode users = p.putArray( "sampleUsers" );
      for ( SamplePackages.SampleUser u : o.users() ) {
        ObjectNode n = users.addObject();
        n.put( "name", u.name() );
        u.roles().forEach( n.putArray( "roles" )::add );
      }
    }
    CacheControl none = new CacheControl();
    none.setNoStore( true );
    return Response.ok( out.toString(), APPLICATION_JSON ).cacheControl( none ).build();
  }

  private static boolean canAdminister() {
    IAuthorizationPolicy policy = PentahoSystem.get( IAuthorizationPolicy.class );
    return policy != null && policy.isAllowed( AdministerSecurityAction.NAME );
  }
}
