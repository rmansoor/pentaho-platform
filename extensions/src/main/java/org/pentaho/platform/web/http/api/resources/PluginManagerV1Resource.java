/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package org.pentaho.platform.web.http.api.resources;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.codehaus.enunciate.Facet;
import org.glassfish.jersey.media.multipart.FormDataContentDisposition;
import org.glassfish.jersey.media.multipart.FormDataParam;
import org.pentaho.helix.plugins.PackageRefusedException;
import org.pentaho.helix.plugins.Refusal;
import org.pentaho.helix.plugins.pkg.Limits;
import org.pentaho.platform.api.engine.IAuthorizationPolicy;
import org.pentaho.platform.api.engine.IPluginManager;
import org.pentaho.platform.api.repository2.unified.IUnifiedRepository;
import org.pentaho.platform.engine.core.system.PentahoSessionHolder;
import org.pentaho.database.model.IDatabaseConnection;
import org.pentaho.platform.api.repository.datasource.DatasourceMgmtServiceException;
import org.pentaho.platform.api.repository.datasource.IDatasourceMgmtService;
import org.pentaho.platform.engine.core.system.PentahoSystem;
import com.crosswalkdata.platform.connectors.ConnectorUse;
import org.pentaho.helix.plugins.stage.Stager;
import com.crosswalkdata.platform.pluginmgr.manager.InstalledPlugin;
import com.crosswalkdata.platform.pluginmgr.manager.LiveConnectorInstall;
import com.crosswalkdata.platform.pluginmgr.manager.PluginAudit;
import com.crosswalkdata.platform.pluginmgr.manager.PluginToggles;
import com.crosswalkdata.platform.pluginmgr.manager.LegacyDashboardFiles;
import com.crosswalkdata.platform.pluginmgr.manager.PluginInventory;
import com.crosswalkdata.platform.pluginmgr.manager.FailedChanges;
import com.crosswalkdata.platform.pluginmgr.manager.LoadedPlugins;
import com.crosswalkdata.platform.pluginmgr.manager.PluginLoadReport;
import com.crosswalkdata.platform.pluginmgr.manager.PluginManagerConfig;
import com.crosswalkdata.platform.pluginmgr.manager.PluginManagerFolders;
import com.crosswalkdata.platform.pluginmgr.manager.PluginManagerTokens;
import com.crosswalkdata.platform.pluginmgr.manager.PluginParts;
import com.crosswalkdata.platform.pluginmgr.manager.PortalCatalog;
import com.crosswalkdata.platform.security.ScopedSignIn;
import com.crosswalkdata.platform.security.tokens.AccessToken;
import com.crosswalkdata.platform.security.tokens.AccessTokenStore;
import com.crosswalkdata.platform.pluginmgr.manager.PluginStager;
import com.crosswalkdata.platform.pluginmgr.manager.SignInSafety;
import org.pentaho.helix.plugins.pkg.PluginPackage;
import org.pentaho.platform.security.policy.rolebased.actions.ManagePluginsAction;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.core.CacheControl;
import jakarta.ws.rs.core.Context;
import jakarta.ws.rs.DELETE;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.QueryParam;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.time.Clock;
import java.time.Duration;
import com.crosswalkdata.helix.license.HelixLicenses;
import java.util.ArrayList;
import java.util.UUID;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

import static jakarta.ws.rs.core.MediaType.APPLICATION_JSON;

/**
 * The Plugin Manager API, version 1 (CWBA-555): /api/plugin-manager/v1. The older /api/plugin-manager endpoints
 * (overlays, perspectives, ids, settings; {@link PluginManagerResource}) are separate and unchanged. Only
 * users with the Manage Plugins permission (CWBA-561; administrators have it) may use it. OpenAPI:
 * docs/api/plugin-manager-v1.openapi.yaml.
 */
@Path( "/plugin-manager/v1" )
public class PluginManagerV1Resource {

  private static final Logger log = LoggerFactory.getLogger( PluginManagerV1Resource.class );
  private static final ObjectMapper JSON = new ObjectMapper();

  /** The ticket from {@code POST /sign-in-check} for a change to a plugin that takes part in signing in (CWBA-562). */
  public static final String SIGN_IN_CHECK_HEADER = "X-Helix-Sign-In-Check";

