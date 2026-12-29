/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package org.pentaho.platform.web.http.api.resources;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.PUT;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.QueryParam;
import jakarta.ws.rs.core.Context;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import jakarta.ws.rs.core.StreamingOutput;
import org.pentaho.platform.api.audit.AuditEvent;
import org.pentaho.platform.api.audit.IAuditLog;
import org.pentaho.platform.api.engine.IAuthorizationPolicy;
import org.pentaho.platform.api.engine.IPentahoSession;
import org.pentaho.platform.engine.core.system.PentahoSessionHolder;
import org.pentaho.platform.engine.core.system.PentahoSystem;
import org.pentaho.platform.plugin.services.audit.AuditStore;
import org.pentaho.platform.plugin.services.audit.HelixAuditLog;

import java.io.BufferedWriter;
import java.io.IOException;
import java.io.OutputStreamWriter;
import java.io.UncheckedIOException;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.sql.SQLException;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * The audit trail for administrators (CWBA-1020): read a page, export as CSV, and set how long entries are kept. Only
 * for those who may administer security; reading, exporting and changing the setting are themselves recorded.
 */
@Path( "/audit" )
public class AuditResource {

  static final String ADMINISTER_SECURITY = "org.pentaho.security.administerSecurity";
  static final int DEFAULT_LIMIT = 100;
  static final int MAX_LIMIT = 500;
  static final int MAX_OFFSET = 100_000;
  static final int COUNT_CAP = 10_000;
  static final int EXPORT_MAX = 100_000;

  private static final ObjectMapper JSON = new ObjectMapper();
  private static final Pattern TYPE = Pattern.compile( "[a-z][a-z0-9-]{0,31}" );
  private static final DateTimeFormatter CSV_TIME = DateTimeFormatter.ISO_INSTANT;
  private static final DateTimeFormatter FILE_DATE = DateTimeFormatter.ofPattern( "yyyyMMdd" ).withZone( ZoneOffset.UTC );

  @Context
  HttpServletRequest request;

  /** The server's audit log; protected for tests. */
  protected HelixAuditLog auditLog() {
    IAuditLog log = PentahoSystem.get( IAuditLog.class );
    return log instanceof HelixAuditLog ? (HelixAuditLog) log : null;
  }

  protected boolean mayAdministerSecurity() {
    IAuthorizationPolicy policy = PentahoSystem.get( IAuthorizationPolicy.class );
    return policy != null && policy.isAllowed( ADMINISTER_SECURITY );
  }

  protected String caller() {
    IPentahoSession session = PentahoSessionHolder.getSession();
    return session == null ? null : session.getName();
  }

  private String clientIp() {
    return request == null ? null : request.getRemoteAddr();
  }

  /**
   * One page of the trail, newest first: {"events": [{at, type, outcome, actor, target, detail, clientIp}], "total",
   * "totalCapped", "offset", "limit"}. {@code from} and {@code to} are epoch milliseconds ({@code to} not included).
   */
  @GET
  @Produces( MediaType.APPLICATION_JSON )
  public Response list( @QueryParam( "from" ) Long from, @QueryParam( "to" ) Long to, @QueryParam( "user" ) String user,
                        @QueryParam( "type" ) String type, @QueryParam( "outcome" ) String outcome,
                        @QueryParam( "offset" ) Integer offset, @QueryParam( "limit" ) Integer limit ) {
    Response refused = refuse();
    if ( refused != null ) {
      return refused;
    }
    AuditStore.Query query;
    int start = offset == null ? 0 : offset;
    int size = limit == null ? DEFAULT_LIMIT : limit;
    try {
      query = query( from, to, user, type, outcome );
      if ( start < 0 || start > MAX_OFFSET ) {
        throw new IllegalArgumentException( "offset must be between 0 and " + MAX_OFFSET );
      }
      if ( size < 1 || size > MAX_LIMIT ) {
        throw new IllegalArgumentException( "limit must be between 1 and " + MAX_LIMIT );
      }
    } catch ( IllegalArgumentException e ) {
      return badRequest( e.getMessage() );
    }
    HelixAuditLog log = auditLog();
    log.record( event( "audit read" ).detail( describe( query ) ).build() );
    try {
      AuditStore.Page page = log.find( query, start, size, COUNT_CAP );
      List<Map<String, Object>> events = new ArrayList<>();
      for ( AuditEvent e : page.events ) {
        Map<String, Object> json = new LinkedHashMap<>();
        json.put( "at", e.getAt() );
        json.put( "type", e.getType() );
        json.put( "outcome", e.getOutcome().code() );
        json.put( "actor", e.getActor() );
        json.put( "target", e.getTarget() );
        json.put( "detail", e.getDetail() );
        json.put( "clientIp", e.getClientIp() );
        events.add( json );
      }
      Map<String, Object> body = new LinkedHashMap<>();
      body.put( "events", events );
      body.put( "total", page.total );
      body.put( "totalCapped", page.totalCapped );
      body.put( "offset", start );
      body.put( "limit", size );
      return Response.ok( JSON.writeValueAsString( body ), MediaType.APPLICATION_JSON ).build();
    } catch ( SQLException | IOException e ) {
      return unavailable();
    }
  }

