/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package org.pentaho.platform.web.http.api.resources;

import com.crosswalkdata.license.LicenseStatus;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.CacheControl;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import org.pentaho.platform.api.engine.IAuthorizationPolicy;
import org.pentaho.platform.engine.core.system.PentahoSystem;
import com.crosswalkdata.helix.license.HelixLicense;

/**
 * Helix's license for administrators (CWBA-574): {@code GET /api/license}, the state, the customer, the term and the
 * grants, as {@link HelixLicense#toJson}. Only for those who may administer security. Blocks nothing; never returns
 * license text or codes.
 */
@Path( "/license" )
public class LicenseResource {

  static final String ADMINISTER_SECURITY = "org.pentaho.security.administerSecurity";

  private static final ObjectMapper JSON = new ObjectMapper();

  protected boolean mayAdministerSecurity() {
    IAuthorizationPolicy policy = PentahoSystem.get( IAuthorizationPolicy.class );
    return policy != null && policy.isAllowed( ADMINISTER_SECURITY );
  }

  protected HelixLicense license() {
    return HelixLicense.get();
  }

  @GET
  @Produces( MediaType.APPLICATION_JSON )
  public Response status() throws JsonProcessingException {
    if ( !mayAdministerSecurity() ) {
      return Response.status( Response.Status.FORBIDDEN ).type( MediaType.APPLICATION_JSON )
        .entity( "{\"error\":\"Administer Security is needed to see the license.\"}" ).build();
    }
    HelixLicense license = license();
    LicenseStatus status = license.status();
    CacheControl noStore = new CacheControl();
    noStore.setNoStore( true );
    return Response.ok( JSON.writeValueAsString( HelixLicense.toJson( status, license.readAt() ) ),
      MediaType.APPLICATION_JSON ).cacheControl( noStore ).build();
  }
}
