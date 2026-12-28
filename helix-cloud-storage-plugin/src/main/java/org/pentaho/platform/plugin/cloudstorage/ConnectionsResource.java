/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package org.pentaho.platform.plugin.cloudstorage;

import com.fasterxml.jackson.core.JsonLocation;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonMappingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.exc.UnrecognizedPropertyException;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.DELETE;
import jakarta.ws.rs.DefaultValue;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.PUT;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.QueryParam;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.pentaho.platform.plugin.cloudstorage.ApiException.Code;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

/**
 * Administrators' VFS connections (CWBA-573, moved from data-access's {@code /settings/vfs-connections}):
 * {@code /plugin/helix-cloud-storage/api/v1/connections}. The same requests and answers as before the move. Secrets
 * are write-only: sent in {@code secrets}, never returned (each shows only whether one is saved); one left out or null
 * keeps the saved value, "" removes it. Everything here is for administrators (Administer Security).
 */
@Path( "/helix-cloud-storage/api/v1/connections" )
@Produces( MediaType.APPLICATION_JSON )
public class ConnectionsResource {

  private static final Log LOG = LogFactory.getLog( ConnectionsResource.class );
  /** As data-access's datasets API: unknown fields and duplicate keys are refused; answers are indented, keys sorted. */
  static final ObjectMapper MAPPER = JsonMapper.builder()
    .enable( DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES )
    .enable( DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES )
    .enable( DeserializationFeature.FAIL_ON_NUMBERS_FOR_ENUMS )
    .enable( DeserializationFeature.FAIL_ON_READING_DUP_TREE_KEY )
    .enable( SerializationFeature.INDENT_OUTPUT )
    .enable( SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS )
    .build();

  private final Supplier<VfsConnectionAdmin> admin;

  public ConnectionsResource( Supplier<VfsConnectionAdmin> admin ) {
    this.admin = admin;
  }

  /** On the server: the admin side of the plugin's own service. */
  public ConnectionsResource( CloudStorageRegistrar registrar ) {
    this( registrar::admin );
  }

  private VfsConnectionAdmin admin() {
    VfsConnectionAdmin a = admin.get();
    if ( a == null ) {
      throw new ApiException( Code.CONFLICT, "Cloud storage isn't running: another VFS connections service is registered "
        + "(an older data-access). See the server log." );
    }
    return a;
  }

  /** {@code [{id, name, type, settings, secrets: {field: saved?}, container, prefix, shares: [{kind, name, access}], created…}]}. */
  @GET
  public Response list() {
    return respond( () -> ok( admin().list() ) );
  }

  /** Roles or users for "Shared with": {@code ?kind=roles|users&q=&limit=} answers {@code {names, more}} (at most 100). */
  @GET
  @Path( "principals" )
  public Response principals( @QueryParam( "kind" ) String kind, @QueryParam( "q" ) String q, @QueryParam( "limit" ) Integer limit ) {
    return respond( () -> ok( admin().principals( kind, q, limit ) ) );
  }

  /** Every storage provider on the server, with its fields and, for S3, its presets. */
  @GET
  @Path( "types" )
  public Response types() {
    return respond( () -> ok( admin().types() ) );
  }

  /** {@code {allowed, chosen, network}}: the server folders local connections may use (CWBA-1080). Administrators. */
  @GET
  @Path( "server-folders" )
  public Response serverFolders() {
    return respond( () -> ok( admin().serverFolders() ) );
  }

  /** {@code {folders: [...]}} replaces the chosen server folders; answers as GET. Administrators; audited. */
  @PUT
  @Path( "server-folders" )
  @Consumes( MediaType.APPLICATION_JSON )
  public Response chooseServerFolders( String body ) {
    return respond( () -> ok( admin().chooseServerFolders( readFolders( body ) ) ) );
  }

  private static List<String> readFolders( String body ) throws java.io.IOException {
    com.fasterxml.jackson.databind.JsonNode n = MAPPER.readTree( body == null || body.isBlank() ? "{}" : body );
    if ( !n.isObject() || !n.path( "folders" ).isArray() || n.size() != 1 ) {
      throw new ApiException( Code.INVALID_REQUEST, "Send {\"folders\": [\"/path\", ...]}" );
    }
    List<String> out = new java.util.ArrayList<>();
    for ( com.fasterxml.jackson.databind.JsonNode f : n.path( "folders" ) ) {
      if ( !f.isTextual() ) {
        throw new ApiException( Code.INVALID_REQUEST, "Each folder must be a text: the absolute path of a folder of the server" );
      }
      out.add( f.asText() );
    }
    return out;
  }

  @GET
  @Path( "{id}" )
  public Response get( @PathParam( "id" ) String id ) {
    return respond( () -> ok( admin().get( id ) ) );
  }

  /** Creates one; answers it as listed (201). */
  @POST
  @Consumes( MediaType.APPLICATION_JSON )
  public Response create( String body ) {
    return respond( () -> Response.status( 201 ).entity( MAPPER.writeValueAsString( admin().create( read( body ) ) ) )
      .type( MediaType.APPLICATION_JSON ).build() );
  }

