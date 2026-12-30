/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package org.pentaho.platform.web.http.api.resources;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.DefaultValue;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.HeaderParam;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.PUT;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.QueryParam;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.codehaus.enunciate.Facet;
import org.pentaho.platform.api.pipelines.IPipelineRunLogAccess;
import org.pentaho.platform.api.pipelines.IPipelineRunService;
import org.pentaho.platform.api.pipelines.PipelineRun;
import org.pentaho.platform.api.pipelines.PipelineRunControl;
import org.pentaho.platform.api.pipelines.PipelineRunEstimate;
import org.pentaho.platform.api.pipelines.PipelineRunOrigin;
import org.pentaho.platform.api.pipelines.PipelineRunRefused;
import org.pentaho.platform.api.pipelines.PipelineRunRequest;
import org.pentaho.platform.api.pipelines.PipelineRunSubmission;
import org.pentaho.platform.api.pipelines.PipelineRunsStatus;
import org.pentaho.platform.engine.core.system.PentahoSystem;
import org.pentaho.platform.plugin.services.pipelines.PipelineRunAccess;
import org.pentaho.platform.plugin.services.pipelines.PipelineRunSettings;
import org.pentaho.platform.plugin.services.pipelines.ServerRunsPolicy;
import org.pentaho.platform.api.engine.IPentahoSession;
import org.pentaho.platform.engine.core.system.PentahoSessionHolder;

import java.io.IOException;
import java.net.URI;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;

/**
 * [helix] {@code /api/pipeline-runs}: runs saved transformations and jobs on workers, shows how they are doing, and stops
 * them (CWDI-326). For the console's "Run" and for other programs. It stays the same whichever plugin provides the
 * {@link IPipelineRunService}.
 *
 * <p>Starting is refused while the server's switch is off ({@link PipelineRunSettings#useRunService()}) or no service is
 * there. State, log and stop go on working for runs that exist, so switching off loses nobody's run.
 *
 * <p>People see their own runs, administrators all; for others a run "isn't there". Answers hold no parameter or variable
 * values. The changing calls take only {@code application/json}: a page of another site can't send that without this
 * server's consent, so they are safe also where the platform's CSRF protection is switched off.
 */
@Path( "/pipeline-runs" )
@Facet( name = "Unsupported" )
public class PipelineRunsResource extends AbstractJaxRSResource {
  private static final Log logger = LogFactory.getLog( PipelineRunsResource.class );
  private static final ObjectMapper JSON = new ObjectMapper().enable( JsonParser.Feature.STRICT_DUPLICATE_DETECTION );
  private static final String JSON_UTF8 = "application/json;charset=UTF-8";
  static final int MOST_LINES = 5000;
  static final int LONGEST_REQUEST = 1_000_000;
  static final Set<String> FIELDS = Set.of( "path", "parameters", "variables", "arguments", "logLevel", "safeMode",
    "gatherMetrics", "startEntry", "requestId" );

  private final PipelineRunSettings settings;
  private final Supplier<IPipelineRunService> service;
  private final PipelineRunAccess access;
  private final Supplier<IPipelineRunLogAccess> logAccess;

  private final ServerRunsPolicy serverRuns;
  private final Supplier<String> user;

  public PipelineRunsResource() {
    this( new PipelineRunSettings(), () -> PentahoSystem.get( IPipelineRunService.class ), new PipelineRunAccess(),
      () -> PentahoSystem.get( IPipelineRunLogAccess.class ) );
  }

  PipelineRunsResource( PipelineRunSettings settings, Supplier<IPipelineRunService> service, PipelineRunAccess access,
                        Supplier<IPipelineRunLogAccess> logAccess ) {
    this( settings, service, access, logAccess, new ServerRunsPolicy( settings ), () -> {
      IPentahoSession session = PentahoSessionHolder.getSession();
      return session == null ? null : session.getName();
    } );
  }

  PipelineRunsResource( PipelineRunSettings settings, Supplier<IPipelineRunService> service, PipelineRunAccess access,
                        Supplier<IPipelineRunLogAccess> logAccess, ServerRunsPolicy serverRuns, Supplier<String> user ) {
    this.settings = settings;
    this.service = service;
    this.access = access;
    this.logAccess = logAccess;
    this.serverRuns = serverRuns;
    this.user = user;
  }

  /** A refusal with its status, a code a page can translate and a sentence. */
  private static final class Refused extends Exception {
    private final int status;
    private final String code;

    Refused( int status, String code, String message ) {
      super( message );
      this.status = status;
      this.code = code;
    }
  }

  private interface Call {
    Response answer() throws Refused, PipelineRunRefused;
  }