  /**
   * The entries that match, newest first, as CSV (UTF-8 with a byte-order mark, so spreadsheets read it as UTF-8), at
   * most 100,000 rows. Cells that a spreadsheet would run as a formula are quoted as text.
   */
  @GET
  @Path( "/export.csv" )
  @Produces( "text/csv" )
  public Response export( @QueryParam( "from" ) Long from, @QueryParam( "to" ) Long to, @QueryParam( "user" ) String user,
                          @QueryParam( "type" ) String type, @QueryParam( "outcome" ) String outcome ) {
    Response refused = refuse();
    if ( refused != null ) {
      return refused;
    }
    AuditStore.Query query;
    try {
      query = query( from, to, user, type, outcome );
    } catch ( IllegalArgumentException e ) {
      return badRequest( e.getMessage() );
    }
    HelixAuditLog log = auditLog();
    log.record( event( "audit exported" ).detail( describe( query ) ).build() );
    StreamingOutput body = out -> {
      Writer w = new BufferedWriter( new OutputStreamWriter( out, StandardCharsets.UTF_8 ) );
      w.write( '\uFEFF' );
      w.write( "time,type,outcome,user,target,detail,client\r\n" );
      try {
        log.forEach( query, EXPORT_MAX, e -> {
          try {
            w.write( String.join( ",", csv( CSV_TIME.format( Instant.ofEpochMilli( e.getAt() ) ) ), csv( e.getType() ),
              csv( e.getOutcome().code() ), csv( e.getActor() ), csv( e.getTarget() ), csv( e.getDetail() ),
              csv( e.getClientIp() ) ) );
            w.write( "\r\n" );
          } catch ( IOException io ) {
            throw new UncheckedIOException( io );
          }
        } );
      } catch ( SQLException e ) {
        throw new IOException( "The audit trail could not be read", e );
      }
      w.flush();
    };
    String file = "helix-audit-" + FILE_DATE.format( Instant.now() ) + ".csv";
    return Response.ok( body, "text/csv; charset=UTF-8" )
      .header( "Content-Disposition", "attachment; filename=\"" + file + "\"" ).build();
  }

  /** {"retentionDays": n}: how long entries are kept. */
  @GET
  @Path( "/settings" )
  @Produces( MediaType.APPLICATION_JSON )
  public Response settings() {
    Response refused = refuse();
    if ( refused != null ) {
      return refused;
    }
    return Response.ok( "{\"retentionDays\":" + auditLog().retentionDays() + "}", MediaType.APPLICATION_JSON ).build();
  }

