/* SPDX-FileCopyrightText: 2027 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.helix.brand;

import org.pentaho.platform.api.audit.AuditEvent;
import org.pentaho.platform.engine.core.audit.AuditTrail;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.DELETE;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.PUT;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.QueryParam;
import jakarta.ws.rs.core.CacheControl;
import jakarta.ws.rs.core.Context;
import jakarta.ws.rs.core.EntityTag;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import java.io.IOException;
import java.io.InputStream;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import org.codehaus.enunciate.Facet;
import org.glassfish.jersey.media.multipart.FormDataParam;
import org.pentaho.platform.api.engine.IAuthorizationPolicy;
import org.pentaho.platform.engine.core.system.PentahoSessionHolder;
import org.pentaho.platform.engine.core.system.PentahoSystem;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The brand API (CWBA-1483), as docs/api/brand-v1.openapi.yaml: GET /api/helix/brand and /brand/assets/{file} for
 * anyone (the security configuration lets them through signed out), everything else for Manage Branding only. The
 * permission is checked before anything is read, so a refused caller learns nothing (not even whether a draft exists).
 * The CSRF token for the changing calls is checked by the CSRF filter (applicationContext-spring-security-csrf.xml).
 * /api/helix/brand.css is {@link BrandCssResource}.
 */
@Path( "/helix/brand" )
@Facet( name = "Unsupported" )
public class BrandResource {

  private static final Logger log = LoggerFactory.getLogger( BrandResource.class );
  private static final ObjectMapper JSON = new ObjectMapper();
  /** brand.json's largest size (the contract's 64 KB). */
  static final int MAX_BRAND_JSON = 64 * 1024;
  static final String PUBLIC_CACHE = "public, max-age=60";
  static final String IMMUTABLE = "public, max-age=31536000, immutable";
  static final String ASSET_CSP = "default-src 'none'; style-src 'unsafe-inline'; sandbox";
  static final String MANAGE_BRANDING = "org.pentaho.helix.branding.manage";

  /** Who calls: the platform in production, stubs in tests. */
  interface Caller {
    boolean canManageBranding();

    String user();

    String contextPath();

    /** The request's language (Accept-Language), or null. */
    String language();

    /** The signed-in user's roles, as the server names them (CWBA-1498). */
    default List<String> roles() {
      return List.of();
    }
  }

  @Context
  HttpServletRequest request;

  private final BrandService injected;
  private final Caller injectedCaller;

  public BrandResource() {
    this( null, null );
  }

  BrandResource( BrandService service, Caller caller ) {
    this.injected = service;
    this.injectedCaller = caller;
  }

  BrandService service() {
    return injected != null ? injected : BrandService.forServer();
  }

  Caller caller() {
    return injectedCaller != null ? injectedCaller : new PlatformCaller( request );
  }

  // ------------------------------------------------------------------ public

  @GET
  @Produces( MediaType.APPLICATION_JSON )
  public Response getBrand( @jakarta.ws.rs.HeaderParam( "If-None-Match" ) String ifNoneMatch ) {
    BrandService s = service();
    BrandService.Snapshot snap = s.published();
    Caller c = caller();
    String language = c.language();
    // the texts depend on the language, so the tag does too
    String tag = snap.hash() + ( language == null ? "" : "-" + language.replaceAll( "[^A-Za-z0-9-]", "" ) );
    if ( matches( ifNoneMatch, tag ) ) {
      return Response.notModified( new EntityTag( tag ) ).header( "Cache-Control", PUBLIC_CACHE )
        .header( "Vary", "Accept-Language" ).build();
    }
    Map<String, Object> view = BrandView.publicView( snap, s.tokenMap(), c.contextPath(), language );
    return Response.ok( json( view ), MediaType.APPLICATION_JSON ).tag( new EntityTag( tag ) )
      .header( "Cache-Control", PUBLIC_CACHE ).header( "Vary", "Accept-Language" )
      .header( "X-Content-Type-Options", "nosniff" ).build();
  }

  @GET
  @Path( "/assets/{file}" )
  public Response getAsset( @PathParam( "file" ) String file ) {
    Optional<BrandService.Asset> a = service().asset( file );
    if ( a.isEmpty() || !file.endsWith( "." + a.get().type() ) ) {
      return Response.status( Response.Status.NOT_FOUND ).build();
    }
    return Response.ok( a.get().bytes(), mediaType( a.get().type() ) ).header( "Cache-Control", IMMUTABLE )
      .header( "X-Content-Type-Options", "nosniff" ).header( "Content-Security-Policy", ASSET_CSP ).build();
  }