  /** Whether runs are handed over on this server, and whether one would be accepted now. */
  @GET
  @Path( "/status" )
  public Response status() {
    return answer( () -> {
      ObjectNode json = JSON.createObjectNode();
      boolean on = settings.useRunService();
      IPipelineRunService runs = service.get();
      PipelineRunsStatus now = !on ? new PipelineRunsStatus( false, "SWITCHED_OFF", OFF )
        : runs == null ? new PipelineRunsStatus( false, "NOT_CONFIGURED", NO_SERVICE ) : runs.status();
      json.put( "enabled", on ).put( "ready", now.ready() ).put( "reasonCode", now.reasonCode() ).put( "reason", now.reason() );
      return json( 200, json );
    } );
  }

  /**
   * Whether pipelines may run inside this server (CWDI-327), for administrators: the switch, whether it was set at all,
   * and who set it last.
   */
  @GET
  @Path( "/server-runs" )
  public Response serverRuns() {
    return answer( () -> {
      onlyAdministrators();
      return json( 200, describe( settings.serverRuns() ) );
    } );
  }

  /** Sets the switch, for administrators. Each change is in the server log and the audit, with the old and new value. */
  @PUT
  @Path( "/server-runs" )
  @Consumes( MediaType.APPLICATION_JSON )
  public Response chooseServerRuns( String body, @HeaderParam( "Content-Type" ) String type ) {
    return answer( () -> {
      onlyAdministrators();
      onlyJson( type );
      boolean allowed = readAllowed( body );
      String by = user.get();
      PipelineRunSettings.ServerRuns before;
      try {
        before = settings.choose( allowed, by );
      } catch ( IOException e ) {
        logger.error( "The choice about pipeline runs inside this server couldn't be saved", e );
        throw new Refused( 500, "NOT_SAVED", "The choice couldn't be saved. The server's log says why." );
      }
      serverRuns.recordChange( before.allowed(), allowed, by );
      return json( 200, describe( settings.serverRuns() ) );
    } );
  }

  private void onlyAdministrators() throws Refused {
    if ( !access.isAdministrator() ) {
      throw new Refused( 403, "NOT_ALLOWED", "Only an administrator can see or change this." );
    }
  }

  static boolean readAllowed( String body ) throws Refused {
    JsonNode json;
    try {
      json = body == null || body.length() > 1000 ? null : JSON.readTree( body );
    } catch ( IOException e ) {
      json = null;
    }
    if ( json == null || !json.isObject() || json.size() != 1 || !json.has( "allowed" ) || !json.get( "allowed" ).isBoolean() ) {
      throw new Refused( 400, "BAD_REQUEST", "Send {\"allowed\": true} or {\"allowed\": false}." );
    }
    return json.get( "allowed" ).booleanValue();
  }

  private static ObjectNode describe( PipelineRunSettings.ServerRuns now ) {
    ObjectNode json = JSON.createObjectNode().put( "allowed", now.allowed() ).put( "decided", now.decided() )
      .put( "source", now.source().name() ).put( "changedBy", now.changedBy() )
      .put( "changedAt", now.changedAt() == null ? null : now.changedAt().toString() );
    if ( !now.decided() ) {
      json.put( "notice", ServerRunsPolicy.NOT_SET_NOTICE );
    }
    return json;
  }

  private static final String OFF = "Running on workers is switched off on this server.";
  private static final String NO_SERVICE = "No place to run pipelines is set up on this server.";

  /** @param from {@code console} when a person pressed "Run"; for lists only, it gives no rights */
  @POST
  @Consumes( MediaType.APPLICATION_JSON )
  public Response submit( String body, @HeaderParam( "Content-Type" ) String type, @HeaderParam( "X-Helix-Origin" ) String from ) {
    return answer( () -> {
      onlyJson( type );
      if ( !settings.useRunService() ) {
        throw new Refused( 503, "SWITCHED_OFF", OFF );
      }
      PipelineRunRequest request = read( body, "console".equals( from ) ? PipelineRunOrigin.RUN_NOW : PipelineRunOrigin.API );
      PipelineRunSubmission submission = service().submit( request );
      PipelineRun run = submission.run();
      boolean repeated = submission.outcome() == PipelineRunSubmission.Outcome.REPEATED;
      if ( repeated && ( !request.path().equals( run.path() ) || !access.mayUse( run ) ) ) {
        // the service should have refused it
        throw new PipelineRunRefused( PipelineRunRefused.Kind.REQUEST_ID_REUSED, "This requestId was used for another run." );
      }
      Response.ResponseBuilder ok = Response.status( repeated ? 200 : 201 ).type( JSON_UTF8 ).header( "Cache-Control", "no-store" )
        .entity( describe( run ).toString() );
      return repeated ? ok.build() : ok.location( URI.create( "pipeline-runs/" + segment( run.id() ) ) ).build();
    } );
  }

