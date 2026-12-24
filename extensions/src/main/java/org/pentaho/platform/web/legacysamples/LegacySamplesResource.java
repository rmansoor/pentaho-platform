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

package org.pentaho.platform.web.legacysamples;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.CacheControl;
import jakarta.ws.rs.core.Response;
import org.codehaus.enunciate.Facet;
import org.pentaho.platform.api.engine.IAuthorizationPolicy;
import org.pentaho.platform.engine.core.system.PentahoSystem;
import org.pentaho.platform.security.policy.rolebased.actions.AdministerSecurityAction;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

import static jakarta.ws.rs.core.MediaType.APPLICATION_JSON;

/**
 * CWBA-525 step 5: the old samples' clean-up, for administrators ({@link LegacySamples}).
 *
 * <p>{@code GET /api/system/legacy-samples}: the preview, what would go and what stays, each with its reason.
 * {@code POST} with {@code {"dryRun": true}} answers the same without removing anything (for tests); without it,
 * removes what the preview says goes. The console shows the preview first and removes only when the administrator
 * says so. 403 for anyone without Administer Security.
 *
 * <p>Answers: {@code {"items": [{"kind", "name", "remove", "reason"}], "dryRun", "applied"}}. No password or hash is
 * ever in an answer or a log line.
 */
@Path( "/system/legacy-samples" )
public class LegacySamplesResource {

  private static final Logger log = LoggerFactory.getLogger( LegacySamplesResource.class );
  private static final ObjectMapper JSON = new ObjectMapper();

  private final BooleanSupplier administrator;
  private final Supplier<LegacySamples> samples;

  public LegacySamplesResource() {
    this( LegacySamplesResource::canAdminister,
      () -> new LegacySamples( new PlatformEnvironment(), LegacySamples.Manifest.shipped() ) );
  }

  LegacySamplesResource( BooleanSupplier administrator, Supplier<LegacySamples> samples ) {
    this.administrator = administrator;
    this.samples = samples;
  }

  @GET
  @Produces( APPLICATION_JSON )
  @Facet( name = "Unsupported" )
  public Response preview() {
    if ( !administrator.getAsBoolean() ) {
      return Response.status( Response.Status.FORBIDDEN ).build();
    }
    return answer( samples.get().preview() );
  }

  /** Body {@code {"dryRun": true|false}}; an empty body is a real removal. */
  @POST
  @Consumes( APPLICATION_JSON )
  @Produces( APPLICATION_JSON )
  @Facet( name = "Unsupported" )
  public Response remove( String body ) {
    if ( !administrator.getAsBoolean() ) {
      return Response.status( Response.Status.FORBIDDEN ).build();
    }
    boolean dryRun;
    try {
      JsonNode j = JSON.readTree( body == null || body.isBlank() ? "{}" : body );
      dryRun = j.path( "dryRun" ).asBoolean( false );
    } catch ( Exception e ) {
      return Response.status( Response.Status.BAD_REQUEST ).build();
    }
    try {
      return answer( samples.get().remove( dryRun ) );
    } catch ( RuntimeException e ) {
      log.error( "Old samples clean-up stopped: {}", e.getMessage(), e );
      ObjectNode err = JSON.createObjectNode();
      err.put( "error", e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage() );
      return Response.serverError().entity( err.toString() ).type( APPLICATION_JSON ).build();
    }
  }

  private static Response answer( LegacySamples.Report r ) {
    ObjectNode out = JSON.createObjectNode();
    ArrayNode items = out.putArray( "items" );
    for ( LegacySamples.Item i : r.items() ) {
      ObjectNode n = items.addObject();
      n.put( "kind", i.kind() );
      n.put( "name", i.name() );
      n.put( "remove", i.remove() );
      n.put( "reason", i.reason() );
    }
    out.put( "dryRun", r.dryRun() );
    out.put( "applied", r.applied() );
    CacheControl none = new CacheControl();
    none.setNoStore( true );
    return Response.ok( out.toString(), APPLICATION_JSON ).cacheControl( none ).build();
  }

  private static boolean canAdminister() {
    IAuthorizationPolicy policy = PentahoSystem.get( IAuthorizationPolicy.class );
    return policy != null && policy.isAllowed( AdministerSecurityAction.NAME );
  }
}