  @Context
  protected HttpServletRequest request;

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
      // CWBA-1127: a samples package says so, for the Plugins page's Samples item
      com.fasterxml.jackson.databind.node.ArrayNode listed = JSON.valueToTree( plugins );
      for ( com.fasterxml.jackson.databind.JsonNode n : listed ) {
        ( (com.fasterxml.jackson.databind.node.ObjectNode) n ).put( "samples",
          samplesPackage( inventory.system(), n.path( "id" ).asText( "" ) ) );
      }
      body.put( "plugins", listed );
      body.put( "pending", inventory.pendingChanges() );
      // staged changes that could not be applied at a start, until dismissed (CWBA-839)
      body.put( "failedChanges", inventory.failedChanges() );
      // packages refused since an administrator last cleared the list, with why (CWBA-1223)
      body.put( "refusals", inventory.refusals() );
      inventory.wanted().ifPresent( w -> body.put( "wanted", w ) );
      return Response.ok( JSON.writeValueAsString( body ), APPLICATION_JSON ).build();
    } catch ( IOException e ) {
      log.error( "Plugin Manager: the installed plugins can't be listed", e );
      return Response.serverError().build();
    }
  }

  /**
   * One license answer per installed plugin that names a license in its manifest (CWBA-576), the same answer the
   * plugins get from {@code helixLicenses}: {@code {"licenses": [{"pluginId", "name", "licenseId", "state", "usable",
   * "endsAt", "reason", "reasonCode"}]}}. For every signed-in user, because the console's menus need it; {@code reason}, which can
   * name the license file's place on the server, only for those who may manage plugins, as the rest of
   * {@code /plugin-manager/v1} (others get no {@code reason} at all). Plugins that need no license, and built-in ones,
   * aren't listed.
   */
  @GET
  @Path( "/licenses" )
  @Produces( APPLICATION_JSON )
  @Facet( name = "Unsupported" )
  public Response licenses() {
    Function<String, Map<String, Object>> answers = licenseAnswers();
    if ( answers == null ) {
      return Response.status( Response.Status.SERVICE_UNAVAILABLE ).build();
    }
    boolean admin = allowed();
    try {
      List<Map<String, Object>> out = new ArrayList<>();
      for ( InstalledPlugin p : installedPlugins() ) {
        if ( p.builtIn() || p.license() == null || HelixLicenses.NONE.equals( p.license() ) ) {
          continue;
        }
        Map<String, Object> row = new LinkedHashMap<>();
        row.put( "pluginId", p.id() );
        row.put( "name", p.name() );
        // CWBA-1278: the sentence names the plugin, in the caller's language
        row.putAll( answers instanceof HelixLicenses h
          ? h.answer( p.license(), p.name(), org.pentaho.platform.util.messages.LocaleHelper.getLocale() )
          : answers.apply( p.license() ) );
        if ( !admin ) {
          row.remove( "reason" );
          row.remove( "reasonCode" );
        }
        out.add( row );
      }
      CacheControl noStore = new CacheControl();
      noStore.setNoStore( true );
      return Response.ok( JSON.writeValueAsString( Map.of( "licenses", out ) ), APPLICATION_JSON ).cacheControl( noStore )
        .build();
    } catch ( IOException e ) {
      log.error( "Plugin Manager: the plugins' licenses can't be listed", e );
      return Response.serverError().build();
    }
  }

  /** The installed plugins, for {@link #licenses()}; protected for tests. */
  protected List<InstalledPlugin> installedPlugins() throws IOException {
    return inventory().list();
  }

  /** The server's license answers (CWBA-576); protected for tests. */
  protected Function<String, Map<String, Object>> licenseAnswers() {
    return HelixLicenses.get();
  }

  /**
   * The upgrade check for the Legacy dashboards (CWBA-774): the CDF and CDE dashboards, CDA queries and action sequences
   * that use CDF in the repository, with owner and last change, and whether the four Legacy dashboards packages are
   * installed. {@code format=csv} answers the list as CSV, for the command line (with a Plugin Manager token).
   */
  @GET
  @Path( "/legacy-dashboards" )
  @Produces( { APPLICATION_JSON, "text/csv" } )
  @Facet( name = "Unsupported" )
  public Response legacyDashboards( @QueryParam( "format" ) String format ) {
    if ( !allowed() ) {
      return Response.status( Response.Status.FORBIDDEN ).build();
    }
    try {
      LegacyDashboardFiles.Result r = LegacyDashboardFiles.find( legacySource(), registeredPlugins() );
      if ( "csv".equalsIgnoreCase( format ) ) {
        return Response.ok( LegacyDashboardFiles.csv( r ), "text/csv; charset=UTF-8" )
          .header( "Content-Disposition", "attachment; filename=\"legacy-dashboards.csv\"" ).build();
      }
      Map<String, Object> body = new LinkedHashMap<>();
      body.put( "installed", r.installed() );
      body.put( "packages", LegacyDashboardFiles.PACKAGES );
      body.put( "truncated", r.truncated() );
      List<Map<String, Object>> files = new java.util.ArrayList<>();
      for ( LegacyDashboardFiles.Found f : r.files() ) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put( "path", f.path() );
        m.put( "kind", f.kind() );
        m.put( "owner", f.owner() );
        m.put( "lastModified", f.lastModified() == null ? null : f.lastModified().toInstant().toString() );
        files.add( m );
      }
      body.put( "files", files );
      return Response.ok( JSON.writeValueAsString( body ), APPLICATION_JSON ).build();
    } catch ( IOException | RuntimeException e ) {
      log.error( "Plugin Manager: the legacy dashboards check failed", e );
      return Response.serverError().build();
    }
  }

  /**
   * Checks an uploaded .hpk the way install and upgrade do and says what would change (CWBA-563): install or upgrade,
   * from and to which version, what it requires, its data folders, and whether the sign-in rule applies. Stages
   * nothing; refusals answer 422 as for install.
   */
  @POST
  @Path( "/check" )
  @Consumes( MediaType.MULTIPART_FORM_DATA )
  @Produces( APPLICATION_JSON )
  @Facet( name = "Unsupported" )
  public Response check( @FormDataParam( "file" ) InputStream file,
                         @FormDataParam( "file" ) FormDataContentDisposition info ) {
    if ( !allowed() ) {
      return Response.status( Response.Status.FORBIDDEN ).build();
    }
    String fileName = info == null ? null : java.nio.file.Path.of( String.valueOf( info.getFileName() ) )
      .getFileName().toString();
    if ( file == null || fileName == null || fileName.isBlank() ) {
      return refuse( "check", null, fileName, List.of( new Refusal( Refusal.Reason.NOT_A_PACKAGE, "No .hpk file was sent" ) ) );
    }
    PluginManagerFolders folders = folders();
    java.nio.file.Path upload = null;
    try {
      Files.createDirectories( folders.uploads() );
      upload = folders.uploads().resolve( UUID.randomUUID() + ".hpk" );
      if ( !receive( file, upload, Limits.DEFAULT.packageBytes() ) ) {
        return refuse( "check", null, fileName, List.of( new Refusal( Refusal.Reason.TOO_LARGE,
          fileName + " is larger than the " + ( Limits.DEFAULT.packageBytes() >> 20 ) + " MB a package may be" ) ) );
      }
      PluginManagerConfig config = PluginManagerConfig.load( folders );
      PluginStager.Preview p = new PluginStager( folders, config.trusted(), config.allowUnsigned(),
        Clock.systemUTC() ).preview( upload, fileName );
      Map<String, Object> body = new LinkedHashMap<>();
      body.put( "id", p.id() );
      body.put( "name", p.name() );
      body.put( "version", p.version() );
      body.put( "action", p.action().json() );
      body.put( "from", p.from() );
      body.put( "sha256", p.sha256() );
      body.put( "signedBy", p.signedBy() );
      body.put( "requires", p.requires() );
      body.put( "data", p.data() );
      body.put( "signIn", p.signIn() || SignInSafety.appliesTo( folders.system(), p.id() ) );
      body.put( "warnings", p.warnings() );
      if ( p.action() == PluginStager.Action.INSTALL ) {
        // a new connector-only plugin is added at once on install (CWBA-633), so the question can say so (CWBA-840)
        body.put( "appliesNow", LiveConnectorInstall.wouldApplyNow( folders.system(), config, upload, fileName ).isEmpty() );
      }
      return Response.ok( JSON.writeValueAsString( body ), APPLICATION_JSON ).build();
    } catch ( PackageRefusedException e ) {
      return refuse( "check", upload, fileName, e.refusals() );
    } catch ( IOException e ) {
      log.error( "Plugin Manager: {} could not be checked", fileName, e );
      return Response.serverError().build();
    } finally {
      if ( upload != null ) {
        try {
          Files.deleteIfExists( upload );
        } catch ( IOException e ) {
          log.warn( "Plugin Manager: {} could not be deleted: {}", upload, e.getMessage() );
        }
      }
    }
  }

  /** Stages a new plugin from an uploaded .hpk for the next start of the server (CWBA-557). */
  @POST
  @Path( "/install" )
  @Consumes( MediaType.MULTIPART_FORM_DATA )
  @Produces( APPLICATION_JSON )
  @Facet( name = "Unsupported" )
  public Response install( @FormDataParam( "file" ) InputStream file,
                           @FormDataParam( "file" ) FormDataContentDisposition info ) {
    return stage( file, info, PluginStager.Action.INSTALL );
  }

  /** Stages a newer version of an installed plugin (CWBA-557). An older version is refused: that is roll back. */
  @POST
  @Path( "/upgrade" )
  @Consumes( MediaType.MULTIPART_FORM_DATA )
  @Produces( APPLICATION_JSON )
  @Facet( name = "Unsupported" )
  public Response upgrade( @FormDataParam( "file" ) InputStream file,
                           @FormDataParam( "file" ) FormDataContentDisposition info ) {
    return stage( file, info, PluginStager.Action.UPGRADE );
  }

  Response stage( InputStream file, FormDataContentDisposition info, PluginStager.Action action ) {
    if ( !allowed() ) {
      return Response.status( Response.Status.FORBIDDEN ).build();
    }
    String fileName = info == null ? null : java.nio.file.Path.of( String.valueOf( info.getFileName() ) )
      .getFileName().toString();
    if ( file == null || fileName == null || fileName.isBlank() ) {
      return refuse( action.json(), null, fileName,
        List.of( new Refusal( Refusal.Reason.NOT_A_PACKAGE, "No .hpk file was sent" ) ) );
    }
    PluginManagerFolders folders = folders();
    java.nio.file.Path upload = null;
    try {
      Files.createDirectories( folders.uploads() );
      upload = folders.uploads().resolve( UUID.randomUUID() + ".hpk" );
      if ( !receive( file, upload, Limits.DEFAULT.packageBytes() ) ) {
        return refuse( action.json(), null, fileName, List.of( new Refusal( Refusal.Reason.TOO_LARGE,
          fileName + " is larger than the " + ( Limits.DEFAULT.packageBytes() >> 20 ) + " MB a package may be" ) ) );
      }
      return stageFile( folders, upload, fileName, action, "upload:" + fileName );
    } catch ( IOException e ) {
      log.error( "Plugin Manager: {} could not be staged", fileName, e );
      return Response.serverError().build();
    } finally {
      if ( upload != null ) {
        try {
          Files.deleteIfExists( upload );
        } catch ( IOException e ) {
          log.warn( "Plugin Manager: {} could not be deleted: {}", upload, e.getMessage() );
        }
      }
    }
  }

  /**
   * Stages a package that is on this server's disk: uploaded, or downloaded from the portal's catalog (CWBA-588). The
   * same checks either way; the caller deletes the file.
   */
  Response stageFile( PluginManagerFolders folders, java.nio.file.Path upload, String fileName,
                      PluginStager.Action action, String source ) {
    try {
      if ( action == PluginStager.Action.UPGRADE ) {
        String signInPlugin = null;
        try ( PluginPackage pkg = PluginPackage.open( upload, fileName, Limits.DEFAULT ) ) {
          if ( SignInSafety.appliesTo( pkg.manifest() )
            || SignInSafety.appliesTo( folders.system(), pkg.manifest().id() ) ) {
            signInPlugin = pkg.manifest().id();
          }
        }
        Response blocked = signInRule( signInPlugin, "upgraded" );
        if ( blocked != null ) {
          return blocked;
        }
      }
      PluginManagerConfig config = PluginManagerConfig.load( folders );
      PluginStager.Staged staged = new PluginStager( folders, config.trusted(), config.allowUnsigned(),
        Clock.systemUTC() ).stage( upload, fileName, action, user(), source );
      PluginAudit.line( "stage-" + action.json(), staged.id(), staged.version(), user(), "sha256="
        + staged.sha256() + ( staged.signedBy() == null ? " unsigned" : " signedBy=" + staged.signedBy() ) );
      Map<String, Object> body = new LinkedHashMap<>();
      body.put( "id", staged.id() );
      body.put( "name", staged.name() );
      body.put( "version", staged.version() );
      body.put( "action", action.json() );
      body.put( "sha256", staged.sha256() );
      body.put( "signedBy", staged.signedBy() );
      body.put( "warnings", staged.warnings() );
      boolean restart = true;
      if ( action == PluginStager.Action.INSTALL ) {
        // a new plugin that only brings connectors is usable at once (CWBA-633)
        LiveConnectorInstall.Outcome live = LiveConnectorInstall.tryNow( folders.system(), config, staged.id(), user(),
          Clock.systemUTC() );
        if ( live.live() ) {
          restart = false;
          body.put( "appliedNow", true );
          body.put( "connectors", live.connectors() );
          if ( !live.problems().isEmpty() ) {
            body.put( "connectorProblems", live.problems() );
          }
        }
      }
      body.put( "restartNeeded", restart );
      return Response.ok( JSON.writeValueAsString( body ), APPLICATION_JSON ).build();
    } catch ( PackageRefusedException e ) {
      return refuse( action.json(), upload, fileName, e.refusals() );
    } catch ( IOException e ) {
      log.error( "Plugin Manager: {} could not be staged", fileName, e );
      return Response.serverError().build();
    }
  }

  // ---- the license portal's plugin catalog (CWBA-588)

  /** The portal's catalog for this server; replaced in tests. */
  protected PortalCatalog portalCatalog() {
    return new PortalCatalog( folders(), Clock.systemUTC() );
  }

  /**
   * A call to the portal that failed (CWBA-1233): when the portal refused it, the answer has Helix's own sentence and a
   * {@code code} the Plugins page translates; the portal's own API text is logged at INFO and never sent on,
   * except the reason for a 403 (CWBA-1434), sent as {@code portalText}.
   */
  private static Response portalError( int status, String what, IOException e ) {
    if ( e instanceof PortalCatalog.MirrorUnreadable m ) {
      // CWBA-1432: the catalog mirror, not the portal: say which, and whether it isn't allowed or can't be read
      log.warn( "Plugin Manager: {}: {}", what, m.getMessage() );
      boolean notAllowed = m.kind() == PortalCatalog.MirrorUnreadable.Kind.NOT_ALLOWED;
      try {
        Map<String, Object> body = new java.util.LinkedHashMap<>();
        body.put( "error", m.getMessage() );
        body.put( "code", notAllowed ? "MIRROR_NOT_ALLOWED" : "MIRROR_UNREACHABLE" );
        body.put( "mirror", m.mirror() );
        return Response.status( notAllowed ? 409 : 502 ).type( APPLICATION_JSON ).entity( JSON.writeValueAsString( body ) )
          .build();
      } catch ( IOException json ) {
        return Response.status( notAllowed ? 409 : 502 ).build();
      }
    }
    // a connection failure can come with no message: name the failure instead (CWBA-1432)
    String said = e.getMessage() == null || e.getMessage().isBlank() ? e.getClass().getSimpleName() : e.getMessage();
    java.util.Optional<com.crosswalkdata.platform.pluginmgr.PortalRefusal> refused =
      com.crosswalkdata.platform.pluginmgr.PortalRefusal.of( said );
    if ( refused.isEmpty() ) {
      log.warn( "Plugin Manager: {}: {}", what, said );
      return error( status, said );
    }
    com.crosswalkdata.platform.pluginmgr.PortalRefusal r = refused.get();
    log.info( "Plugin Manager: {}: the portal answered HTTP {} ({}); the portal said: {}", what, r.status(), r.code(),
      r.portalTextForLog() );
    try {
      Map<String, Object> body = new java.util.LinkedHashMap<>();
      body.put( "error", r.message() );
      body.put( "code", r.code() );
      body.put( "portalStatus", r.status() );
      if ( r.portalTextToShow() != null ) {
        body.put( "portalText", r.portalTextToShow() );
      }
      return Response.status( status ).type( APPLICATION_JSON ).entity( JSON.writeValueAsString( body ) ).build();
    } catch ( IOException json ) {
      return Response.status( status ).build();
    }
  }

  private static Response error( int status, String message ) {
    try {
      return Response.status( status ).type( APPLICATION_JSON )
        .entity( JSON.writeValueAsString( Map.of( "error", message == null ? "HTTP " + status : message ) ) ).build();
    } catch ( IOException e ) {
      return Response.status( status ).build();
    }
  }

  /** Whether this server is linked to the license portal, to which, when and by whom. */
  @GET
  @Path( "/portal" )
  @Produces( APPLICATION_JSON )
  @Facet( name = "Unsupported" )
  public Response portal() {
    if ( !allowed() ) {
      return Response.status( Response.Status.FORBIDDEN ).build();
    }
    try {
      return Response.ok( JSON.writeValueAsString( portalCatalog().status() ), APPLICATION_JSON ).build();
    } catch ( IOException e ) {
      log.error( "Plugin Manager: the portal link can't be read", e );
      return portalError( 500, "the portal link can't be read", e );
    }
  }

  /**
   * Links this server to the license portal: {@code {"portal": "https://...", "token": "pdil_..."}}, a server link
   * token from the portal's API tokens page. People only: a script token can't change where packages come from.
   */
  @POST
  @Path( "/portal" )
  @Consumes( APPLICATION_JSON )
  @Produces( APPLICATION_JSON )
  @Facet( name = "Unsupported" )
  public Response linkPortal( String body ) {
    if ( !allowed() || scriptCaller() ) {
      return Response.status( Response.Status.FORBIDDEN ).build();
    }
    try {
      com.fasterxml.jackson.databind.JsonNode n = JSON.readTree( body == null ? "{}" : body );
      PortalCatalog catalog = portalCatalog();
      org.pentaho.helix.plugins.catalog.CatalogFiles.Link link = catalog.link( n.path( "portal" ).asText( "" ),
        n.path( "token" ).asText( "" ), user() );
      PluginAudit.line( "portal-link", "portal", null, user(), link.portal().toString() );
      return Response.ok( JSON.writeValueAsString( catalog.status() ), APPLICATION_JSON ).build();
    } catch ( IOException e ) {
      // a wrong address or token: the message says which, and never repeats the token
      return portalError( 400, "the server could not be linked to the portal", e );
    }
  }

  /** Forgets the link (revoke the token in the portal too). People only. */
  @DELETE
  @Path( "/portal" )
  @Facet( name = "Unsupported" )
  public Response unlinkPortal() {
    if ( !allowed() || scriptCaller() ) {
      return Response.status( Response.Status.FORBIDDEN ).build();
    }
    try {
      if ( !portalCatalog().unlink() ) {
        return Response.status( Response.Status.NOT_FOUND ).build();
      }
      PluginAudit.line( "portal-unlink", "portal", null, user(), "" );
      return Response.noContent().build();
    } catch ( IOException e ) {
      log.error( "Plugin Manager: the portal link can't be removed", e );
      return Response.serverError().build();
    }
  }

  /**
   * What the portal's catalog offers this server: plugins and updates it can run, newer versions it can't and why,
   * and installed versions the catalog marks withdrawn. 409 when the server isn't linked, 422 when the catalog's
   * signature fails, 502 when the portal can't be reached or refuses.
   */
  @GET
  @Path( "/available" )
  @Produces( APPLICATION_JSON )
  @Facet( name = "Unsupported" )
  public Response available( @QueryParam( "beta" ) boolean beta ) {
    if ( !allowed() ) {
      return Response.status( Response.Status.FORBIDDEN ).build();
    }
    try {
      return Response.ok( JSON.writeValueAsString( portalCatalog().available( beta ) ), APPLICATION_JSON ).build();
    } catch ( PortalCatalog.NotLinked e ) {
      return error( 409, e.getMessage() );
    } catch ( PackageRefusedException e ) {
      return refusedResponse( e.refusals() );
    } catch ( IOException e ) {
      return portalError( 502, "the portal's catalog can't be read", e );
    }
  }

  /**
   * Installs or upgrades a plugin from the portal's catalog: {@code {"id": "...", "version": "1.2.0" (optional),
   * "beta": false}}. The package must have the catalog's SHA-256; then it is staged exactly like an uploaded file.
   */
  @POST
  @Path( "/install-from-portal" )
  @Consumes( APPLICATION_JSON )
  @Produces( APPLICATION_JSON )
  @Facet( name = "Unsupported" )
  public Response installFromPortal( String body ) {
    if ( !allowed() ) {
      return Response.status( Response.Status.FORBIDDEN ).build();
    }
    PluginManagerFolders folders = folders();
    java.nio.file.Path file = null;
    String id = null;
    try {
      com.fasterxml.jackson.databind.JsonNode n = JSON.readTree( body == null ? "{}" : body );
      id = n.path( "id" ).asText( "" );
      if ( !PLUGIN_ID.matcher( id ).matches() ) {
        return refusedResponse( List.of( new Refusal( Refusal.Reason.NOT_A_PACKAGE, "Name the plugin to install" ) ) );
      }
      String version = n.path( "version" ).asText( null );
      if ( version != null && !org.pentaho.helix.plugins.version.Version.isSemver( version ) ) {
        return refusedResponse( List.of( new Refusal( Refusal.Reason.NOT_A_PACKAGE, version + " isn't a version" ) ) );
      }
      Files.createDirectories( folders.uploads() );
      PortalCatalog.Downloaded d = portalCatalog().download( id, version, n.path( "beta" ).asBoolean( false ),
        folders.uploads() );
      file = d.file();
      PluginStager.Action action = PluginParts.installed( folders.system(), id ).isPresent()
        ? PluginStager.Action.UPGRADE : PluginStager.Action.INSTALL;
      return stageFile( folders, file, d.fileName(), action, d.source() );
    } catch ( PortalCatalog.NotLinked e ) {
      return error( 409, e.getMessage() );
    } catch ( PackageRefusedException e ) {
      return refuse( "portal-install", file, id, e.refusals() );
    } catch ( IOException e ) {
      return portalError( 502, id + " could not be downloaded from the portal or its mirror", e );
    } finally {
      if ( file != null ) {
        try {
          Files.deleteIfExists( file );
        } catch ( IOException e ) {
          log.warn( "Plugin Manager: {} could not be deleted: {}", file, e.getMessage() );
        }
      }
    }
  }

  /** Plugin ids, as in helix-plugin.json; anything else in the address is refused before it touches a path. */
  private static final java.util.regex.Pattern PLUGIN_ID = java.util.regex.Pattern.compile( "^[a-z][a-z0-9-]{1,63}$" );

  /**
   * Stages putting the kept previous version of a plugin back at the next start (CWBA-559). Works after a failed
   * upgrade and after a working one; the version put back keeps its own settings.
   */
  @POST
  @Path( "/plugins/{id}/rollback" )
  @Produces( APPLICATION_JSON )
  @Facet( name = "Unsupported" )
  public Response rollback( @PathParam( "id" ) String id ) {
    if ( !allowed() ) {
      return Response.status( Response.Status.FORBIDDEN ).build();
    }
    if ( id == null || !PLUGIN_ID.matcher( id ).matches() ) {
      return Response.status( Response.Status.NOT_FOUND ).build();
    }
    Response blocked = SignInSafety.appliesTo( folders().system(), id ) ? signInRule( id, "rolled back" ) : null;
    if ( blocked != null ) {
      return blocked;
    }
    try {
      // every part with a kept previous version: system/ and the server's Kettle plugins (CWBA-589)
      Stager.Staged staged = PluginParts.stageRollback( folders().system(), id, user(), Clock.systemUTC() );
      PluginAudit.line( "stage-rollback", id, staged.version(), user(), null );
      Map<String, Object> body = new LinkedHashMap<>();
      body.put( "id", id );
      body.put( "version", staged.version() );
      body.put( "action", "rollback" );
      body.put( "restartNeeded", true );
      return Response.ok( JSON.writeValueAsString( body ), APPLICATION_JSON ).build();
    } catch ( PackageRefusedException e ) {
      return refusedResponse( e.refusals() );
    } catch ( IOException e ) {
      log.error( "Plugin Manager: the roll back of {} could not be staged", id, e );
      return Response.serverError().build();
    }
  }

  // ------------------------------------------------------------------------------------------------ CWBA-1127

  /**
   * A samples package's state: the groups imported or waiting for an engine (by content type), the datasets' wait,
   * the pieces kept and why, the missing ones (what Restore samples brings back), the last change, and a pending
   * Restore samples request. Piece names only: no file content, no connection details, no password. 404 when the id
   * isn't an installed, enabled samples package.
   */
  @GET
  @Path( "/plugins/{id}/samples" )
  @Produces( APPLICATION_JSON )
  @Facet( name = "Unsupported" )
  public Response samples( @PathParam( "id" ) String id ) {
    if ( !allowed() ) {
      return Response.status( Response.Status.FORBIDDEN ).build();   // before any lookup
    }
    return samplesCall( id, "read", env -> com.crosswalkdata.helix.samples.SampleState.describe( env, id ) );
  }

  /**
   * Restore samples (CWBA-1127): at the next start, the package's missing pieces come back as the package has them;
   * edited ones are never touched. A stopped package is tried again. 409 when nothing was imported yet.
   */
  @POST
  @Path( "/plugins/{id}/samples/restore" )
  @Produces( APPLICATION_JSON )
  @Facet( name = "Unsupported" )
  public Response restoreSamples( @PathParam( "id" ) String id ) {
    if ( !allowed() ) {
      return Response.status( Response.Status.FORBIDDEN ).build();
    }
    String user = user();
    return samplesCall( id, "restore", env -> {
      com.fasterxml.jackson.databind.node.ObjectNode state =
        com.crosswalkdata.helix.samples.SampleState.requestRestore( env, id, user );
      PluginAudit.line( "restore-samples", id, state.path( "version" ).asText( null ), user, "from the next start" );
      return state;
    } );
  }

  /**
   * Clears a samples package's record (CWBA-1193), for one Restore samples can't work on (it can't be read) and the rare
   * start over: the next start imports the package from nothing. Needs Administer Security as well as Manage Plugins;
   * refused before anything is looked up. 404 when the id isn't an installed, enabled samples package; 409 when there
   * is no record or the package is being removed.
   */
  @DELETE
  @Path( "/plugins/{id}/samples/record" )
  @Produces( APPLICATION_JSON )
  @Facet( name = "Unsupported" )
  public Response clearSamplesRecord( @PathParam( "id" ) String id ) {
    if ( !allowed() || !administrator() ) {
      return Response.status( Response.Status.FORBIDDEN ).build();
    }
    String user = user();
    return samplesCall( id, "clear the record", env -> {
      com.fasterxml.jackson.databind.node.ObjectNode state =
        com.crosswalkdata.helix.samples.SampleState.clearRecord( env, id, user );
      PluginAudit.line( "clear-samples-record", id, state.path( "version" ).asText( null ), user, "from the next start" );
      return state;
    } );
  }

  /** Cancels a Restore samples request the next start hasn't used yet (CWBA-1127). */
  @DELETE
  @Path( "/plugins/{id}/samples/restore" )
  @Produces( APPLICATION_JSON )
  @Facet( name = "Unsupported" )
  public Response cancelRestoreSamples( @PathParam( "id" ) String id ) {
    if ( !allowed() ) {
      return Response.status( Response.Status.FORBIDDEN ).build();
    }
    String user = user();
    return samplesCall( id, "cancel the restore", env -> {
      com.fasterxml.jackson.databind.node.ObjectNode state =
        com.crosswalkdata.helix.samples.SampleState.cancelRestore( env, id );
      PluginAudit.line( "cancel-restore-samples", id, state.path( "version" ).asText( null ), user, null );
      return state;
    } );
  }

  /** One samples call, as the system (the records are the system's), as JSON with no caching. */
  @FunctionalInterface
  protected interface SamplesWork {
    com.fasterxml.jackson.databind.node.ObjectNode run( com.crosswalkdata.helix.samples.SamplePackages.Environment env )
      throws Exception;
  }

  private Response samplesCall( String id, String what, SamplesWork work ) {
    if ( id == null || !PLUGIN_ID.matcher( id ).matches() ) {
      return Response.status( Response.Status.NOT_FOUND ).build();
    }
    try {
      boolean canClear = administrator();                  // the caller's, not the system's
      com.fasterxml.jackson.databind.node.ObjectNode out = asSystem( () -> work.run( samplesEnvironment() ) );
      out.put( "canClear", canClear );
      CacheControl none = new CacheControl();
      none.setNoStore( true );
      return Response.ok( JSON.writeValueAsString( out ), APPLICATION_JSON ).cacheControl( none ).build();
    } catch ( com.crosswalkdata.helix.samples.SampleState.NotFound e ) {
      return Response.status( Response.Status.NOT_FOUND ).build();
    } catch ( com.crosswalkdata.helix.samples.SampleState.NothingToRestore e ) {
      return refusedResponse( Response.Status.CONFLICT, "NOTHING_IMPORTED", e.getMessage() );
    } catch ( com.crosswalkdata.helix.samples.SampleState.NothingToClear e ) {
      return refusedResponse( Response.Status.CONFLICT, "NOTHING_TO_CLEAR", e.getMessage() );
    } catch ( Exception e ) {
      log.error( "Plugin Manager: samples of {}: can't {}: {}", id, what, e.toString() );
      return Response.serverError().build();
    }
  }

  /** {@code {"refusals": [{"reason", "message"}]}}, as the other refusals. */
  private static Response refusedResponse( Response.Status status, String reason, String message ) {
    try {
      return Response.status( status ).type( APPLICATION_JSON ).entity( JSON.writeValueAsString(
        Map.of( "refusals", List.of( Map.of( "reason", reason, "message", message ) ) ) ) ).build();
    } catch ( IOException e ) {
      return Response.status( status ).build();
    }
  }

  /** True when the plugin is a samples package: it has {@code samples/samples.json}. */
  protected static boolean samplesPackage( java.nio.file.Path system, String id ) {
    if ( id == null || !PLUGIN_ID.matcher( id ).matches() ) {
      return false;
    }
    java.nio.file.Path f = system.resolve( id ).resolve( "samples" ).resolve( "samples.json" );
    return Files.isRegularFile( f, java.nio.file.LinkOption.NOFOLLOW_LINKS );
  }

  /** The samples importer's view of the server, for reading and writing a package's record. */
  protected com.crosswalkdata.helix.samples.SamplePackages.Environment samplesEnvironment() {
    return new com.crosswalkdata.helix.samples.PlatformSamplesEnvironment( folders().system(), null );
  }

  /** Runs as the system: the samples records are read and written only so. */
  protected <T> T asSystem( java.util.concurrent.Callable<T> work ) throws Exception {
    return org.pentaho.platform.engine.security.SecurityHelper.getInstance().runAsSystem( work );
  }

  /** Turns a plugin off from the next start; its files and data stay (CWBA-560). */
  @POST
  @Path( "/plugins/{id}/disable" )
  @Produces( APPLICATION_JSON )
  @Facet( name = "Unsupported" )
  public Response disable( @PathParam( "id" ) String id ) {
    return toggle( id, false );
  }

  /** Turns a turned-off plugin on again from the next start (CWBA-560). */
  @POST
  @Path( "/plugins/{id}/enable" )
  @Produces( APPLICATION_JSON )
  @Facet( name = "Unsupported" )
  public Response enable( @PathParam( "id" ) String id ) {
    return toggle( id, true );
  }

  private Response toggle( String id, boolean enabled ) {
    if ( !allowed() ) {
      return Response.status( Response.Status.FORBIDDEN ).build();
    }
    if ( id == null || !PLUGIN_ID.matcher( id ).matches() ) {
      return Response.status( Response.Status.NOT_FOUND ).build();
    }
    if ( !enabled && SignInSafety.appliesTo( folders().system(), id )
      && !java.nio.file.Files.exists( folders().system().resolve( id ).resolve( PluginToggles.MARKER ) ) ) {
      Response blocked = signInRule( id, "turned off" );
      if ( blocked != null ) {
        return blocked;
      }
    }
    try {
      boolean changed = PluginToggles.set( folders().system(), id, enabled, user(), Clock.systemUTC() );
      if ( changed ) {
        PluginAudit.line( enabled ? "enable" : "disable", id, null, user(), "from the next start" );
      }
      Map<String, Object> body = new LinkedHashMap<>();
      body.put( "id", id );
      body.put( "action", enabled ? "enable" : "disable" );
      body.put( "changed", changed );
      body.put( "restartNeeded", PluginToggles.changedSinceStart( id ) );
      return Response.ok( JSON.writeValueAsString( body ), APPLICATION_JSON ).build();
    } catch ( java.nio.file.NoSuchFileException e ) {
      return Response.status( Response.Status.NOT_FOUND ).build();
    } catch ( IOException e ) {
      log.error( "Plugin Manager: {} could not be turned {}", id, enabled ? "on" : "off", e );
      return Response.serverError().build();
    }
  }

  /**
   * Takes a plugin out at the next start (CWBA-560). Its folder is kept as the previous version, so it can be rolled
   * back, and the data folders its manifest names stay unless {@code removeData} is true and {@code confirm} repeats
   * the plugin id. Refused while another installed plugin needs it. Body: {@code {"removeData":false,"confirm":""}}.
   */
  @POST
  @Path( "/plugins/{id}/remove" )
  @Consumes( APPLICATION_JSON )
  @Produces( APPLICATION_JSON )
  @Facet( name = "Unsupported" )
  public Response remove( @PathParam( "id" ) String id, String body ) {
    if ( !allowed() ) {
      return Response.status( Response.Status.FORBIDDEN ).build();
    }
    if ( id == null || !PLUGIN_ID.matcher( id ).matches() ) {
      return Response.status( Response.Status.NOT_FOUND ).build();
    }
    boolean removeData;
    try {
      com.fasterxml.jackson.databind.JsonNode req = body == null || body.isBlank()
        ? JSON.createObjectNode() : JSON.readTree( body );
      removeData = req.path( "removeData" ).asBoolean( false );
      if ( removeData && !id.equals( req.path( "confirm" ).asText( "" ) ) ) {
        return refused( "CONFIRM", "To remove the data of " + id + " too, type the plugin id to confirm" );
      }
    } catch ( IOException e ) {
      return Response.status( Response.Status.BAD_REQUEST ).build();
    }
    Response blocked = SignInSafety.appliesTo( folders().system(), id ) ? signInRule( id, "removed" ) : null;
    if ( blocked != null ) {
      return blocked;
    }
    Response inUse = connectorsInUse( id );
    if ( inUse != null ) {
      return inUse;
    }
    try {
      // every part: system/ and the server's Kettle plugins (CWBA-589)
      Stager.Staged staged = PluginParts.stageRemove( folders().system(), id, removeData, user(), Clock.systemUTC() );
      PluginAudit.line( removeData ? "stage-remove-with-data" : "stage-remove", id, staged.version(), user(), null );
      Map<String, Object> out = new LinkedHashMap<>();
      out.put( "id", id );
      out.put( "version", staged.version() );
      out.put( "action", "remove" );
      out.put( "removeData", removeData );
      out.put( "restartNeeded", true );
      return Response.ok( JSON.writeValueAsString( out ), APPLICATION_JSON ).build();
    } catch ( PackageRefusedException e ) {
      return refusedResponse( e.refusals() );
    } catch ( IOException e ) {
      log.error( "Plugin Manager: the removal of {} could not be staged", id, e );
      return Response.serverError().build();
    }
  }

  /** Cancels the change waiting for the next start (install, upgrade, roll back or remove). 404 when none waits. */
  @DELETE
  @Path( "/pending/{id}" )
  @Produces( APPLICATION_JSON )
  @Facet( name = "Unsupported" )
  public Response cancel( @PathParam( "id" ) String id ) {
    if ( !allowed() ) {
      return Response.status( Response.Status.FORBIDDEN ).build();
    }
    if ( id == null || !PLUGIN_ID.matcher( id ).matches() ) {
      return Response.status( Response.Status.NOT_FOUND ).build();
    }
    try {
      if ( !PluginParts.cancel( folders().system(), id, user(), Clock.systemUTC() ) ) {
        return Response.status( Response.Status.NOT_FOUND ).build();
      }
      PluginAudit.line( "cancel", id, null, user(), null );
      return Response.noContent().build();
    } catch ( IOException e ) {
      log.error( "Plugin Manager: the waiting change of {} could not be cancelled", id, e );
      return Response.serverError().build();
    }
  }

  /**
   * Dismisses the failed change of a plugin (CWBA-839): the Plugins page stops listing it. 404 when none is listed.
   */
  @DELETE
  @Path( "/failed-changes/{id}" )
  @Produces( APPLICATION_JSON )
  @Facet( name = "Unsupported" )
  public Response dismissFailed( @PathParam( "id" ) String id ) {
    if ( !allowed() ) {
      return Response.status( Response.Status.FORBIDDEN ).build();
    }
    if ( id == null || !PLUGIN_ID.matcher( id ).matches() ) {
      return Response.status( Response.Status.NOT_FOUND ).build();
    }
    try {
      if ( !FailedChanges.dismiss( folders().system(), id, user(), Clock.systemUTC() ) ) {
        return Response.status( Response.Status.NOT_FOUND ).build();
      }
      PluginAudit.line( "dismiss-failed", id, null, user(), null );
      return Response.noContent().build();
    } catch ( IOException e ) {
      log.error( "Plugin Manager: the failed change of {} could not be dismissed", id, e );
      return Response.serverError().build();
    }
  }

  /** Clears the Plugins page's list of refused packages (CWBA-1223); the history keeps them. 404 when it is empty. */
  @DELETE
  @Path( "/refusals" )
  @Produces( APPLICATION_JSON )
  @Facet( name = "Unsupported" )
  public Response clearRefusals() {
    if ( !allowed() ) {
      return Response.status( Response.Status.FORBIDDEN ).build();
    }
    try {
      if ( !com.crosswalkdata.platform.pluginmgr.RefusalLog.clear( folders().state(), user(), Clock.systemUTC() ) ) {
        return Response.status( Response.Status.NOT_FOUND ).build();
      }
      PluginAudit.line( "clear-refusals", null, null, user(), null );
      return Response.noContent().build();
    } catch ( IOException e ) {
      log.error( "Plugin Manager: the list of refused packages could not be cleared", e );
      return Response.serverError().build();
    }
  }

  // ~ Tokens for scripts (CWBA-565) ================================================================================

  /**
   * The Plugin Manager's tokens for scripts, newest first: id, script account, name, created, expires, last used.
   * Never the secret. For people with Manage Plugins only, not for scripts.
   */
  @GET
  @Path( "/tokens" )
  @Produces( APPLICATION_JSON )
  @Facet( name = "Unsupported" )
  public Response listTokens() {
    if ( !allowed() || scriptCaller() ) {
      return Response.status( Response.Status.FORBIDDEN ).build();
    }
    try {
      List<Map<String, Object>> out = new ArrayList<>();
      for ( AccessToken t : tokens().all() ) {
        out.add( tokenJson( t ) );
      }
      return Response.ok( JSON.writeValueAsString( Map.of( "tokens", out ) ), APPLICATION_JSON ).build();
    } catch ( IOException e ) {
      return Response.serverError().build();
    }
  }

  /**
   * Makes a token for a script account. Body {@code {"account":"deploy-bot","name":"CI","validDays":90}}; validDays is
   * required, 1 to 366. Answers the token with its secret, shown this once.
   */
  @POST
  @Path( "/tokens" )
  @Consumes( APPLICATION_JSON )
  @Produces( APPLICATION_JSON )
  @Facet( name = "Unsupported" )
  public Response createToken( String body ) {
    if ( !allowed() || scriptCaller() ) {
      return Response.status( Response.Status.FORBIDDEN ).build();
    }
    String account;
    String name;
    long days;
    try {
      com.fasterxml.jackson.databind.JsonNode in = JSON.readTree( body == null ? "" : body );
      account = in == null ? "" : in.path( "account" ).asText( "" ).trim();
      name = in == null ? "" : in.path( "name" ).asText( "" ).trim();
      days = in == null ? 0 : in.path( "validDays" ).asLong( 0 );
    } catch ( IOException e ) {
      return refused( "TOKEN", "The body must be JSON: account, name and validDays." );
    }
    if ( !PluginManagerTokens.ACCOUNT.matcher( account ).matches() ) {
      return refused( "TOKEN", "The script account is 2 to 40 characters: lower-case letters, digits and '-', "
        + "starting with a letter." );
    }
    if ( name.isEmpty() || name.length() > 80 || name.chars().anyMatch( Character::isISOControl ) ) {
      return refused( "TOKEN", "Give the token a name of up to 80 characters." );
    }
    if ( days < 1 || days > PluginManagerTokens.LONGEST.toDays() ) {
      return refused( "TOKEN", "A token is valid for 1 to " + PluginManagerTokens.LONGEST.toDays() + " days." );
    }
    try {
      AccessTokenStore.Created created = tokens().create( account, name, Duration.ofDays( days ) );
      PluginAudit.line( "token-create", null, null, user(), "script:" + account + " token '" + name + "' ("
        + created.token.getId() + "), valid " + days + " days" );
      Map<String, Object> out = new LinkedHashMap<>( tokenJson( created.token ) );
      out.put( "secret", created.secret );
      return Response.ok( JSON.writeValueAsString( out ), APPLICATION_JSON ).build();
    } catch ( Exception e ) {
      log.error( "Plugin Manager: the token could not be made", e );
      return Response.serverError().build();
    }
  }

  /** Revokes a token at once. 404 when there is none with that id. */
  @DELETE
  @Path( "/tokens/{id}" )
  @Facet( name = "Unsupported" )
  public Response revokeToken( @PathParam( "id" ) String id ) {
    if ( !allowed() || scriptCaller() ) {
      return Response.status( Response.Status.FORBIDDEN ).build();
    }
    if ( id == null || !id.matches( "[A-Za-z0-9_-]{1,64}" ) ) {
      return Response.status( Response.Status.NOT_FOUND ).build();
    }
    try {
      AccessToken t = tokens().get( id );
      if ( t == null || !tokens().revoke( id ) ) {
        return Response.status( Response.Status.NOT_FOUND ).build();
      }
      PluginAudit.line( "token-revoke", null, null, user(), "script:" + t.getUser() + " token '" + t.getName()
        + "' (" + id + ")" );
      return Response.noContent().build();
    } catch ( Exception e ) {
      log.error( "Plugin Manager: the token could not be revoked", e );
      return Response.serverError().build();
    }
  }

  private static Map<String, Object> tokenJson( AccessToken t ) {
    Map<String, Object> m = new LinkedHashMap<>();
    m.put( "id", t.getId() );
    m.put( "account", t.getUser() );
    m.put( "name", t.getName() );
    m.put( "created", t.getCreated() == null ? null : t.getCreated().toString() );
    m.put( "expires", t.getExpires() == null ? null : t.getExpires().toString() );
    m.put( "lastUsed", t.getLastUsed() == null ? null : t.getLastUsed().toString() );
    return m;
  }

  /** Copies at most {@code max} bytes; false when there was more. */
  static boolean receive( InputStream in, java.nio.file.Path to, long max ) throws IOException {
    byte[] buf = new byte[ 64 * 1024 ];
    long total = 0;
    try ( OutputStream out = Files.newOutputStream( to ) ) {
      for ( int n; ( n = in.read( buf ) ) > 0; ) {
        total += n;
        if ( total > max ) {
          return false;
        }
        out.write( buf, 0, n );
      }
    }
    return true;
  }

  /**
   * Shows that a local administrator can sign in without SSO (CWBA-562). Body {@code {"user":"..","password":".."}}.
   * Answers a one-use ticket for {@link #SIGN_IN_CHECK_HEADER}, valid for ten minutes and for the calling user only.
   * Five failed checks in fifteen minutes stop it for that user. The password is never logged or kept.
   */
  @POST
  @Path( "/sign-in-check" )
  @Consumes( APPLICATION_JSON )
  @Produces( APPLICATION_JSON )
  @Facet( name = "Unsupported" )
  public Response signInCheck( String body ) {
    if ( !allowed() || scriptCaller() ) { // a script can't vouch for an administrator's sign-in (CWBA-565)
      return Response.status( Response.Status.FORBIDDEN ).build();
    }
    Clock clock = Clock.systemUTC();
    if ( SignInSafety.lockedOut( user(), clock ) ) {
      PluginAudit.line( "sign-in-check-locked", null, null, user(), null );
      return Response.status( 429 ).build();
    }
    String admin;
    String password;
    try {
      com.fasterxml.jackson.databind.JsonNode req = body == null || body.isBlank()
        ? JSON.createObjectNode() : JSON.readTree( body );
      admin = req.path( "user" ).asText( "" );
      password = req.path( "password" ).asText( "" );
    } catch ( IOException e ) {
      return Response.status( Response.Status.BAD_REQUEST ).build();
    }
    if ( !localAdministratorCheck().passes( admin, password ) ) {
      SignInSafety.failed( user(), clock );
      PluginAudit.line( "sign-in-check-failed", null, null, user(), "local administrator " + admin );
      return refused( "SIGN_IN_CHECK", admin + " could not sign in without SSO as an administrator" );
    }
    String ticket = SignInSafety.issue( user(), clock );
    PluginAudit.line( "sign-in-check-passed", null, null, user(), "local administrator " + admin );
    try {
      Map<String, Object> out = new LinkedHashMap<>();
      out.put( "ticket", ticket );
      out.put( "expiresInSeconds", SignInSafety.TICKET_LIFE.toSeconds() );
      return Response.ok( JSON.writeValueAsString( out ), APPLICATION_JSON ).build();
    } catch ( IOException e ) {
      return Response.serverError().build();
    }
  }

  /** null when the change may go ahead; otherwise the refusal that says what to do first. */
  private Response signInRule( String id, String what ) {
    if ( id == null ) {
      return null;
    }
    if ( SignInSafety.redeem( signInTicket(), user(), Clock.systemUTC() ) ) {
      PluginAudit.line( "sign-in-rule-passed", id, null, user(), what );
      return null;
    }
    PluginAudit.line( "sign-in-rule-refused", id, null, user(), what );
    return refused( "SIGN_IN_SAFETY", SignInSafety.explain( id, what ) );
  }

  protected String signInTicket() {
    return request == null ? null : request.getHeader( SIGN_IN_CHECK_HEADER );
  }

  protected LocalAdministratorCheck localAdministratorCheck() {
    return new LocalAdministratorCheck();
  }

  /** A refusal that isn't about a package: a safety rule or a missing confirmation. */
  private static Response refused( String reason, String message ) {
    try {
      return Response.status( 422 ).type( APPLICATION_JSON ).entity( JSON.writeValueAsString(
        Map.of( "refusals", List.of( Map.of( "reason", reason, "message", message ) ) ) ) ).build();
    } catch ( IOException e ) {
      return Response.status( 422 ).build();
    }
  }

  /** A refused package: one audit line with its id, version and reason codes (CWBA-1223), then the 422 answer. */
  private Response refuse( String what, java.nio.file.Path upload, String name, List<Refusal> refusals ) {
    com.crosswalkdata.platform.pluginmgr.RefusalLog.refused( what, upload, name, user(), refusals, folders().state(),
      Clock.systemUTC() );
    return refusedResponse( refusals );
  }

  private static Response refusedResponse( List<Refusal> refusals ) {
    List<Map<String, String>> list = new ArrayList<>();
    for ( Refusal r : refusals ) {
      list.add( Map.of( "reason", r.reason().name(), "message", r.message() ) );
    }
    try {
      return Response.status( 422 ).type( APPLICATION_JSON )
        .entity( JSON.writeValueAsString( Map.of( "refusals", list ) ) ).build();
    } catch ( IOException e ) {
      return Response.status( 422 ).build();
    }
  }

  /**
   * A plugin whose connectors saved connections use isn't removed (CWBA-632): the answer (409, IN_USE) names the
   * connections and suggests turning the plugin off instead. Removing a plugin never deletes connections. The
   * connections are counted with system rights, so ones the caller can't read count too, but only the ones the caller
   * may read are named (CWBA-704).
   */
  private Response connectorsInUse( String id ) {
    java.nio.file.Path plugin = folders().system().resolve( id );
    if ( !ConnectorUse.hasConnectors( plugin ) ) {
      return null;
    }
    List<String> all;
    List<String> named;
    try {
      java.util.Set<String> ids = ConnectorUse.connectorIds( plugin );
      all = ids.isEmpty() ? List.of() : ConnectorUse.connectionsUsing( ids, allConnections() );
      named = all.isEmpty() ? List.of() : ConnectorUse.connectionsUsing( ids, connections() );
    } catch ( Exception e ) {
      log.error( "Plugin Manager: could not check which connections use the connectors of {}", id, e );
      return Response.serverError().build();
    }
    if ( all.isEmpty() ) {
      return null;
    }
    // what the caller may read, out of what the system sees: a name the system doesn't see isn't counted twice
    java.util.Set<String> allSet = new java.util.TreeSet<>( String.CASE_INSENSITIVE_ORDER );
    allSet.addAll( all );
    named = named.stream().filter( allSet::contains ).toList();
    int hidden = all.size() - named.size();
    PluginAudit.line( "remove-refused-in-use", id, null, user(), all.size() + " connection(s)" );
    String message = id + " can't be removed: its connectors are used by " + all.size()
      + ( all.size() == 1 ? " connection: " : " connections: " ) + ConnectorUse.list( named, 20, hidden )
      + ". Change or delete those connections first, or turn the plugin off instead (its connections then stop"
      + " working until it is turned on again).";
    try {
      Map<String, Object> body = new LinkedHashMap<>();
      body.put( "refusals", List.of( Map.of( "reason", "IN_USE", "message", message ) ) );
      body.put( "connections", named );
      body.put( "hiddenConnections", hidden );
      return Response.status( Response.Status.CONFLICT ).type( APPLICATION_JSON )
        .entity( JSON.writeValueAsString( body ) ).build();
    } catch ( IOException e ) {
      return Response.status( Response.Status.CONFLICT ).build();
    }
  }

  /** The saved connections the caller may read (CWBA-632). */
  protected List<IDatabaseConnection> connections() throws DatasourceMgmtServiceException {
    IDatasourceMgmtService service = PentahoSystem.get( IDatasourceMgmtService.class );
    if ( service == null ) {
      throw new DatasourceMgmtServiceException( "no data source service" );
    }
    return service.getDatasources();
  }

  /** All saved connections, read with system rights (CWBA-704). */
  protected List<IDatabaseConnection> allConnections() throws Exception {
    return ConnectorUse.allConnections();
  }

  protected String user() {
    return PentahoSessionHolder.getSession() == null ? null : PentahoSessionHolder.getSession().getName();
  }

  protected PluginManagerFolders folders() {
    return new PluginManagerFolders( Paths.get( PentahoSystem.getApplicationContext().getSolutionPath( "system" ) ) );
  }

  /** Administer Security (CWBA-1193): what clearing a samples package's record needs besides Manage Plugins. */
  protected boolean administrator() {
    IAuthorizationPolicy policy = PentahoSystem.get( IAuthorizationPolicy.class );
    return policy != null && policy.isAllowed( org.pentaho.platform.security.policy.rolebased.actions.AdministerSecurityAction.NAME );
  }

  /** Manage Plugins, or a script signed in with a Plugin Manager token (CWBA-565). */
  protected boolean allowed() {
    if ( scriptCaller() ) {
      return true;
    }
    IAuthorizationPolicy policy = PentahoSystem.get( IAuthorizationPolicy.class );
    boolean ok = policy != null && policy.isAllowed( ManagePluginsAction.NAME );
    if ( !ok ) {
      // CWBA-1190: say which check refused, so a 403 the console shows can be traced in the log
      log.warn( "Plugin Manager: {} was refused (403): {}", user(),
        policy == null ? "no authorization policy yet" : "no Manage Plugins permission" );
    }
    return ok;
  }

  /** True when the caller is a script with a Plugin Manager token, not a person. */
  protected boolean scriptCaller() {
    return ScopedSignIn.current( ScopedSignIn.PLUGIN_MANAGER );
  }

  protected AccessTokenStore tokens() {
    return PluginManagerTokens.store();
  }

  protected LegacyDashboardFiles.Source legacySource() {
    return LegacyDashboardFiles.of( PentahoSystem.get( IUnifiedRepository.class ) );
  }

  protected List<String> registeredPlugins() {
    return LoadedPlugins.of( PentahoSystem.get( IPluginManager.class ) );
  }

  protected PluginInventory inventory() {
    IPluginManager pm = PentahoSystem.get( IPluginManager.class );
    // a plugin whose registration failed half way shows as failed, not running (CWBA-838)
    return new PluginInventory( folders().system(), () -> LoadedPlugins.of( pm ), PluginLoadReport::messages );
  }
}