  // ------------------------------------------------------------------ signed in

  /**
   * The navigation worked out for the signed-in user from the published brand's rules (CWBA-1498), as the bootstrap's
   * {@code brand.layout.nav}: to refresh it without reloading. Any signed-in user; never the rules themselves (those
   * are in the draft and the export, for Manage Branding). Hiding is for comfort: the server still refuses what the
   * user may not do.
   */
  @GET
  @Path( "/nav" )
  @Produces( MediaType.APPLICATION_JSON )
  public Response getNav() {
    Caller c = caller();
    if ( c.user() == null ) {
      return message( 401, "sign in first" );
    }
    BrandService.Snapshot snap = service().published();
    return noStore( Response.ok( json( BrandNav.resolve( snap.pack().brand(), c.language(), c.roles(),
      c.canManageBranding() ) ), MediaType.APPLICATION_JSON ).header( "X-Content-Type-Options", "nosniff" ) );
  }

  // ------------------------------------------------------------------ Manage Branding

  @GET
  @Path( "/status" )
  @Produces( MediaType.APPLICATION_JSON )
  public Response getStatus() throws IOException {
    if ( !allowed( "status" ) ) {
      return forbidden();
    }
    return noStore( Response.ok( json( service().status() ), MediaType.APPLICATION_JSON ) );
  }

  @GET
  @Path( "/draft" )
  @Produces( MediaType.APPLICATION_JSON )
  public Response getDraft() throws IOException {
    if ( !allowed( "draft" ) ) {
      return forbidden();
    }
    return noStore( Response.ok( json( draftView( service().draft() ) ), MediaType.APPLICATION_JSON ) );
  }

  @PUT
  @Path( "/draft" )
  @Consumes( MediaType.APPLICATION_JSON )
  @Produces( MediaType.APPLICATION_JSON )
  public Response saveDraft( InputStream body ) throws IOException {
    if ( !allowed( "save the draft" ) ) {
      return forbidden();
    }
    byte[] bytes = readAtMost( body, MAX_BRAND_JSON );
    if ( bytes == null ) {
      return invalid( 413, problem( "brand.json", "SCHEMA", "brand.json is larger than 64 KB" ) );
    }
    JsonNode brand;
    try {
      brand = JSON.readTree( bytes );
    } catch ( IOException e ) {
      return invalid( 422, problem( "brand.json", "SCHEMA", "brand.json is not JSON" ) );
    }
    try {
      return noStore( Response.ok( json( draftView( service().saveDraft( brand, caller().user() ) ) ),
        MediaType.APPLICATION_JSON ) );
    } catch ( BrandService.InvalidException e ) {
      return invalid( 422, e.result );
    }
  }

  @DELETE
  @Path( "/draft" )
  public Response discardDraft() throws IOException {
    if ( !allowed( "discard the draft" ) ) {
      return forbidden();
    }
    service().discardDraft();
    return Response.noContent().build();
  }

  @GET
  @Path( "/draft/brand.css" )
  @Produces( "text/css" )
  public Response getDraftCss() throws IOException {
    if ( !allowed( "the draft's brand.css" ) ) {
      return forbidden();
    }
    return noStore( Response.ok( service().draftCss(), "text/css; charset=utf-8" )
      .header( "X-Content-Type-Options", "nosniff" ) );
  }

  @GET
  @Path( "/draft/files/{path: .+}" )
  public Response getDraftFile( @PathParam( "path" ) String path ) throws IOException {
    if ( !allowed( "a draft file" ) ) {
      return forbidden();
    }
    if ( path == null || !BrandPack.PATH.matcher( path ).matches() ) {
      return Response.status( Response.Status.NOT_FOUND ).build();
    }
    byte[] b = service().draft().pack().file( path );
    if ( b == null ) {
      return Response.status( Response.Status.NOT_FOUND ).build();
    }
    String type = BrandPack.type( b );
    return noStore( Response.ok( b, mediaType( type ) ).header( "X-Content-Type-Options", "nosniff" )
      .header( "Content-Security-Policy", ASSET_CSP ) );
  }

