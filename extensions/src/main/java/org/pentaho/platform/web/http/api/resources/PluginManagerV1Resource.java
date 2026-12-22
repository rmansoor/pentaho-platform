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

import com.fasterxml.jackson.databind.ObjectMapper;
import org.codehaus.enunciate.Facet;
import org.pentaho.platform.api.engine.IAuthorizationPolicy;
import org.pentaho.platform.api.engine.IPluginManager;
import org.pentaho.platform.engine.core.system.PentahoSystem;
import org.pentaho.platform.plugin.services.pluginmgr.manager.InstalledPlugin;
import org.pentaho.platform.plugin.services.pluginmgr.manager.PluginInventory;
import org.pentaho.platform.plugin.services.pluginmgr.manager.PluginLoadReport;
import org.pentaho.platform.security.policy.rolebased.actions.AdministerSecurityAction;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.Response;
import java.io.IOException;
import java.nio.file.Paths;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static jakarta.ws.rs.core.MediaType.APPLICATION_JSON;

/**
 * The Plugin Manager API, version 1 (CWBA-555): /api/plugin-manager/v1. The older /api/plugin-manager endpoints
 * (overlays, perspectives, ids, settings; {@link PluginManagerResource}) are separate and unchanged. Only
 * administrators may use it until the "Manage plugins" permission exists (CWBA-561). OpenAPI:
 * docs/api/plugin-manager-v1.openapi.yaml.
 */
@Path( "/plugin-manager/v1" )
public class PluginManagerV1Resource {

  private static final Logger log = LoggerFactory.getLogger( PluginManagerV1Resource.class );
  private static final ObjectMapper JSON = new ObjectMapper();

  /**
   * Every installed plugin: built-in ones and those the Plugin Manager installed, with version, status and, for the
   * latter, where they came from and their checksum.
   */
  @GET
  @Path( "/installed" )
  @Produces( APPLICATION_JSON )
  @Facet( name = "Unsupported" )
  public Response installed() {
    if ( !allowed() ) {
      return Response.status( Response.Status.FORBIDDEN ).build();
    }
    try {
      PluginInventory inventory = inventory();
      List<InstalledPlugin> plugins = inventory.list();
      Map<String, Object> body = new LinkedHashMap<>();
      body.put( "restartNeeded", inventory.restartNeeded() );
      body.put( "plugins", plugins );
      return Response.ok( JSON.writeValueAsString( body ), APPLICATION_JSON ).build();
    } catch ( IOException e ) {
      log.error( "Plugin Manager: the installed plugins can't be listed", e );
      return Response.serverError().build();
    }
  }

  protected boolean allowed() {
    IAuthorizationPolicy policy = PentahoSystem.get( IAuthorizationPolicy.class );
    return policy != null && policy.isAllowed( AdministerSecurityAction.NAME );
  }

  protected PluginInventory inventory() {
    IPluginManager pm = PentahoSystem.get( IPluginManager.class );
    return new PluginInventory( Paths.get( PentahoSystem.getApplicationContext().getSolutionPath( "system" ) ),
      () -> pm == null ? List.of() : pm.getRegisteredPlugins(), PluginLoadReport::messages );
  }
}