  @GET
  @Path( "/{id}" )
  public Response get( @PathParam( "id" ) String id ) {
    return answer( () -> json( 200, describe( run( id ) ) ) );
  }

  /** The last lines of the log, as text. Every read is audited, so ask when somebody wants to see it, not in a loop. */
  @GET
  @Path( "/{id}/log" )
  public Response log( @PathParam( "id" ) String id, @QueryParam( "lines" ) @DefaultValue( "500" ) int lines ) {
    return answer( () -> {
      PipelineRun run = run( id );
      IPipelineRunLogAccess rule = logAccess.get();
      if ( rule == null || !rule.openLog( run ) ) {
        throw notThere();
      }
      List<String> log = service().log( run.id(), Math.max( 1, Math.min( lines, MOST_LINES ) ) );
      return Response.ok( String.join( "\n", log ), "text/plain;charset=UTF-8" ).header( "X-Content-Type-Options", "nosniff" )
        .header( "Content-Security-Policy", "default-src 'none'; sandbox" ).header( "Cache-Control", "no-store" ).build();
    } );
  }

  /** Doesn't ask for the right to run pipelines: whoever started a run can stop it. */
  @POST
  @Path( "/{id}/stop" )
  @Consumes( MediaType.APPLICATION_JSON )
  public Response stop( @PathParam( "id" ) String id, @HeaderParam( "Content-Type" ) String type ) {
    return answer( () -> {
      onlyJson( type );
      PipelineRun run = run( id );
      if ( run.state().hasEnded() || !service().control( run.id(), PipelineRunControl.STOP ) ) {
        throw new Refused( 409, "HAS_ENDED", "The run has already ended." );
      }
      return json( 202, describe( run( id ) ) );
    } );
  }

  /** {@code @Consumes} lets a request without a content type through, and a page of another site can send one. */
  private static void onlyJson( String type ) throws Refused {
    if ( type == null || !type.split( ";" )[ 0 ].trim().equalsIgnoreCase( MediaType.APPLICATION_JSON ) ) {
      throw new Refused( 415, "NOT_JSON", "Send this request as application/json." );
    }
  }

  private IPipelineRunService service() throws PipelineRunRefused {
    IPipelineRunService runs = service.get();
    if ( runs == null ) {
      throw new PipelineRunRefused( PipelineRunRefused.Kind.NOT_CONFIGURED, NO_SERVICE );
    }
    return runs;
  }

  /** The run, if the current user may see it. */
  private PipelineRun run( String id ) throws Refused, PipelineRunRefused {
    Optional<PipelineRun> run = service().get( id );
    if ( run.isEmpty() || !access.mayUse( run.get() ) ) {
      throw notThere();
    }
    return run.get();
  }

  private static Refused notThere() {
    return new Refused( 404, "NOT_FOUND", "There is no such run, or it isn't yours." );
  }

  // --- the request ---

  static PipelineRunRequest read( String body, PipelineRunOrigin origin ) throws Refused {
    if ( body == null || body.length() > LONGEST_REQUEST ) {
      throw unreadable( body == null ? "The request is empty." : "The request is too long." );
    }
    JsonNode json;
    try {
      json = JSON.readTree( body );
    } catch ( IOException e ) {
      // not its message: it quotes the request, which can hold a password as a parameter
      throw unreadable( "The request isn't valid JSON." );
    }
    if ( !( json instanceof ObjectNode ) ) {
      throw unreadable( "The request must be a JSON object." );
    }
    for ( Map.Entry<String, JsonNode> field : json.properties() ) {
      if ( !FIELDS.contains( field.getKey() ) ) {
        throw unreadable( "Unknown field \"" + field.getKey() + "\"." );
      }
    }
    String path = text( json, "path" );
    if ( path == null ) {
      throw unreadable( "\"path\" is missing." );
    }
    try {
      PipelineRunRequest.Builder request = PipelineRunRequest.ofFile( path, origin ).requestId( text( json, "requestId" ) )
        .parameters( texts( json, "parameters" ) ).variables( texts( json, "variables" ) ).arguments( list( json, "arguments" ) )
        .logLevel( text( json, "logLevel" ) ).safeMode( flag( json, "safeMode" ) ).gatherMetrics( flag( json, "gatherMetrics" ) );
      String entry = text( json, "startEntry" );
      return ( entry == null ? request : request.startEntry( entry ) ).build();
    } catch ( IllegalArgumentException e ) {
      throw unreadable( "The request can't be used: " + e.getMessage() + "." );
    }
  }

  private static Refused unreadable( String message ) {
    return new Refused( 400, "BAD_REQUEST", message );
  }