  @PUT
  @Path( "/draft/files/{path: .+}" )
  @Consumes( { "image/png", "image/jpeg", "image/svg+xml", "font/woff2", MediaType.APPLICATION_OCTET_STREAM } )
  @Produces( MediaType.APPLICATION_JSON )
  public Response putDraftFile( @PathParam( "path" ) String path, @QueryParam( "licenseConfirmed" ) String license,
                                InputStream body ) throws IOException {
    if ( !allowed( "upload a draft file" ) ) {
      return forbidden();
    }
    if ( path == null || !BrandPack.PATH.matcher( path ).matches() ) {
      return invalid( 422, problem( "files", "IMAGE_TYPE", "Not a pack path: logos/, signin/ or client/ with a "
        + "lower-case name and .png, .jpg or .jpeg (.svg for logos/), or fonts/ with .woff2" ) );
    }
    boolean font = path.startsWith( "fonts/" );
    if ( font && !"true".equals( license ) ) {
      // CWBA-1495: the administrator confirms the font's licence allows use on the web, for every file
      return invalid( 422, problem( path, "FONT_LICENSE", "Confirm that the font's licence allows its use on the web "
        + "(licenseConfirmed=true)" ) );
    }
    byte[] bytes = readAtMost( body, font ? BrandFont.MAX_BYTES : BrandImages.MAX_BYTES );
    if ( bytes == null ) {
      return invalid( 413, problem( path, font ? "FONT_SIZE" : "IMAGE_SIZE", "The file is larger than "
        + ( font ? "400" : "512" ) + " KB" ) );
    }
    try {
      return noStore( Response.ok( json( draftView( service().putDraftFile( path, bytes, caller().user() ) ) ),
        MediaType.APPLICATION_JSON ) );
    } catch ( BrandService.InvalidException e ) {
      return invalid( sizeRule( e.result, "IMAGE_SIZE" ) || sizeRule( e.result, "FONT_SIZE" ) ? 413 : 422, e.result );
    }
  }

  /** An image upload (no licence question). */
  public Response putDraftFile( String path, InputStream body ) throws IOException {
    return putDraftFile( path, null, body );
  }

  @DELETE
  @Path( "/draft/files/{path: .+}" )
  public Response deleteDraftFile( @PathParam( "path" ) String path ) throws IOException {
    if ( !allowed( "remove a draft file" ) ) {
      return forbidden();
    }
    if ( path != null && BrandPack.PATH.matcher( path ).matches() ) {
      service().deleteDraftFile( path, caller().user() );
    }
    return Response.noContent().build();
  }

  @POST
  @Path( "/publish" )
  @Consumes( { MediaType.APPLICATION_JSON, MediaType.WILDCARD } )
  @Produces( MediaType.APPLICATION_JSON )
  public Response publish( InputStream body ) throws IOException {
    if ( !allowed( "publish" ) ) {
      return forbidden();
    }
    JsonNode req = readBody( body );
    if ( req == null ) {
      return Response.status( Response.Status.BAD_REQUEST ).build();
    }
    Integer expected = optionalInt( req, "expectedRevision" );
    String user = caller().user();
    try {
      int n = service().publish( user, expected );
      audit( "publish", n, null );
      return noStore( Response.ok( json( service().status() ), MediaType.APPLICATION_JSON ) );
    } catch ( BrandService.NotFoundException e ) {
      return message( 404, e.getMessage() );
    } catch ( BrandService.InvalidException e ) {
      return invalid( 422, e.result );
    } catch ( BrandStore.ConflictException e ) {
      return message( 409, e.getMessage() );
    }
  }

  @GET
  @Path( "/revisions" )
  @Produces( MediaType.APPLICATION_JSON )
  public Response getRevisions() throws IOException {
    if ( !allowed( "revisions" ) ) {
      return forbidden();
    }
    List<Map<String, Object>> out = new java.util.ArrayList<>();
    for ( JsonNode r : service().revisions() ) {
      Map<String, Object> m = new LinkedHashMap<>();
      m.put( "revision", r.path( "revision" ).asInt() );
      m.put( "current", r.path( "current" ).asBoolean() );
      m.put( "name", r.path( "name" ).isTextual() ? r.path( "name" ).asText() : null );
      m.put( "isDefault", r.path( "isDefault" ).asBoolean( false ) );
      m.put( "publishedBy", r.path( "by" ).asText( null ) );
      m.put( "publishedAt", r.path( "at" ).asText( null ) );
      m.put( "action", r.path( "action" ).asText( null ) );
      if ( r.has( "from" ) ) {
        m.put( "from", r.path( "from" ).asInt() );
      }
      if ( r.path( "unreadable" ).asBoolean( false ) ) {
        m.put( "unreadable", true );
      }
      out.add( m );
    }
    return noStore( Response.ok( json( out ), MediaType.APPLICATION_JSON ) );
  }

