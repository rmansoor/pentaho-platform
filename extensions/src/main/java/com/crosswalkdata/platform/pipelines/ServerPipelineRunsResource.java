/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.platform.pipelines;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.HeaderParam;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.CacheControl;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import org.codehaus.enunciate.Facet;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Supplier;

/**
 * The runs of this server's own Kettle (its Carte maps), for administrators: their states, stopping, pausing, resuming
 * and removing them (CWBA-169), and the entries of a job (CWDI-248). The engine is in the Pipelines runtime plugin
 * (CWBA-885), so this resource only takes the request and hands it to {@link PipelinesRuntime}; without the plugin it
 * answers 404 {@code engine-not-installed}, as the plugin access filter does for every route of an engine that isn't
 * there. It was {@code /api/helix/pdi}; that path is gone (the product isn't released yet).
 */
@Path( "/helix/pipelines" )
public class ServerPipelineRunsResource {

  private static final ObjectMapper JSON = new ObjectMapper();

  private final Supplier<PipelinesRuntime> runtime;

  public ServerPipelineRunsResource() {
    this( PipelinesRuntime::get );
  }

  ServerPipelineRunsResource( Supplier<PipelinesRuntime> runtime ) {
    this.runtime = runtime;
  }

  /** The state of each run on this server. */
  @GET
  @Path( "/runs" )
  @Produces( MediaType.APPLICATION_JSON )
  @Facet( name = "Unsupported" )
  public Response getStates() throws JsonProcessingException {
    PipelinesRuntime r = runtime.get();
    return r == null ? notInstalled() : r.runStates();
  }

  /**
   * Stops, pauses, resumes or removes a run on this server.
   *
   * @param kind trans or job
   * @param id the run's Carte object id
   * @param action stop, pause, resume or remove
   * @param requestedWith must be {@code helix-console}, else 403
   */
  @POST
  @Path( "/runs/{kind: trans|job}/{id}/{action: stop|pause|resume|remove}" )
  @Produces( MediaType.APPLICATION_JSON )
  @Facet( name = "Unsupported" )
  public Response control( @PathParam( "kind" ) String kind, @PathParam( "id" ) String id,
                           @PathParam( "action" ) String action,
                           @HeaderParam( "X-Requested-With" ) String requestedWith ) throws JsonProcessingException {
    PipelinesRuntime r = runtime.get();
    return r == null ? notInstalled() : r.controlRun( kind, id, action, requestedWith );
  }

  /** @param id the job's Carte object id */
  @GET
  @Path( "/jobs/{id}/details" )
  @Produces( MediaType.APPLICATION_JSON )
  @Facet( name = "Unsupported" )
  public Response getDetails( @PathParam( "id" ) String id ) throws JsonProcessingException {
    PipelinesRuntime r = runtime.get();
    return r == null ? notInstalled() : r.jobDetails( id );
  }

  /** The plugin access filter's answer for an engine that isn't installed. */
  static Response notInstalled() throws JsonProcessingException {
    Map<String, Object> body = new LinkedHashMap<>();
    body.put( "code", "engine-not-installed" );
    body.put( "engine", "pipelines" );
    body.put( "part", "runtime" );
    body.put( "message", "This needs the Pipelines plugin" );
    CacheControl noStore = new CacheControl();
    noStore.setNoStore( true );
    noStore.setPrivate( true );
    return Response.status( 404 ).type( MediaType.APPLICATION_JSON ).entity( JSON.writeValueAsString( body ) )
      .cacheControl( noStore ).build();
  }
}