  private static String text( JsonNode json, String name ) throws Refused {
    JsonNode value = json.get( name );
    if ( value == null || value.isNull() ) {
      return null;
    }
    if ( !value.isTextual() || value.asText().isBlank() ) {
      throw unreadable( "\"" + name + "\" must be a text." );
    }
    return value.asText();
  }

  private static boolean flag( JsonNode json, String name ) throws Refused {
    JsonNode value = json.get( name );
    if ( value != null && !value.isNull() && !value.isBoolean() ) {
      throw unreadable( "\"" + name + "\" must be true or false." );
    }
    return value != null && value.asBoolean();
  }

  private static Map<String, String> texts( JsonNode json, String name ) throws Refused {
    JsonNode value = json.get( name );
    Map<String, String> texts = new HashMap<>();
    if ( value == null || value.isNull() ) {
      return texts;
    }
    if ( !value.isObject() ) {
      throw unreadable( "\"" + name + "\" must be an object of names and values." );
    }
    for ( Map.Entry<String, JsonNode> entry : value.properties() ) {
      if ( !entry.getValue().isValueNode() || entry.getValue().isNull() ) {
        throw unreadable( "A value in \"" + name + "\" isn't a text, a number, or true or false." );
      }
      texts.put( entry.getKey(), entry.getValue().asText() );
    }
    return texts;
  }

  private static List<String> list( JsonNode json, String name ) throws Refused {
    JsonNode value = json.get( name );
    List<String> list = new ArrayList<>();
    if ( value == null || value.isNull() ) {
      return list;
    }
    for ( JsonNode item : value.isArray() ? value : JSON.createArrayNode().addNull() ) {
      if ( !item.isValueNode() || item.isNull() ) {
        throw unreadable( "\"" + name + "\" must be a list of texts." );
      }
      list.add( item.asText() );
    }
    return list;
  }

  // --- the answers ---

  private ObjectNode describe( PipelineRun run ) {
    ObjectNode json = JSON.createObjectNode();
    json.put( "id", run.id() ).put( "kind", run.kind().name() ).put( "path", run.path() ).put( "name", run.name() ).put( "user", run.user() )
      .put( "origin", run.origin().name() ).put( "state", run.state().name() ).put( "ended", run.state().hasEnded() )
      .put( "succeeded", run.succeeded() ).put( "reasonCode", run.reasonCode() ).put( "reason", run.reason() )
      // not "errors": the first run service can't count them yet, and 0 would read as a fact
      .put( "exitStatus", run.exitStatus() ).put( "submittedAt", time( run.submitted() ) )
      .put( "startedAt", time( run.started() ) ).put( "endedAt", time( run.ended() ) );
    if ( access.isAdministrator() ) {
      json.put( "worker", run.worker() );
    }
    // CWDI-369: numbers only, for anyone who may see the run; never which worker or why that one
    PipelineRunEstimate e = run.estimate();
    if ( e != null && !e.isEmpty() && !run.state().hasEnded() ) {
      ObjectNode est = json.putObject( "estimate" );
      est.put( "usualMs", e.usualMs() ).put( "slowMs", e.slowMs() ).put( "basedOnRuns", e.basedOnRuns() )
        .put( "waitMinMs", e.waitMinMs() ).put( "waitMaxMs", e.waitMaxMs() ).put( "unknownAhead", e.unknownAhead() );
    }
    return json;
  }

  private static String time( Instant instant ) {
    return instant == null ? null : instant.toString();
  }

  private static String segment( String id ) {
    return java.net.URLEncoder.encode( id, java.nio.charset.StandardCharsets.UTF_8 ).replace( "+", "%20" );
  }

  private static Response json( int status, ObjectNode json ) {
    return Response.status( status ).type( JSON_UTF8 ).header( "Cache-Control", "no-store" ).entity( json.toString() ).build();
  }

  private static int statusOf( PipelineRunRefused.Kind kind ) {
    return switch ( kind ) {
      case NOT_ALLOWED -> 403;
      case NOT_FOUND -> 404;
      case INVALID -> 422;
      case TOO_MANY -> 429;
      case NOT_CONFIGURED, UNREACHABLE -> 503;
      case APPROVAL_NEEDED, REQUEST_ID_REUSED -> 409;
    };
  }

  private static Response answer( Call call ) {
    int status;
    String code;
    String message;
    try {
      return call.answer();
    } catch ( Refused e ) {
      status = e.status;
      code = e.code;
      message = e.getMessage();
    } catch ( PipelineRunRefused e ) {
      status = statusOf( e.getKind() );
      code = e.getKind().name();
      message = e.getMessage();
    } catch ( RuntimeException e ) {
      logger.error( "A call about pipeline runs failed", e );
      status = 500;
      code = "ERROR";
      message = "The server couldn't answer. Its log says why.";
    }
    return json( status, JSON.createObjectNode().put( "code", code ).put( "message", message ) );
  }
}