  @POST
  @Path( "/revert" )
  @Consumes( MediaType.APPLICATION_JSON )
  @Produces( MediaType.APPLICATION_JSON )
  public Response revert( InputStream body ) throws IOException {
    if ( !allowed( "revert" ) ) {
      return forbidden();
    }
    JsonNode req = readBody( body );
    Integer revision = req == null ? null : optionalInt( req, "revision" );
    if ( revision == null || revision < 0 ) {
      return message( 400, "revision is required" );
    }
    try {
      int n = service().revert( revision, caller().user(), optionalInt( req, "expectedRevision" ) );
      audit( "revert", n, "from revision " + revision );
      return noStore( Response.ok( json( service().status() ), MediaType.APPLICATION_JSON ) );
    } catch ( BrandService.NotFoundException e ) {
      return message( 404, e.getMessage() );
    } catch ( BrandService.InvalidException e ) {
      return invalid( 422, e.result );
    } catch ( BrandStore.ConflictException e ) {
      return message( 409, e.getMessage() );
    }
  }

  @POST
  @Path( "/reset" )
  @Consumes( { MediaType.APPLICATION_JSON, MediaType.WILDCARD } )
  @Produces( MediaType.APPLICATION_JSON )
  public Response reset( InputStream body ) throws IOException {
    if ( !allowed( "reset" ) ) {
      return forbidden();
    }
    JsonNode req = readBody( body );
    if ( req == null ) {
      return Response.status( Response.Status.BAD_REQUEST ).build();
    }
    try {
      int n = service().reset( caller().user(), optionalInt( req, "expectedRevision" ) );
      audit( "reset", n, "to the Helix default" );
      return noStore( Response.ok( json( service().status() ), MediaType.APPLICATION_JSON ) );
    } catch ( BrandStore.ConflictException e ) {
      return message( 409, e.getMessage() );
    }
  }

  @GET
  @Path( "/export" )
  @Produces( "application/zip" )
  public Response export( @QueryParam( "which" ) String which, @QueryParam( "revision" ) Integer revision )
    throws IOException {
    if ( !allowed( "export" ) ) {
      return forbidden();
    }
    if ( which != null && !"published".equals( which ) && !"draft".equals( which ) ) {
      return message( 400, "which is published or draft" );
    }
    Optional<BrandPack> pack = service().exportPack( which, revision );
    if ( pack.isEmpty() ) {
      return message( 404, revision != null ? "Revision " + revision + " is not kept" : "There is no draft" );
    }
    String id = pack.get().brand().path( "id" ).asText( "helix" ).replaceAll( "[^a-z0-9-]", "" );
    String suffix = revision != null ? "-r" + revision
      : "draft".equals( which ) ? "-draft" : "-r" + service().published().revision();
    return noStore( Response.ok( BrandZip.write( pack.get() ), "application/zip" )
      .header( "Content-Disposition", "attachment; filename=\"" + ( id.isEmpty() ? "helix" : id ) + suffix + ".zip\"" )
      .header( "X-Content-Type-Options", "nosniff" ) );
  }

  /**
   * A Keycloak theme JAR (login, CWBA-1496; account console, CWBA-1512; e-mail, CWBA-1513) made from the published
   * pack, or the draft. Manage Branding, as export. The customer's Keycloak gets it from the administrator; the server
   * sends nothing to Keycloak.
   */
  @GET
  @Path( "/keycloak-theme.jar" )
  @Produces( "application/java-archive" )
  public Response keycloakTheme( @QueryParam( "which" ) String which ) throws IOException {
    if ( !allowed( "export a Keycloak theme" ) ) {
      return forbidden();
    }
    if ( which != null && !"published".equals( which ) && !"draft".equals( which ) ) {
      return message( 400, "which is published or draft" );
    }
    boolean draft = "draft".equals( which );
    Optional<BrandPack> pack = service().exportPack( which, null );
    if ( pack.isEmpty() ) {
      return message( 404, "There is no draft" );
    }
    String id = pack.get().brand().path( "id" ).asText( "helix" ).replaceAll( "[^a-z0-9-]", "" );
    id = id.isEmpty() ? "helix" : id;
    BrandService.Snapshot pub = service().published();
    String suffix = draft ? "draft" : "r" + pub.revision();
    String label = "Helix brand " + id + ( draft ? " draft" : " revision " + pub.revision() + " ("
      + pub.hash().substring( 0, Math.min( 8, pub.hash().length() ) ) + ")" );
    byte[] jar = BrandKeycloakTheme.build( pack.get(), service().tokenMap(), label );
    return noStore( Response.ok( jar, "application/java-archive" )
      .header( "Content-Disposition", "attachment; filename=\"helix-brand-keycloak-theme-" + id + "-" + suffix
        + ".jar\"" )
      .header( "X-Content-Type-Options", "nosniff" ) );
  }

