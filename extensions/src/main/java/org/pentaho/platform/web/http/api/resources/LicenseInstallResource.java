/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package org.pentaho.platform.web.http.api.resources;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.DELETE;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.CacheControl;
import jakarta.ws.rs.core.Context;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import org.pentaho.platform.api.audit.AuditEvent;
import org.pentaho.platform.api.engine.IAuthorizationPolicy;
import org.pentaho.platform.api.engine.IPentahoSession;
import org.pentaho.platform.engine.core.audit.AuditTrail;
import org.pentaho.platform.engine.core.system.PentahoSessionHolder;
import org.pentaho.platform.engine.core.system.PentahoSystem;
import com.crosswalkdata.helix.license.LicenseInstallException;
import com.crosswalkdata.helix.license.LicenseInstaller;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Install and renew Helix's license (CWBA-575), next to {@code GET /api/license} (CWBA-574). Administer Security
 * only.
 *
 * <ul>
 *   <li>{@code GET /license/pending}: {@code {"request": code|null}}, the request code waiting for its answer.</li>
 *   <li>{@code DELETE /license/pending}: forget it (start over). 204.</li>
 *   <li>{@code POST /license/request} {@code {"key"}}: step 1; {@code {"request"}}, the code to send to CrossWalk
 *   Data.</li>
 *   <li>{@code POST /license/activation} {@code {"code"}}: step 2, or a renewal on its own; installs it, and answers
 *   what {@code GET /api/license} answers now.</li>
 * </ul>
 *
 * <p>Refusals are 400 {@code {"error", "message"}}: {@code error} is one of the codes below, {@code message} English
 * text the console shows when it has no text of its own. Codes go only in POST bodies, and are never logged, audited
 * or echoed; the request code is answered only to the administrator who made it or can make it again. Anything that
 * isn't one of the library's codes is refused here, so it is never read as the name of a file.
 */
@Path( "/license" )
public class LicenseInstallResource {

  static final String ADMINISTER_SECURITY = "org.pentaho.security.administerSecurity";

  /** Far above any key or code (a few KB); a larger body is refused before it is read as JSON. */
  static final int MAX_BODY = 64 * 1024;

  static final String KEY_PREFIX = "HELIX1-";
  static final String ACTIVATION_PREFIX = "HELIXACT-";
  static final String REQUEST_PREFIX = "HELIXREQ-";

  /** The library's codes: a prefix, then URL-safe base64 without padding. Nothing else, so never a path. */
  private static final Pattern CODE = Pattern.compile( "HELIX[A-Z0-9]*-[A-Za-z0-9_-]+" );
  private static final Pattern WHITESPACE = Pattern.compile( "\\s+" );

  private static final ObjectMapper JSON = new ObjectMapper();

  @Context
  HttpServletRequest request;

  /** The server's installer; none until the license library is in the server. Protected for tests. */
  protected LicenseInstaller installer() {
    return PentahoSystem.get( LicenseInstaller.class );
  }

  protected boolean mayAdministerSecurity() {
    IAuthorizationPolicy policy = PentahoSystem.get( IAuthorizationPolicy.class );
    return policy != null && policy.isAllowed( ADMINISTER_SECURITY );
  }

  protected String caller() {
    IPentahoSession session = PentahoSessionHolder.getSession();
    return session == null ? null : session.getName();
  }

  @GET
  @Path( "/pending" )
  @Produces( MediaType.APPLICATION_JSON )
  public Response pending() throws JsonProcessingException {
    Response refused = refused();
    if ( refused != null ) {
      return refused;
    }
    Map<String, Object> body = new LinkedHashMap<>();
    body.put( "request", installer().pending().orElse( null ) );
    return json( body );
  }

  @DELETE
  @Path( "/pending" )
  public Response cancel() {
    Response refused = refused();
    if ( refused != null ) {
      return refused;
    }
    LicenseInstaller installer = installer();
    if ( installer.pending().isPresent() ) {
      installer.cancel();
      audit( AuditEvent.Outcome.OK, "license request", "cancelled" );
    }
    return Response.noContent().build();
  }

  @POST
  @Path( "/request" )
  @Consumes( MediaType.APPLICATION_JSON )
  @Produces( MediaType.APPLICATION_JSON )
  public Response request( String body ) throws JsonProcessingException {
    Response refused = refused();
    if ( refused != null ) {
      return refused;
    }
    String key = field( body, "key" );
    if ( key == null ) {
      return bad( "bad_request", "Send {\"key\": \"<license key>\"}." );
    }
    if ( key.startsWith( ACTIVATION_PREFIX ) ) {
      return bad( "is_activation_code", "That is an activation code: install it as one." );
    }
    if ( !key.startsWith( KEY_PREFIX ) || !CODE.matcher( key ).matches() ) {
      return bad( "not_a_key", "That is not a license key (it starts with " + KEY_PREFIX + ")." );
    }
    String code;
    try {
      code = installer().request( key );
    } catch ( LicenseInstallException e ) {
      audit( AuditEvent.Outcome.REFUSED, "license request", "license key refused" );
      return bad( "refused", e.getMessage() );
    }
    audit( AuditEvent.Outcome.OK, "license request", "made" );
    Map<String, Object> answer = new LinkedHashMap<>();
    answer.put( "request", code );
    return json( answer );
  }

