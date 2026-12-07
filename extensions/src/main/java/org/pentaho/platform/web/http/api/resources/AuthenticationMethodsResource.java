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

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.CacheControl;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.codehaus.enunciate.Facet;
import org.pentaho.platform.engine.core.system.PentahoSystem;
import org.pentaho.platform.web.http.security.AuthenticationMethod;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Supplier;

/**
 * Lists the ways to sign in, for the sign-in screens. Open to anonymous users (see
 * {@code filterInvocationInterceptorForWS}); it carries no secrets, only ids, display names and
 * start URLs.
 * <p>
 * Response sample: {@code [{"id":"form","type":"form","url":"j_spring_security_check"},
 * {"id":"keycloak","type":"oidc","displayName":"Company sign-in","url":"oauth2/authorization/keycloak"}]}
 */
@Path( "/auth/" )
@Facet( name = "Unsupported" )
public class AuthenticationMethodsResource extends AbstractJaxRSResource {

  private static final Log logger = LogFactory.getLog( AuthenticationMethodsResource.class );
  private static final ObjectMapper JSON = new ObjectMapper();

  private final Supplier<List<AuthenticationMethod>> lookup;

  public AuthenticationMethodsResource() {
    this( () -> PentahoSystem.getAll( AuthenticationMethod.class, null ) );
  }

  AuthenticationMethodsResource( Supplier<List<AuthenticationMethod>> lookup ) {
    this.lookup = lookup;
  }

  @GET
  @Path( "/methods" )
  @Produces( MediaType.APPLICATION_JSON )
  @Facet( name = "Unsupported" )
  public Response getMethods() throws JsonProcessingException {
    CacheControl noStore = new CacheControl();
    noStore.setNoStore( true );
    return Response.ok( JSON.writeValueAsString( methods() ), MediaType.APPLICATION_JSON ).cacheControl( noStore ).build();
  }

  List<AuthenticationMethod> methods() {
    List<AuthenticationMethod> out = new ArrayList<>();
    out.add( AuthenticationMethod.FORM );
    Set<String> ids = new LinkedHashSet<>();
    ids.add( AuthenticationMethod.FORM.getId() );
    for ( AuthenticationMethod method : published() ) {
      if ( method == null ) {
        continue;
      }
      if ( !method.isValid() ) {
        logger.warn( "Ignoring sign-in method with an invalid id, type or start URL: " + method );
      } else if ( !ids.add( method.getId() ) ) {
        logger.warn( "Ignoring sign-in method with a duplicate id: " + method );
      } else {
        out.add( method );
      }
    }
    return out;
  }

  private List<AuthenticationMethod> published() {
    try {
      List<AuthenticationMethod> methods = lookup.get();
      return methods == null ? List.of() : methods;
    } catch ( RuntimeException e ) {
      logger.error( "Could not look up sign-in methods; listing the password form only", e );
      return List.of();
    }
  }
}
