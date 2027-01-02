/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.platform.web;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.CacheControl;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import org.pentaho.platform.api.engine.IAuthorizationPolicy;
import org.pentaho.platform.api.engine.IPentahoSession;
import org.pentaho.platform.api.engine.IPluginManager;
import org.pentaho.platform.api.engine.perspective.IPluginPerspectiveManager;
import org.pentaho.platform.engine.core.system.PentahoSessionHolder;
import org.pentaho.platform.engine.core.system.PentahoSystem;
import org.pentaho.platform.repository2.ClientRepositoryPaths;
import org.pentaho.platform.util.VersionHelper;
import org.pentaho.platform.util.VersionInfo;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** {@code GET /api/helix/bootstrap}: the Helix console's first call (see {@link HelixBootstrap}). */
@Path( "/helix/bootstrap" )
public class HelixBootstrapResource {

  private static final ObjectMapper JSON = new ObjectMapper();

  @GET
  @Produces( MediaType.APPLICATION_JSON )
  public Response bootstrap() {
    IPentahoSession session = PentahoSessionHolder.getSession();
    if ( session == null || !session.isAuthenticated() ) {
      return Response.status( Response.Status.UNAUTHORIZED ).build();
    }
    IAuthorizationPolicy policy = PentahoSystem.get( IAuthorizationPolicy.class );
    String name = session.getName();
    var body = HelixBootstrap.build( name, ClientRepositoryPaths.getUserHomeFolderPath( name ), roles(),
      action -> policy != null && policy.isAllowed( action ), locale(), version(),
      perspectives(), key -> PentahoSystem.getSystemSetting( key, null ), HelixBootstrap.features( plugins() ) );
    body.put( "hidden", HelixBootstrap.hidden( HelixHiddenResource::fromPluginAccess ) );
    try {
      CacheControl noStore = new CacheControl();
      noStore.setNoStore( true );
      return Response.ok( JSON.writeValueAsString( body ), MediaType.APPLICATION_JSON_TYPE ).cacheControl( noStore ).build();
    } catch ( JsonProcessingException e ) {
      return Response.serverError().entity( "The bootstrap could not be written" ).type( MediaType.TEXT_PLAIN ).build();
    }
  }

  private static List<String> roles() {
    List<String> roles = new ArrayList<>();
    Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
    if ( authentication != null ) {
      for ( GrantedAuthority authority : authentication.getAuthorities() ) {
        roles.add( authority.getAuthority() );
      }
    }
    return roles;
  }

  private static List<String> plugins() {
    IPluginManager manager = PentahoSystem.get( IPluginManager.class );
    return manager == null ? List.of() : manager.getRegisteredPlugins();
  }

  private static String locale() {
    Locale locale = org.pentaho.platform.util.messages.LocaleHelper.getLocale();
    return locale == null ? "" : locale.toLanguageTag();
  }

  private static String version() {
    try {
      VersionInfo info = VersionHelper.getVersionInfo( PentahoSystem.class );
      return info == null || info.getVersionNumber() == null ? "" : info.getVersionNumber();
    } catch ( RuntimeException e ) {
      return "";
    }
  }

  private static List<? extends org.pentaho.platform.api.engine.perspective.pojo.IPluginPerspective> perspectives() {
    IPluginPerspectiveManager manager = PentahoSystem.get( IPluginPerspectiveManager.class );
    return manager == null ? List.of() : manager.getPluginPerspectives();
  }
}