  @POST
  @Path( "/activation" )
  @Consumes( MediaType.APPLICATION_JSON )
  @Produces( MediaType.APPLICATION_JSON )
  public Response activation( String body ) throws JsonProcessingException {
    Response refused = refused();
    if ( refused != null ) {
      return refused;
    }
    String code = field( body, "code" );
    if ( code == null ) {
      return bad( "bad_request", "Send {\"code\": \"<activation code>\"}." );
    }
    if ( code.startsWith( KEY_PREFIX ) ) {
      return bad( "is_license_key", "That is the license key. Paste the activation code you received from CrossWalk"
        + " Data (it starts with " + ACTIVATION_PREFIX + ")." );
    }
    if ( code.startsWith( REQUEST_PREFIX ) ) {
      return bad( "is_request_code", "That is this server's request code. Send it to CrossWalk Data, then paste the"
        + " activation code you receive." );
    }
    if ( !code.startsWith( ACTIVATION_PREFIX ) || !CODE.matcher( code ).matches() ) {
      return bad( "not_an_activation_code", "That is not an activation code (it starts with " + ACTIVATION_PREFIX
        + ")." );
    }
    LicenseInstaller.Installed installed;
    try {
      installed = installer().activate( code );
    } catch ( LicenseInstallException e ) {
      audit( AuditEvent.Outcome.REFUSED, "license", "activation refused" );
      return bad( "refused", e.getMessage() );
    }
    String id = installed.licenseId();
    audit( AuditEvent.Outcome.OK, id == null || id.isBlank() ? "license" : "license " + id, "installed" );
    return json( installed.status() );
  }

  /** CWDI-536: the server's update check, or null before start-up. Protected for tests. */
  protected com.crosswalkdata.helix.license.HelixLicenseUpdates updates() {
    return com.crosswalkdata.helix.license.HelixLicenseUpdates.get();
  }

  /**
   * CWDI-536: asks the license portal now for a newer revision of this server's activation (a renewal, an early end,
   * a revocation) and installs it. {@code {"outcome", "message", "revision", "newRevision", "license"}}: the outcome
   * and what {@code GET /api/license} answers afterwards. Works only on a server linked to the portal.
   */
  @POST
  @Path( "/update-check" )
  @Produces( MediaType.APPLICATION_JSON )
  public Response updateCheck() throws JsonProcessingException {
    Response refused = refused();
    if ( refused != null ) {
      return refused;
    }
    com.crosswalkdata.helix.license.HelixLicenseUpdates updates = updates();
    if ( updates == null ) {
      return Response.status( Response.Status.SERVICE_UNAVAILABLE ).build();
    }
    // an install is audited by the updater itself, as for the scheduled checks
    com.crosswalkdata.helix.license.HelixLicenseUpdates.Result r = updates.check();
    java.util.Map<String, Object> body = new java.util.LinkedHashMap<>( r.toJson() );
    try {
      com.crosswalkdata.license.LicenseStatus now = com.crosswalkdata.helix.license.HelixLicense.get().reload();
      body.put( "license", com.crosswalkdata.helix.license.HelixLicense.toJson( now, System.currentTimeMillis() ) );
    } catch ( RuntimeException | LinkageError e ) {
      body.put( "license", null );
    }
    return Response.ok( JSON.writeValueAsString( body ), MediaType.APPLICATION_JSON ).build();
  }

  // --- helpers -----------------------------------------------------------------------------------------------------

  /** 403 without Administer Security (checked first), 503 when this server has no license library. */
  private Response refused() {
    if ( !mayAdministerSecurity() ) {
      return Response.status( Response.Status.FORBIDDEN ).build();
    }
    if ( installer() == null ) {
      return Response.status( Response.Status.SERVICE_UNAVAILABLE ).build();
    }
    return null;
  }

  /** The named text field of a small JSON body, with all whitespace removed (codes are pasted across lines). */
  private static String field( String body, String name ) {
    if ( body == null || body.length() > MAX_BODY ) {
      return null;
    }
    try {
      JsonNode node = JSON.readTree( body );
      JsonNode value = node == null ? null : node.get( name );
      if ( value == null || !value.isTextual() ) {
        return null;
      }
      String text = WHITESPACE.matcher( value.asText() ).replaceAll( "" );
      return text.isEmpty() ? null : text;
    } catch ( JsonProcessingException e ) {
      return null;
    }
  }

  private static Response bad( String error, String message ) throws JsonProcessingException {
    Map<String, Object> body = new LinkedHashMap<>();
    body.put( "error", error );
    body.put( "message", message );
    return Response.status( Response.Status.BAD_REQUEST ).type( MediaType.APPLICATION_JSON )
      .entity( JSON.writeValueAsString( body ) ).build();
  }

  private static Response json( Object body ) throws JsonProcessingException {
    CacheControl noStore = new CacheControl();
    noStore.setNoStore( true );
    return Response.ok( JSON.writeValueAsString( body ), MediaType.APPLICATION_JSON ).cacheControl( noStore ).build();
  }

  private void audit( AuditEvent.Outcome outcome, String target, String detail ) {
    AuditTrail.record( AuditEvent.of( AuditEvent.SECURITY ).outcome( outcome ).actor( caller() ).target( target )
      .detail( detail ).clientIp( request == null ? null : request.getRemoteAddr() ) );
  }
}