  @POST
  @Path( "/import" )
  @Consumes( MediaType.MULTIPART_FORM_DATA )
  @Produces( MediaType.APPLICATION_JSON )
  public Response importPack( @FormDataParam( "file" ) InputStream file, @QueryParam( "dryRun" ) boolean dryRun )
    throws IOException {
    if ( !allowed( "import" ) ) {
      return forbidden();
    }
    if ( file == null ) {
      return invalid( 422, problem( "zip", "SCHEMA", "No file: send brand-pack.zip as the form field \"file\"" ) );
    }
    try {
      BrandService.ImportResult r = service().importZip( file, caller().user(), dryRun );
      if ( r.applied() ) {
        audit( "import", service().published().revision(), "into the draft (not published)" );
      }
      Map<String, Object> out = new LinkedHashMap<>();
      out.put( "applied", r.applied() );
      out.put( "validation", r.validation().toMap() );
      out.put( "changes", r.changes() );
      return noStore( Response.ok( json( out ), MediaType.APPLICATION_JSON ) );
    } catch ( BrandService.InvalidException e ) {
      return invalid( sizeRule( e.result, "ZIP_SIZE" ) ? 413 : 422, e.result );
    }
  }

  // ------------------------------------------------------------------ helpers

  /** The Draft object of the contract: draft flag, brand.json, file URLs, worked-out tokens and validation. */
  Map<String, Object> draftView( BrandService.DraftView d ) {
    Map<String, Object> m = new LinkedHashMap<>();
    m.put( "draft", d.draft() );
    m.put( "brand", d.pack().brand() );
    Map<String, String> files = new LinkedHashMap<>();
    String base = caller().contextPath() + "/api/helix/brand/draft/files/";
    for ( String p : d.pack().files().keySet() ) {
      files.put( p, base + p );
    }
    m.put( "files", files );
    Map<String, Object> tokens = new LinkedHashMap<>();
    try {
      BrandTokens t = BrandTokens.of( d.pack().brand(), service().tokenMap() );
      tokens.put( "light", t.derive( "light" ) );
      tokens.put( "dark", t.derive( "dark" ) );
    } catch ( RuntimeException e ) {
      // a draft whose colours don't parse yet: no tokens, the validation says why
      tokens.put( "light", Map.of() );
      tokens.put( "dark", Map.of() );
    }
    m.put( "tokens", tokens );
    m.put( "validation", d.validation().toMap() );
    m.put( "savedBy", d.meta().path( "savedBy" ).asText( null ) );
    m.put( "savedAt", d.meta().path( "savedAt" ).asText( null ) );
    m.put( "baseRevision", d.meta().path( "baseRevision" ).asInt( 0 ) );
    return m;
  }

  private boolean allowed( String what ) {
    boolean ok;
    try {
      ok = caller().canManageBranding();
    } catch ( RuntimeException e ) {
      log.warn( "Brand: the permission check failed; refusing", e );
      ok = false;
    }
    if ( !ok ) {
      log.debug( "Brand: {} was refused (403): no Manage Branding", what );
    }
    return ok;
  }

  private void audit( String action, int revision, String detail ) {
    String user = caller().user();
    // the audit log line for every brand change (who, what, which revision)
    LoggerFactory.getLogger( "helix.audit.brand" ).info( "brand {} by {}: revision {}{}", action, user, revision,
      detail == null ? "" : " (" + detail + ")" );
    AuditTrail.record( AuditEvent.of( "branding" ).outcome( AuditEvent.Outcome.OK ).actor( user )
      .target( "brand " + service().tenant() ).detail( "brand-" + action + ": revision " + revision
        + ( detail == null ? "" : " (" + detail + ")" ) ) );
  }

  static boolean sizeRule( BrandValidator.Result r, String rule ) {
    return !r.errors().isEmpty() && rule.equals( r.errors().get( 0 ).rule() );
  }

