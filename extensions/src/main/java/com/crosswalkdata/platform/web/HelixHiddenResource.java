/* SPDX-FileCopyrightText: 2027 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.platform.web;

import com.crosswalkdata.platform.pluginmgr.access.PluginAccess;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.CacheControl;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import org.pentaho.platform.api.engine.IPentahoSession;
import org.pentaho.platform.engine.core.system.PentahoSessionHolder;
import org.pentaho.platform.util.messages.LocaleHelper;

import java.util.Map;
import java.util.function.Supplier;

/**
 * {@code GET /api/helix/hidden} (CWBA-1131): the bootstrap's {@code hidden} block alone (see
 * {@link HelixBootstrap#hidden}), so the console can ask again after a role or plugin change without reloading.
 */
@Path( "/helix/hidden" )
public class HelixHiddenResource {

  private static final ObjectMapper JSON = new ObjectMapper();

  private final Supplier<Map<String, Object>> source;

  public HelixHiddenResource() {
    this( HelixHiddenResource::fromPluginAccess );
  }

  HelixHiddenResource( Supplier<Map<String, Object>> source ) {
    this.source = source;
  }

  /** The signed-in user's hidden items, from the plugins' permissions. */
  static Map<String, Object> fromPluginAccess() {
    return PluginAccess.get().hidden( PluginAccess.currentUser(), LocaleHelper.getLocale() );
  }

  @GET
  @Produces( MediaType.APPLICATION_JSON )
  public Response hidden() {
    IPentahoSession session = PentahoSessionHolder.getSession();
    if ( session == null || !session.isAuthenticated() ) {
      return Response.status( Response.Status.UNAUTHORIZED ).build();
    }
    try {
      CacheControl noStore = new CacheControl();
      noStore.setNoStore( true );
      noStore.setPrivate( true );
      return Response.ok( JSON.writeValueAsString( HelixBootstrap.hidden( source ) ), MediaType.APPLICATION_JSON_TYPE )
        .cacheControl( noStore ).build();
    } catch ( JsonProcessingException e ) {
      return Response.serverError().entity( "The hidden items could not be written" ).type( MediaType.TEXT_PLAIN ).build();
    }
  }
}
