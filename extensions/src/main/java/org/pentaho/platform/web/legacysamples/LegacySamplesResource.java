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
  /** CWBA-1124: the second set, the 1.0 business samples: preview (false) or remove (true), dry run or not. */
  private final java.util.function.BiFunction<Boolean, Boolean, LegacySamples.Report> businessSamples;

  public LegacySamplesResource() {
    this( LegacySamplesResource::canAdminister,
      () -> new LegacySamples( new PlatformEnvironment(), LegacySamples.Manifest.shipped() ),
      ( remove, dryRun ) -> com.crosswalkdata.helix.samples.BusinessSamples.run( new PlatformEnvironment(),
        com.crosswalkdata.helix.samples.BusinessSamples.shipped(), LegacySamplesResource::packageInstalled, remove, dryRun ) );
  }

  LegacySamplesResource( BooleanSupplier administrator, Supplier<LegacySamples> samples,
                         java.util.function.BiFunction<Boolean, Boolean, LegacySamples.Report> businessSamples ) {
    this.administrator = administrator;
    this.samples = samples;
    this.businessSamples = businessSamples;
  }

  /** {@code ?set=business-1.0}: the 1.0 business samples (CWBA-1124); without it, the old samples (CWBA-525). */
  @GET
  @Produces( APPLICATION_JSON )
  @Facet( name = "Unsupported" )
  public Response preview( @jakarta.ws.rs.QueryParam( "set" ) String set ) {
    if ( !administrator.getAsBoolean() ) {
      return Response.status( Response.Status.FORBIDDEN ).build();
    }
    if ( set != null && !set.isEmpty() && !com.crosswalkdata.helix.samples.BusinessSamples.SET.equals( set ) ) {
      return Response.status( Response.Status.NOT_FOUND ).build();
    }
    return answer( com.crosswalkdata.helix.samples.BusinessSamples.SET.equals( set ) ? businessSamples.apply( false, true ) : samples.get().preview() );
  }

  /** Body {@code {"dryRun": true|false}}; an empty body is a real removal. */
  @POST
  @Consumes( APPLICATION_JSON )
  @Produces( APPLICATION_JSON )
  @Facet( name = "Unsupported" )
  public Response remove( @jakarta.ws.rs.QueryParam( "set" ) String set, String body ) {
    if ( !administrator.getAsBoolean() ) {
      return Response.status( Response.Status.FORBIDDEN ).build();
    }
    if ( set != null && !set.isEmpty() && !com.crosswalkdata.helix.samples.BusinessSamples.SET.equals( set ) ) {
      return Response.status( Response.Status.NOT_FOUND ).build();
    }
    boolean dryRun;
    try {
      JsonNode j = JSON.readTree( body == null || body.isBlank() ? "{}" : body );
      dryRun = j.path( "dryRun" ).asBoolean( false );
    } catch ( Exception e ) {
      return Response.status( Response.Status.BAD_REQUEST ).build();
    }
    try {
      return answer( com.crosswalkdata.helix.samples.BusinessSamples.SET.equals( set ) ? businessSamples.apply( true, dryRun )
        : samples.get().remove( dryRun ) );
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

  /** A business's samples package is installed (the Plugin Manager has it) or has a record: the package looks after it. */
  private static boolean packageInstalled( String id ) {
    try {
      java.nio.file.Path system = java.nio.file.Paths.get( PentahoSystem.getApplicationContext().getSolutionPath( "system" ) );
      com.crosswalkdata.helix.samples.PlatformSamplesEnvironment env =
        new com.crosswalkdata.helix.samples.PlatformSamplesEnvironment( system, null );
      return env.isInstalled( id ) || env.readRecord( id ).isPresent();
    } catch ( java.io.IOException | RuntimeException e ) {
      // can't tell: treat it as installed, so the dialog never removes what a package may look after
      log.warn( "Legacy samples: whether {} is installed can't be told ({}); its samples are left alone", id, e.toString() );
      return true;
    }
  }

  private static boolean canAdminister() {
    IAuthorizationPolicy policy = PentahoSystem.get( IAuthorizationPolicy.class );
    return policy != null && policy.isAllowed( AdministerSecurityAction.NAME );
  }
}