  static boolean matches( String ifNoneMatch, String tag ) {
    if ( ifNoneMatch == null ) {
      return false;
    }
    for ( String t : ifNoneMatch.split( "," ) ) {
      String v = t.trim();
      if ( v.startsWith( "W/" ) ) {
        v = v.substring( 2 );
      }
      if ( v.equals( "\"" + tag + "\"" ) || v.equals( "*" ) ) {
        return true;
      }
    }
    return false;
  }

  static String mediaType( String type ) {
    switch ( type ) {
      case "png":
        return "image/png";
      case "jpg":
        return "image/jpeg";
      case "woff2":
        return "font/woff2";
      case "ico":
        return "image/x-icon";
      case "svg":
        return "image/svg+xml";
      default:
        return MediaType.APPLICATION_OCTET_STREAM;
    }
  }

  /** The bytes, or null when there are more than {@code max}. */
  static byte[] readAtMost( InputStream in, int max ) throws IOException {
    if ( in == null ) {
      return new byte[ 0 ];
    }
    byte[] b = in.readNBytes( max + 1 );
    return b.length > max ? null : b;
  }

  /** An optional small JSON body: an empty object when there is none, null when it isn't a JSON object. */
  static JsonNode readBody( InputStream in ) throws IOException {
    byte[] b = readAtMost( in, 4096 );
    if ( b == null ) {
      return null;
    }
    if ( new String( b, java.nio.charset.StandardCharsets.UTF_8 ).isBlank() ) {
      return JSON.createObjectNode();
    }
    try {
      JsonNode n = JSON.readTree( b );
      return n != null && n.isObject() ? n : null;
    } catch ( IOException e ) {
      return null;
    }
  }

  static Integer optionalInt( JsonNode req, String field ) {
    JsonNode v = req.path( field );
    return v.isIntegralNumber() ? Integer.valueOf( v.asInt() ) : null;
  }

  private static BrandValidator.Result problem( String field, String rule, String message ) {
    return new BrandValidator.Result( List.of( BrandProblem.of( field, rule, message ) ), List.of() );
  }

  private static Response invalid( int status, BrandValidator.Result r ) {
    return noStore( Response.status( status ).entity( json( r.toMap() ) ).type( MediaType.APPLICATION_JSON ) );
  }

  private static Response message( int status, String message ) {
    Map<String, Object> m = new LinkedHashMap<>();
    m.put( "message", message );
    return noStore( Response.status( status ).entity( json( m ) ).type( MediaType.APPLICATION_JSON ) );
  }

  private static Response forbidden() {
    return noStore( Response.status( Response.Status.FORBIDDEN ) );
  }

  static Response noStore( Response.ResponseBuilder b ) {
    CacheControl cc = new CacheControl();
    cc.setNoStore( true );
    cc.setPrivate( true );
    return b.cacheControl( cc ).build();
  }

  static String json( Object o ) {
    try {
      return JSON.writeValueAsString( o );
    } catch ( JsonProcessingException e ) {
      throw new IllegalStateException( e );
    }
  }

  /** The platform: the session's user, Manage Branding from the authorization policy, the request's path and language. */
  static final class PlatformCaller implements Caller {
    private final HttpServletRequest request;

    PlatformCaller( HttpServletRequest request ) {
      this.request = request;
    }

    @Override
    public boolean canManageBranding() {
      IAuthorizationPolicy policy = PentahoSystem.get( IAuthorizationPolicy.class );
      return policy != null && policy.isAllowed( MANAGE_BRANDING );
    }

    @Override
    public String user() {
      return PentahoSessionHolder.getSession() == null ? null : PentahoSessionHolder.getSession().getName();
    }

    @Override
    public String contextPath() {
      return request == null ? "/pentaho" : request.getContextPath();
    }

    @Override
    public List<String> roles() {
      org.springframework.security.core.Authentication auth =
        org.springframework.security.core.context.SecurityContextHolder.getContext().getAuthentication();
      if ( auth == null || auth.getAuthorities() == null ) {
        return List.of();
      }
      java.util.Set<String> roles = new java.util.TreeSet<>();
      for ( org.springframework.security.core.GrantedAuthority a : auth.getAuthorities() ) {
        if ( a != null && a.getAuthority() != null ) {
          roles.add( a.getAuthority() );
        }
      }
      return List.copyOf( roles );
    }

    @Override
    public String language() {
      if ( request == null || request.getHeader( "Accept-Language" ) == null ) {
        return null;
      }
      Locale l = request.getLocale();
      return l == null || l.getLanguage().isEmpty() ? null : l.toLanguageTag();
    }
  }
}