  /** Changes one; fields left out keep their values. A rename is refused (409) while datasets read from it. */
  @PUT
  @Path( "{id}" )
  @Consumes( MediaType.APPLICATION_JSON )
  public Response update( @PathParam( "id" ) String id, String body ) {
    return respond( () -> ok( admin().update( id, read( body ) ) ) );
  }

  /** Deletes one. While datasets read from it, answers 409 with them unless {@code confirm=true}. */
  @DELETE
  @Path( "{id}" )
  public Response delete( @PathParam( "id" ) String id, @QueryParam( "confirm" ) @DefaultValue( "false" ) boolean confirm ) {
    return respond( () -> {
      admin().delete( id, confirm );
      return Response.noContent().build();
    } );
  }

  /** The datasets that read from it: {@code [{id, name, owner}]}. */
  @GET
  @Path( "{id}/usage" )
  public Response usage( @PathParam( "id" ) String id ) {
    return respond( () -> ok( admin().usage( admin().get( id ).name ) ) );
  }

  /** Tests a connection without saving it. Answers {@code {ok: true}} or {@code {ok: false, error}}; never a secret. */
  @POST
  @Path( "test" )
  @Consumes( MediaType.APPLICATION_JSON )
  public Response test( @QueryParam( "id" ) String id, String body ) {
    return respond( () -> {
      VfsConnectionAdmin.Request r = body == null || body.isBlank() ? null : read( body );
      String error = admin().test( id == null || id.isBlank() ? null : id, r );
      Map<String, Object> out = new LinkedHashMap<>();
      out.put( "ok", error == null );
      if ( error != null ) {
        out.put( "error", error );
      }
      return ok( out );
    } );
  }

  // ------------------------------------------------------------------------------------------------

  @FunctionalInterface
  interface Action {
    Response run() throws Exception;
  }

  /** Runs a request, answering refusals with their code and problems, anything else as {@code internal}. */
  static Response respond( Action action ) {
    try {
      return action.run();
    } catch ( ApiException e ) {
      return error( e.getCode(), e.getMessage(), e.getPath(), e.getProblems() );
    } catch ( Exception e ) {
      LOG.error( "Cloud storage API request failed", e );
      return error( Code.INTERNAL, "The server could not complete the request; see the server log", "", List.of() );
    }
  }

  private static Response error( Code code, String message, String path, List<ApiException.Problem> problems ) {
    ObjectNode body = MAPPER.createObjectNode();
    body.put( "code", code.wire() );
    body.put( "message", message );
    if ( path != null && !path.isEmpty() ) {
      body.put( "path", path );
    }
    if ( !problems.isEmpty() ) {
      ArrayNode list = body.putArray( "problems" );
      for ( ApiException.Problem p : problems ) {
        list.addObject().put( "path", p.path() ).put( "message", p.message() );
      }
    }
    String text;
    try {
      text = MAPPER.writeValueAsString( body );
    } catch ( Exception e ) {
      text = "{\"code\":\"internal\"}";
    }
    return Response.status( code.getStatus() ).entity( text ).type( MediaType.APPLICATION_JSON ).build();
  }

  private static Response ok( Object entity ) throws JsonProcessingException {
    return Response.ok( MAPPER.writeValueAsString( entity ) ).build();
  }

  static VfsConnectionAdmin.Request read( String body ) {
    if ( body == null || body.isBlank() ) {
      throw new ApiException( Code.INVALID_REQUEST, "Send the connection as JSON" );
    }
    try {
      return MAPPER.readValue( body, VfsConnectionAdmin.Request.class );
    } catch ( JsonMappingException e ) {
      String path = pathOf( e.getPath() );
      if ( e instanceof UnrecognizedPropertyException ) {
        throw new ApiException( Code.INVALID_REQUEST, path, at( path ) + "is not a known field", null, e );
      }
      if ( !e.getPath().isEmpty() ) {
        throw new ApiException( Code.INVALID_REQUEST, path, at( path ) + "has the wrong type ("
          + e.getOriginalMessage().split( "\n" )[ 0 ] + ")", null, e );
      }
      throw notJson( e );
    } catch ( JsonProcessingException e ) {
      throw notJson( e );
    }
  }

  /** "path: " before a message, as data-access words it. */
  private static String at( String path ) {
    return path.isEmpty() ? "" : path + ": ";
  }

  private static ApiException notJson( JsonProcessingException e ) {
    JsonLocation at = e.getLocation();
    String where = at == null ? "" : " at line " + at.getLineNr() + ", column " + at.getColumnNr();
    return new ApiException( Code.INVALID_REQUEST, "", "is not valid JSON" + where + ": " + e.getOriginalMessage(), null, e );
  }

  static String pathOf( List<JsonMappingException.Reference> references ) {
    StringBuilder path = new StringBuilder();
    for ( JsonMappingException.Reference ref : references ) {
      if ( ref.getFieldName() != null ) {
        if ( path.length() > 0 ) {
          path.append( '.' );
        }
        path.append( ref.getFieldName() );
      } else if ( ref.getIndex() >= 0 ) {
        path.append( '[' ).append( ref.getIndex() ).append( ']' );
      }
    }
    return path.toString();
  }
}
