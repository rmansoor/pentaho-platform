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
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import org.pentaho.platform.api.vfs.IVfsConnectionService;
import org.pentaho.platform.api.vfs.VfsAccess;
import org.pentaho.platform.api.vfs.VfsConnectionSummary;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;
import java.util.stream.Collectors;

/**
 * The cloud storage connections shared with the caller (CWBA-785): {@code /plugin/helix-cloud-storage/api/v1/shared}
 * answers {@code [{id, name, type, access: ["READ", "WRITE", "SCHEDULED_OUTPUT"]}]}, sorted by name, for the console's
 * "Connections and models" page. Any signed-in user, for themselves only. Never a setting, bucket, prefix, host or
 * secret: only what the service's own summary has.
 */
@Path( "/helix-cloud-storage/api/v1/shared" )
@Produces( MediaType.APPLICATION_JSON )
public class SharedResource {

  private final Supplier<String> currentUser;
  private final Supplier<IVfsConnectionService> service;

  public SharedResource( Supplier<String> currentUser, Supplier<IVfsConnectionService> service ) {
    this.currentUser = currentUser;
    this.service = service;
  }

  /** On the server: the caller from the session, the plugin's own service. */
  public SharedResource( CloudStorageRegistrar registrar ) {
    this( CloudStorageRegistrar.SERVER::currentUser, registrar::service );
  }

  @GET
  public Response list() {
    return ConnectionsResource.respond( () -> Response.ok( ConnectionsResource.MAPPER.writeValueAsString( shared() ) )
      .type( MediaType.APPLICATION_JSON ).build() );
  }

  /** The caller's connections and what each allows; empty without a caller or without this plugin's service. */
  List<Map<String, Object>> shared() {
    IVfsConnectionService s = service.get();
    String user = currentUser.get();
    if ( s == null || user == null || user.isBlank() ) {
      return List.of();
    }
    return s.usable( user, null ).stream().map( SharedResource::view ).collect( Collectors.toList() );
  }

  private static Map<String, Object> view( VfsConnectionSummary c ) {
    Map<String, Object> out = new LinkedHashMap<>();
    out.put( "id", c.id() );
    out.put( "name", c.name() );
    out.put( "type", c.type() );
    out.put( "access", c.access().stream().sorted().map( VfsAccess::name ).collect( Collectors.toList() ) );
    return out;
  }
}
