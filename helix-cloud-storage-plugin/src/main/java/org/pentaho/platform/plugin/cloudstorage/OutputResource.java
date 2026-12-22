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

import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.QueryParam;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;

import java.util.function.Supplier;

/**
 * Where scheduled reports may send their output (CWBA-377, moved from data-access's {@code /cloud-output} by
 * CWBA-573), for the schedule dialog: the connections that allow scheduled output and are shared with the schedule's
 * owner, and their folders. Any signed-in user, for themselves; {@code owner} (another user) only for administrators.
 */
@Path( "/helix-cloud-storage/api/v1/output" )
@Produces( MediaType.APPLICATION_JSON )
public class OutputResource {
  private final Supplier<VfsOutput> output;

  public OutputResource( Supplier<VfsOutput> output ) {
    this.output = output;
  }

  /** On the server: scheduled output on the plugin's own service. */
  public OutputResource( CloudStorageRegistrar registrar ) {
    this( registrar::output );
  }

  private VfsOutput output() {
    VfsOutput o = output.get();
    if ( o == null ) {
      throw new ApiException( ApiException.Code.CONFLICT, "Cloud storage isn't running: another VFS connections service "
        + "is registered (an older data-access). See the server log." );
    }
    return o;
  }

  /** {@code [{id, name, type, bucket, prefix?}]}. */
  @GET
  @Path( "targets" )
  public Response targets( @QueryParam( "owner" ) String owner ) {
    return ConnectionsResource.respond( () -> Response.ok( ConnectionsResource.MAPPER.writeValueAsString(
      output().outputTargets( owner ) ) ).build() );
  }

  /**
   * {@code ["sub1", ...]}: the subfolders of a folder under the connection's root ("" for the root). A folder that isn't
   * there yet answers 404 (the first run creates it); a bucket or container that isn't there answers 422.
   */
  @GET
  @Path( "targets/{id}/folders" )
  public Response folders( @PathParam( "id" ) String id, @QueryParam( "folder" ) String folder, @QueryParam( "owner" ) String owner ) {
    return ConnectionsResource.respond( () -> Response.ok( ConnectionsResource.MAPPER.writeValueAsString(
      output().outputFolders( id, folder, owner ) ) ).build() );
  }
}