  /** Changes how long entries are kept: {"retentionDays": 1 to 3650}. */
  @PUT
  @Path( "/settings" )
  @Consumes( MediaType.APPLICATION_JSON )
  @Produces( MediaType.APPLICATION_JSON )
  public Response saveSettings( String body ) {
    Response refused = refuse();
    if ( refused != null ) {
      return refused;
    }
    HelixAuditLog log = auditLog();
    int days;
    try {
      JsonNode node = JSON.readTree( body == null ? "" : body );
      if ( node == null || !node.path( "retentionDays" ).canConvertToInt() || !node.path( "retentionDays" ).isIntegralNumber() ) {
        return badRequest( "retentionDays must be a whole number" );
      }
      days = node.get( "retentionDays" ).intValue();
      int before = log.retentionDays();
      log.setRetentionDays( days );
      log.record( event( "audit retention changed" ).detail( before + " → " + days + " days" ).build() );
    } catch ( IllegalArgumentException e ) {
      return badRequest( e.getMessage() );
    } catch ( IOException e ) {
      return badRequest( "The body must be JSON: {\"retentionDays\": n}" );
    } catch ( SQLException e ) {
      return unavailable();
    }
    return Response.ok( "{\"retentionDays\":" + days + "}", MediaType.APPLICATION_JSON ).build();
  }

  // ---

  /** 403 unless the caller may administer security; 503 when the trail isn't running. */
  private Response refuse() {
    if ( !mayAdministerSecurity() ) {
      return Response.status( Response.Status.FORBIDDEN ).build();
    }
    return auditLog() == null ? unavailable() : null;
  }

  private AuditEvent.Builder event( String target ) {
    return AuditEvent.of( AuditEvent.SECURITY ).actor( caller() ).target( target ).clientIp( clientIp() );
  }

  static AuditStore.Query query( Long from, Long to, String user, String type, String outcome ) {
    AuditStore.Query q = new AuditStore.Query();
    q.from = from;
    q.to = to;
    if ( from != null && to != null && from >= to ) {
      throw new IllegalArgumentException( "from must be before to" );
    }
    q.actor = blankToNull( user );
    q.type = blankToNull( type );
    if ( q.type != null && !TYPE.matcher( q.type ).matches() ) {
      throw new IllegalArgumentException( "unknown type" );
    }
    String o = blankToNull( outcome );
    if ( o != null ) {
      try {
        q.outcome = AuditEvent.Outcome.valueOf( o.toUpperCase( Locale.ROOT ) ).code();
      } catch ( IllegalArgumentException e ) {
        throw new IllegalArgumentException( "outcome must be ok, refused or failed" );
      }
    }
    return q;
  }

  private static String describe( AuditStore.Query q ) {
    List<String> parts = new ArrayList<>();
    if ( q.from != null ) {
      parts.add( "from " + Instant.ofEpochMilli( q.from ) );
    }
    if ( q.to != null ) {
      parts.add( "to " + Instant.ofEpochMilli( q.to ) );
    }
    if ( q.actor != null ) {
      parts.add( "user " + q.actor );
    }
    if ( q.type != null ) {
      parts.add( "type " + q.type );
    }
    if ( q.outcome != null ) {
      parts.add( "outcome " + q.outcome );
    }
    return parts.isEmpty() ? "all entries" : String.join( ", ", parts );
  }

  private static String blankToNull( String s ) {
    return s == null || s.trim().isEmpty() ? null : s.trim();
  }

  /** A CSV cell: quoted when needed, and text a spreadsheet would run as a formula starts with an apostrophe. */
  static String csv( String value ) {
    if ( value == null ) {
      return "";
    }
    String v = value;
    if ( !v.isEmpty() && "=+-@\t\r".indexOf( v.charAt( 0 ) ) >= 0 ) {
      v = "'" + v;
    }
    if ( v.indexOf( ',' ) >= 0 || v.indexOf( '"' ) >= 0 || v.indexOf( '\n' ) >= 0 || v.indexOf( '\r' ) >= 0
      || !v.equals( value ) ) {
      v = '"' + v.replace( "\"", "\"\"" ) + '"';
    }
    return v;
  }

  private static Response badRequest( String message ) {
    return Response.status( Response.Status.BAD_REQUEST ).type( MediaType.TEXT_PLAIN ).entity( message ).build();
  }

  private static Response unavailable() {
    return Response.status( Response.Status.SERVICE_UNAVAILABLE ).type( MediaType.TEXT_PLAIN )
      .entity( "The audit trail is not available" ).build();
  }
}
