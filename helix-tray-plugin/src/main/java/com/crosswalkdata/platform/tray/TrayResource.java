/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.platform.tray;

import com.crosswalkdata.platform.access.PlatformAccess;
import com.fasterxml.jackson.databind.ObjectMapper;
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
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.MultivaluedMap;
import jakarta.ws.rs.core.Response;
import jakarta.ws.rs.core.UriInfo;
import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.pentaho.platform.api.engine.IAuthorizationPolicy;
import org.pentaho.platform.api.engine.IPentahoSession;
import org.pentaho.platform.util.PasswordHelper;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.nio.file.attribute.FileTime;
import java.time.Clock;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.regex.Pattern;

/**
 * Proxies the Tray screen (the helix-tray plugin's page, shown as Administration > Tray in the Helix Console) to Tray, the Carte worker registry. Browser → Pentaho Server (session, CSRF on
 * writes) → Tray (admin service token from {@code tray.properties}). The browser never sees the token or talks to Tray.
 * <p>
 * Every call requires the plugin's own permission {@value #PERMISSION} (CWBA-1191), which the server also checks for
 * /plugin/helix-tray/api from the manifest's guard. Reads pass through Tray's JSON; writes are limited to drain, resume,
 * approve, ending a worker's rest after failed runs (CWDI-335), removing an offline worker and cancelling a job
 * (CWDI-191). Worker and job ids and query parameters are checked against the Tray contract
 * before anything is forwarded, so a request can't reach other Tray paths. Nothing is cached.
 * <p>
 * Run logs (CWDI-230) can hold SQL, host names and passwords. Every read is written to the audit logger {@value #AUDIT}
 * with the user, worker, run and position, never the text: Tray itself only sees the admin token. Every change to a
 * worker or job is written there too. A run's details (CWDI-247) are asked for every few seconds, so they get one line
 * for each user and run, and another after ten minutes. What Tray keeps of an ended run (CWDI-250) is audited before
 * Tray is even asked: without that line nobody gets it.
 * <p>
 * Errors: 403 {@code forbidden}; 503 {@code tray_disabled} when Tray isn't configured; 502 {@code tray_unreachable}
 * when Tray can't be reached, and {@code tray_auth_failed} when it refuses the admin token (never a 401, which the
 * browser would read as an expired session); other Tray answers (404, 409, ...) pass through.
 */
@Path( "/helix-tray/api/" )
public class TrayResource {

  /**
   * Administer Tray, declared in helix-plugin.json (CWBA-1191). Administrators hold it; on an upgrade the roles with
   * Administer Security get it (keepAccessFrom), so nobody who used the Tray page loses it.
   */
  static final String PERMISSION = "tray.admin";

  private static final Log logger = LogFactory.getLog( TrayResource.class );
  /**
   * Who read which run's log, and who changed a worker or job. On at INFO in the server's log4j2.xml, where
   * org.pentaho is at ERROR.
   */
  static final String AUDIT = "org.pentaho.platform.tray.audit";
  /** Tray may take 5 s to connect to a worker and 4 s to read its answer; giving up sooner would hide its reason. */
  static final int MIN_LOG_TIMEOUT_MS = 10_000;
  private static final ObjectMapper JSON = new ObjectMapper();
  private static final Pattern WORKER_ID = Pattern.compile( "^[A-Za-z0-9][A-Za-z0-9._-]{0,127}$" );
  /** Carte object ids are UUIDs; anything that could change the path is refused. */
  private static final Pattern CARTE_ID = WORKER_ID;
  /** An entry's copy number and name, and how deep a sub-run can be (CWDI-247). */
  private static final Pattern PATH_PART = Pattern.compile( "^[0-9]{1,6}:.{1,200}$", Pattern.DOTALL );
  private static final int MAX_PATH = 20;
  private static final Pattern LAYOUT_ID = Pattern.compile( "^[A-Za-z0-9_-]{1,64}$" );
  private static final List<String> DETAILS_PARAMS = List.of( "path", "layoutId" );
  private static final Pattern LINE = Pattern.compile( "^[0-9]{1,10}$" );

  /** A key fingerprint as Tray shows it, or as people copy it: hex digits, spaces allowed. */
  private static final Pattern FINGERPRINT = Pattern.compile( "^[0-9a-fA-F ]{1,64}$" );
  /** Tray job ids are UUIDs (CWDI-187). */
  private static final Pattern JOB_ID =
    Pattern.compile( "^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$" );

  private static final List<String> WORKER_FILTERS = List.of( "state", "label", "q" );
  private static final List<String> METRIC_FILTERS = List.of( "from", "to", "step" );
  private static final List<String> RUN_FILTERS = List.of( "worker", "status", "kind", "from", "to", "limit", "cursor" );
  private static final List<String> JOB_FILTERS = List.of( "state", "limit" );

  private static final OncePer OPENED = new OncePer( Duration.ofMinutes( 10 ), Clock.systemUTC(), 10_000 );
  private static volatile HttpClient sharedHttp;
  private static volatile CachedConfig cachedConfig;

  private final Supplier<TrayProxyConfig> config;
  private final Supplier<IAuthorizationPolicy> policy;
  private final Supplier<String> userName;
  private final HttpClient http;
  private final Consumer<String> audit;
  private final BooleanSupplier auditOn;
  private final OncePer opened;
  // CWBA-901: the settings file the Administration form edits, and how its key is sealed; swapped out in tests
  private Supplier<java.nio.file.Path> settingsFile = TrayResource::settingsPath;
  // TODO CWBA-1290: PasswordHelper is a core class; look up IPasswordService instead.
  private java.util.function.UnaryOperator<String> encrypt = v -> new PasswordHelper().encrypt( v );
  private java.util.function.UnaryOperator<String> decrypt = v -> new PasswordHelper().getPassword( v );

  public TrayResource() {
    this( TrayResource::loadConfig, () -> PlatformAccess.get( IAuthorizationPolicy.class ), TrayResource::currentUser,
      null );
  }

  TrayResource( Supplier<TrayProxyConfig> config, Supplier<IAuthorizationPolicy> policy, Supplier<String> userName,
                HttpClient http ) {
    this( config, policy, userName, http, LogFactory.getLog( AUDIT )::info, LogFactory.getLog( AUDIT )::isInfoEnabled,
      OPENED );
  }

  TrayResource( Supplier<TrayProxyConfig> config, Supplier<IAuthorizationPolicy> policy, Supplier<String> userName,
                HttpClient http, Consumer<String> audit, BooleanSupplier auditOn, OncePer opened ) {
    this.config = config;
    this.policy = policy;
    this.userName = userName;
    this.http = http;
    this.audit = audit;
    this.auditOn = auditOn;
    this.opened = opened;
  }

  // ---------------------------------------------------------------- what reads rows from a transformation (CWDI-331)

  /** The last scan of the person asking, while the server runs: {"state": "none" | "running" | "done", "result": …}. */
  private static final java.util.Map<String, Object> SCANS = new java.util.concurrent.ConcurrentHashMap<>();
  private static final java.util.concurrent.atomic.AtomicBoolean SCANNING = new java.util.concurrent.atomic.AtomicBoolean();

  @GET
  @Path( "/pipeline-readers" )
  @Produces( MediaType.APPLICATION_JSON )
  public Response getPipelineReaders() {
    if ( !isAdmin() ) {
      return forbidden();
    }
    Object last = SCANS.get( userName.get() );
    Map<String, Object> out = new LinkedHashMap<>();
    out.put( "state", last == null ? ( SCANNING.get() ? "busy" : "none" ) : last instanceof String s ? s : "done" );
    if ( last instanceof PipelineReadersScan.Result r ) {
      out.put( "result", r );
    }
    return json( 200, out );
  }

  /**
   * Starts a scan as the person asking; one at a time on the server. 202 when it started, 409 while another runs. Reads
   * files, changes nothing.
   */
  @POST
  @Path( "/pipeline-readers/scan" )
  @Produces( MediaType.APPLICATION_JSON )
  public Response scanPipelineReaders() {
    if ( !isAdmin() ) {
      return forbidden();
    }
    if ( !SCANNING.compareAndSet( false, true ) ) {
      return json( 409, Map.of( "error", "scan_running" ) );
    }
    String user = userName.get();
    SCANS.put( user, "running" );
    audit.accept( "user=" + user + " action=pipeline-readers-scan" );
    Thread scan = new Thread( () -> {
      try {
        org.pentaho.platform.api.repository2.unified.IUnifiedRepository repo =
          PlatformAccess.get( org.pentaho.platform.api.repository2.unified.IUnifiedRepository.class );
        int all = PlatformAccess.security().runAsSystem( () -> PipelineReadersScan.count( repo ) );
        SCANS.put( user, PlatformAccess.security().runAsUser( user, () -> PipelineReadersScan.scan( repo, all ) ) );
      } catch ( Exception | LinkageError e ) {
        logger.error( "The scan for reports that read from transformations failed", e );
        SCANS.put( user, "failed" );
      } finally {
        SCANNING.set( false );
      }
    }, "pipeline-readers-scan" );
    scan.setDaemon( true );
    scan.start();
    return json( 202, Map.of( "state", "running" ) );
  }

  /** {@code {"enabled": false}}, or the Tray URL and whether the settings are complete. Never the token. */
  @GET
  @Path( "/config" )
  @Produces( MediaType.APPLICATION_JSON )
  public Response getConfig() {
    if ( !isAdmin() ) {
      return forbidden();
    }
    TrayProxyConfig c = config.get();
    Map<String, Object> out = new LinkedHashMap<>();
    out.put( "enabled", c.isEnabled() );
    if ( c.isEnabled() ) {
      out.put( "url", c.getUrl() );
      out.put( "usable", c.isUsable() );
      if ( c.getProblem() != null ) {
        out.put( "problem", c.getProblem() );
      }
    }
    return json( 200, out );
  }

  /** For tests: the settings file and how its key is sealed and opened. */
  TrayResource withSettings( Supplier<java.nio.file.Path> file, java.util.function.UnaryOperator<String> seal,
                             java.util.function.UnaryOperator<String> open ) {
    this.settingsFile = file;
    this.encrypt = seal;
    this.decrypt = open;
    return this;
  }

  /**
   * CWBA-901: the Tray page's settings as the Administration form shows them: whether Tray is on, its address, whether a
   * key is saved (never the key) and the timeout. Changes apply on the next request; no restart is needed.
   */
  @GET
  @Path( "/settings" )
  @Produces( MediaType.APPLICATION_JSON )
  public Response getSettings() {
    if ( !isAdmin() ) {
      return forbidden();
    }
    try {
      return json( 200, settingsBody( TraySettings.read( settingsFile.get() ) ) );
    } catch ( IOException | RuntimeException e ) {
      logger.warn( "Can't read the Tray settings: " + e );
      return error( 500, "settings_unreadable", "The Tray settings can't be read on the server." );
    }
  }

  /**
   * CWBA-901: saves the form. Body {@code {"enabled", "url", "adminToken"?, "removeToken"?, "timeoutMs"?}}; a missing
   * adminToken keeps the saved one, which is only kept for the address it was saved for. Answers like GET.
   */
  @PUT
  @Path( "/settings" )
  @Consumes( MediaType.APPLICATION_JSON )
  @Produces( MediaType.APPLICATION_JSON )
  public Response saveSettings( String body ) {
    if ( !isAdmin() ) {
      return forbidden();
    }
    TraySettings.Change change = new TraySettings.Change();
    try {
      com.fasterxml.jackson.databind.JsonNode in = JSON.readTree( body == null ? "" : body );
      if ( in == null || !in.isObject() ) {
        return error( 400, "invalid_request", "Send the settings as a JSON object." );
      }
      change.enabled = in.path( "enabled" ).asBoolean( false );
      change.url = in.hasNonNull( "url" ) ? in.get( "url" ).asText() : null;
      change.adminToken = in.hasNonNull( "adminToken" ) ? in.get( "adminToken" ).asText() : null;
      change.removeToken = in.path( "removeToken" ).asBoolean( false );
      change.timeoutMs = in.hasNonNull( "timeoutMs" ) ? in.get( "timeoutMs" ).asInt() : null;
    } catch ( IOException e ) {
      return error( 400, "invalid_request", "Send the settings as a JSON object." );
    }
    java.nio.file.Path file = settingsFile.get();
    try {
      boolean keyBefore = TraySettings.view( TraySettings.read( file ) ).tokenSet;
      TraySettings.save( file, change, encrypt );
      cachedConfig = null; // the proxy reads the new settings on its next request
      java.util.Properties after = TraySettings.read( file );
      TraySettings.View v = TraySettings.view( after );
      String key = change.adminToken != null ? "changed" : keyBefore && !v.tokenSet ? "removed" : "kept";
      audit.accept( "settings changed: user=" + auditUser() + " enabled=" + v.enabled + " url=" + v.url + " key=" + key );
      return json( 200, settingsBody( after ) );
    } catch ( TraySettings.Invalid e ) {
      Map<String, Object> out = new LinkedHashMap<>();
      out.put( "error", "invalid_settings" );
      out.put( "field", e.field );
      out.put( "message", e.getMessage() );
      return json( 400, out );
    } catch ( IOException | RuntimeException e ) {
      logger.error( "Can't save the Tray settings to " + file + ": " + e );
      return error( 500, "settings_unsaved", "The Tray settings couldn't be saved on the server. Its log says why." );
    }
  }

  /**
   * CWBA-901: tries an address and key without saving them. Body {@code {"url", "adminToken"?}}; without a key, the
   * saved one is used, but only for the address it was saved for. Answers {@code {"ok", "message"}} in plain words.
   */
  @POST
  @Path( "/settings/test" )
  @Consumes( MediaType.APPLICATION_JSON )
  @Produces( MediaType.APPLICATION_JSON )
  public Response testSettings( String body ) {
    if ( !isAdmin() ) {
      return forbidden();
    }
    String url;
    String token;
    java.util.Properties saved;
    try {
      com.fasterxml.jackson.databind.JsonNode in = JSON.readTree( body == null ? "" : body );
      if ( in == null || !in.isObject() ) {
        return error( 400, "invalid_request", "Send the address and key as a JSON object." );
      }
      saved = TraySettings.read( settingsFile.get() );
      url = TraySettings.checkUrl( in.hasNonNull( "url" ) ? in.get( "url" ).asText() : null );
      if ( in.hasNonNull( "adminToken" ) && !in.get( "adminToken" ).asText().trim().isEmpty() ) {
        token = TraySettings.checkToken( in.get( "adminToken" ).asText() );
      } else if ( url.equals( TraySettings.savedUrl( saved ) ) && saved.getProperty( "tray.adminToken", "" ).trim().length() > 0 ) {
        token = decrypt.apply( saved.getProperty( "tray.adminToken" ).trim() );
      } else {
        throw new TraySettings.Invalid( "adminToken", url.equals( TraySettings.savedUrl( saved ) )
          ? "Enter Tray's admin key (tray.admin-token in Tray's settings)." : "Enter the key again for the new address." );
      }
    } catch ( TraySettings.Invalid e ) {
      return json( 200, testResult( false, e.getMessage(), e.field ) );
    } catch ( IOException | RuntimeException e ) {
      return error( 400, "invalid_request", "Send the address and key as a JSON object." );
    }
    int timeout = TraySettings.view( saved ).timeoutMs;
    timeout = timeout < 100 ? TrayProxyConfig.DEFAULT_TIMEOUT_MS : timeout;
    audit.accept( "settings tested: user=" + auditUser() + " url=" + url );
    return json( 200, tryTray( url, token, timeout ) );
  }

  private Map<String, Object> tryTray( String url, String token, int timeoutMs ) {
    HttpRequest request;
    try {
      request = HttpRequest.newBuilder( URI.create( url + "/api/v1/environment" ) )
        .timeout( Duration.ofMillis( timeoutMs ) )
        .header( "Authorization", "Bearer " + token )
        .header( "Accept", "application/json" ).GET().build();
    } catch ( IllegalArgumentException e ) {
      return testResult( false, "That address or key can't be sent in a request.", null );
    }
    HttpClient client = http != null ? http : HttpClient.newBuilder().connectTimeout( Duration.ofMillis( timeoutMs ) )
      .followRedirects( HttpClient.Redirect.NEVER ).build();
    HttpResponse<String> response;
    try {
      response = client.send( request, HttpResponse.BodyHandlers.ofString( StandardCharsets.UTF_8 ) );
    } catch ( java.net.http.HttpTimeoutException e ) {
      return testResult( false, "Tray at " + url + " didn't answer within " + Math.max( 1, timeoutMs / 1000 )
        + " seconds.", "url" );
    } catch ( java.net.ConnectException e ) {
      if ( unknownHost( e ) ) { // the JDK client reports an unresolved host as a ConnectException
        return testResult( false, "This server doesn't know the host " + URI.create( url ).getHost() + ".", "url" );
      }
      return testResult( false, "Nothing answers at " + url + ". Check the address and that Tray is running.", "url" );
    } catch ( javax.net.ssl.SSLException e ) {
      return testResult( false, "The secure connection to " + url + " failed. Check Tray's certificate, or whether the "
        + "address should start with http:// instead of https://.", "url" );
    } catch ( IOException e ) {
      if ( unknownHost( e ) ) {
        return testResult( false, "This server doesn't know the host " + URI.create( url ).getHost() + ".", "url" );
      }
      return testResult( false, "Tray at " + url + " can't be reached.", "url" );
    } catch ( InterruptedException e ) {
      Thread.currentThread().interrupt();
      return testResult( false, "The test was interrupted.", null );
    }
    int status = response.statusCode();
    if ( status == 401 || status == 403 ) {
      // Tray refuses with a JSON {"error": ...}; another server (a sign-in page, a proxy) is not Tray refusing the key
      if ( !isTrayError( response.body() ) ) {
        return testResult( false, "Something answers at " + url + ", but it isn't Tray. Check the address.", "url" );
      }
      return testResult( false, "Tray refused the key. Copy tray.admin-token from Tray's settings again.", "adminToken" );
    }
    if ( status == 404 ) {
      return testResult( false, "Something answers at " + url + ", but it isn't Tray. Check the address.", "url" );
    }
    if ( status >= 300 && status < 400 ) {
      return testResult( false, "The address sends this server somewhere else. Give Tray's own address.", "url" );
    }
    if ( status < 200 || status >= 300 ) {
      return testResult( false, "Tray answered HTTP " + status + ".", null );
    }
    try {
      com.fasterxml.jackson.databind.JsonNode env = JSON.readTree( response.body() );
      if ( env == null || !env.isObject() || !env.has( "workers" ) ) {
        return testResult( false, "Something answers at " + url + ", but it isn't Tray. Check the address.", "url" );
      }
      int workers = 0;
      for ( java.util.Iterator<com.fasterxml.jackson.databind.JsonNode> it = env.get( "workers" ).elements();
            it.hasNext(); ) {
        workers += it.next().asInt( 0 );
      }
      return testResult( true, "Connected to Tray. It knows " + workers + ( workers == 1 ? " worker." : " workers." ),
        null );
    } catch ( IOException e ) {
      return testResult( false, "Something answers at " + url + ", but it isn't Tray. Check the address.", "url" );
    }
  }

  private static boolean unknownHost( Throwable e ) {
    for ( Throwable c = e; c != null; c = c.getCause() ) {
      if ( c instanceof java.net.UnknownHostException || c instanceof java.nio.channels.UnresolvedAddressException ) {
        return true;
      }
    }
    return false;
  }

  private static boolean isTrayError( String body ) {
    try {
      com.fasterxml.jackson.databind.JsonNode n = JSON.readTree( body );
      return n != null && n.isObject() && n.path( "error" ).isTextual();
    } catch ( IOException | RuntimeException e ) {
      return false;
    }
  }

  private static Map<String, Object> testResult( boolean ok, String message, String field ) {
    Map<String, Object> out = new LinkedHashMap<>();
    out.put( "ok", ok );
    out.put( "message", message );
    if ( field != null ) {
      out.put( "field", field );
    }
    return out;
  }

  private Map<String, Object> settingsBody( java.util.Properties p ) {
    TraySettings.View v = TraySettings.view( p );
    Map<String, Object> out = new LinkedHashMap<>();
    out.put( "enabled", v.enabled );
    out.put( "url", v.url );
    out.put( "tokenSet", v.tokenSet );
    out.put( "timeoutMs", v.timeoutMs );
    out.put( "appliesWithoutRestart", true );
    return out;
  }

  private static java.nio.file.Path settingsPath() {
    return Paths.get( PlatformAccess.applicationContext().getSolutionPath( TrayProxyConfig.FILE ) );
  }

  @GET
  @Path( "/environment" )
  @Produces( MediaType.APPLICATION_JSON )
  public Response getEnvironment() {
    return forward( "GET", "/environment", null, List.of() );
  }

  // CWDI-366: the plugins Tray keeps workers in step with. Read only: packages and wanted sets change through Tray's
  // command line (java -jar tray-server.jar plugins ...), which needs Tray's admin token.

  @GET
  @Path( "/plugins/packages" )
  @Produces( MediaType.APPLICATION_JSON )
  public Response getPluginPackages() {
    return forward( "GET", "/plugins/packages", null, List.of() );
  }

  @GET
  @Path( "/plugins/wanted" )
  @Produces( MediaType.APPLICATION_JSON )
  public Response getWantedPlugins() {
    return forward( "GET", "/plugins/wanted", null, List.of() );
  }

  @GET
  @Path( "/plugins/status" )
  @Produces( MediaType.APPLICATION_JSON )
  public Response getPluginStatus() {
    return forward( "GET", "/plugins/status", null, List.of() );
  }

  @GET
  @Path( "/workers" )
  @Produces( MediaType.APPLICATION_JSON )
  public Response getWorkers( @Context UriInfo uriInfo ) {
    return forward( "GET", "/workers", uriInfo, WORKER_FILTERS );
  }

  @GET
  @Path( "/workers/{id}" )
  @Produces( MediaType.APPLICATION_JSON )
  public Response getWorker( @PathParam( "id" ) String id ) {
    return validId( id ) ? forward( "GET", "/workers/" + id, null, List.of() ) : badId();
  }

  @GET
  @Path( "/workers/{id}/metrics" )
  @Produces( MediaType.APPLICATION_JSON )
  public Response getWorkerMetrics( @PathParam( "id" ) String id, @Context UriInfo uriInfo ) {
    return validId( id ) ? forward( "GET", "/workers/" + id + "/metrics", uriInfo, METRIC_FILTERS ) : badId();
  }

  @GET
  @Path( "/runs" )
  @Produces( MediaType.APPLICATION_JSON )
  public Response getRuns( @Context UriInfo uriInfo ) {
    return forward( "GET", "/runs", uriInfo, RUN_FILTERS );
  }

  /** Part of a run's log, from {@code fromLine} on, or its end without one (CWDI-230). */
  @GET
  @Path( "/runs/{workerId}/{carteId}/log" )
  @Produces( MediaType.APPLICATION_JSON )
  public Response getRunLog( @PathParam( "workerId" ) String workerId, @PathParam( "carteId" ) String carteId,
                             @QueryParam( "fromLine" ) String fromLine ) {
    if ( !validId( workerId ) ) {
      return badId();
    }
    if ( carteId == null || !CARTE_ID.matcher( carteId ).matches() ) {
      return error( 400, "invalid_request", "Not a valid run id." );
    }
    String from = fromLine == null ? "0" : fromLine;
    if ( !LINE.matcher( from ).matches() || Long.parseLong( from ) > Integer.MAX_VALUE ) {
      return error( 400, "invalid_request", "fromLine must be a whole number of at least 0." );
    }
    Response response = forward( "GET", "/runs/" + workerId + "/" + carteId + "/log?fromLine=" + from, null, List.of(),
      MIN_LOG_TIMEOUT_MS );
    // Refused reads too. The ids and the position are checked above; a user name could hold anything.
    audit.accept( "run log read: user=" + auditUser() + " worker=" + workerId + " run=" + carteId + " fromLine=" + from
      + " -> HTTP " + response.getStatus() );
    return response;
  }

  /**
   * A run's steps or entries with their figures, and its layout (CWDI-247). {@code path} (copy:name, more than once)
   * opens what an entry of a job ran; with the {@code layoutId} the page has, the layout comes only when it differs.
   */
  @GET
  @Path( "/runs/{workerId}/{carteId}/details" )
  @Produces( MediaType.APPLICATION_JSON )
  public Response getRunDetails( @PathParam( "workerId" ) String workerId, @PathParam( "carteId" ) String carteId,
                                 @Context UriInfo uriInfo ) {
    if ( !validId( workerId ) ) {
      return badId();
    }
    if ( carteId == null || !CARTE_ID.matcher( carteId ).matches() ) {
      return error( 400, "invalid_request", "Not a valid run id." );
    }
    if ( !validPath( uriInfo ) ) {
      return badPath();
    }
    List<String> layoutId = uriInfo.getQueryParameters().getOrDefault( "layoutId", List.of() );
    if ( layoutId.size() > 1 || !layoutId.stream().allMatch( l -> LAYOUT_ID.matcher( l ).matches() ) ) {
      return error( 400, "invalid_request", "Not a valid layout id." );
    }
    Response response = forward( "GET", "/runs/" + workerId + "/" + carteId + "/details", uriInfo, DETAILS_PARAMS,
      MIN_LOG_TIMEOUT_MS );
    // Who opened the run, as this server saw it: nothing the browser sends has a say. A refusal doesn't hide that the
    // run was opened later.
    boolean read = response.getStatus() == 200;
    if ( opened.isNew( List.of( auditUser(), workerId, carteId, read ) ) ) {
      audit.accept( "run details read: user=" + auditUser() + " worker=" + workerId + " run=" + carteId + " -> HTTP "
        + response.getStatus() );
    }
    return response;
  }

  private static boolean validPath( UriInfo uriInfo ) {
    List<String> path = uriInfo.getQueryParameters().getOrDefault( "path", List.of() );
    return path.size() <= MAX_PATH && path.stream().allMatch( p -> PATH_PART.matcher( p ).matches() );
  }

  private static Response badPath() {
    return error( 400, "invalid_request", "path must be an entry's copy number, a colon and its name." );
  }

  /** Whether Tray keeps the log of an ended run, until when, and if not, why (CWDI-250). Nothing of the log itself. */
  @GET
  @Path( "/runs/{workerId}/{carteId}/kept" )
  @Produces( MediaType.APPLICATION_JSON )
  public Response getKeptLog( @PathParam( "workerId" ) String workerId, @PathParam( "carteId" ) String carteId ) {
    if ( !validId( workerId ) ) {
      return badId();
    }
    if ( carteId == null || !CARTE_ID.matcher( carteId ).matches() ) {
      return error( 400, "invalid_request", "Not a valid run id." );
    }
    return forward( "GET", "/runs/" + workerId + "/" + carteId + "/kept", null, List.of() );
  }

  /** Part of the log that Tray keeps of an ended run: from its start, or from the last answer's {@code nextLine}. */
  @GET
  @Path( "/runs/{workerId}/{carteId}/kept/log" )
  @Produces( MediaType.APPLICATION_JSON )
  public Response getKeptLogText( @PathParam( "workerId" ) String workerId, @PathParam( "carteId" ) String carteId,
                                  @QueryParam( "from" ) String from ) {
    String at = from == null ? "0" : from;
    if ( !LINE.matcher( at ).matches() || Long.parseLong( at ) > Integer.MAX_VALUE ) {
      return error( 400, "invalid_request", "from must be a whole number of at least 0." );
    }
    return readKept( "log", workerId, carteId, "?from=" + at, " from=" + at, null );
  }

  /** The final figures and the diagram of an ended run, or of what an entry of it ran, as Tray keeps them. */
  @GET
  @Path( "/runs/{workerId}/{carteId}/kept/details" )
  @Produces( MediaType.APPLICATION_JSON )
  public Response getKeptDetails( @PathParam( "workerId" ) String workerId, @PathParam( "carteId" ) String carteId,
                                  @Context UriInfo uriInfo ) {
    return validPath( uriInfo ) ? readKept( "details", workerId, carteId, "", "", uriInfo ) : badPath();
  }

  /**
   * Audited first, refused attempts too. If that fails, or the audit log is turned off, nobody gets anything. (A line
   * that the log file loses later can't be noticed here.)
   */
  private Response readKept( String what, String workerId, String carteId, String query, String more, UriInfo uriInfo ) {
    if ( !validId( workerId ) ) {
      return badId();
    }
    if ( carteId == null || !CARTE_ID.matcher( carteId ).matches() ) {
      return error( 400, "invalid_request", "Not a valid run id." );
    }
    if ( !isAdmin() ) {
      audit.accept( "kept run " + what + " refused: user=" + auditUser() + " worker=" + workerId + " run=" + carteId );
      return forbidden();
    }
    if ( !auditOn.getAsBoolean() ) {
      return error( 503, "audit_off", "This server's audit log is turned off, so it shows no kept logs. Set the logger "
        + AUDIT + " to INFO in log4j2.xml." );
    }
    audit.accept( "kept run " + what + " read: user=" + auditUser() + " worker=" + workerId + " run=" + carteId + more );
    return forward( "GET", "/runs/" + workerId + "/" + carteId + "/kept/" + what + query, uriInfo,
      uriInfo == null ? List.of() : List.of( "path" ), MIN_LOG_TIMEOUT_MS );
  }

  /**
   * Stops, pauses or resumes a run, whoever started it (CWDI-247). The answer says what the worker did. Waits as long
   * as for a log: giving up earlier would leave it open whether the run was stopped.
   */
  @POST
  @Path( "/runs/{workerId}/{carteId}/{action: stop|pause|resume}" )
  @Produces( MediaType.APPLICATION_JSON )
  public Response controlRun( @PathParam( "workerId" ) String workerId, @PathParam( "carteId" ) String carteId,
                              @PathParam( "action" ) String action ) {
    if ( !validId( workerId ) ) {
      return badId();
    }
    if ( carteId == null || !CARTE_ID.matcher( carteId ).matches() ) {
      return error( 400, "invalid_request", "Not a valid run id." );
    }
    return change( "POST", "/runs/" + workerId + "/" + carteId + "/" + action, MIN_LOG_TIMEOUT_MS );
  }

  /** The queue: jobs, optionally by state (CWDI-191). */
  @GET
  @Path( "/jobs" )
  @Produces( MediaType.APPLICATION_JSON )
  public Response getJobs( @Context UriInfo uriInfo ) {
    return forward( "GET", "/jobs", uriInfo, JOB_FILTERS );
  }

  @GET
  @Path( "/jobs/{id}" )
  @Produces( MediaType.APPLICATION_JSON )
  public Response getJob( @PathParam( "id" ) String id ) {
    return validJobId( id ) ? forward( "GET", "/jobs/" + id, null, List.of() ) : badJobId();
  }

  /** Where a queued job would run now, and why each worker was or wasn't picked. */
  @GET
  @Path( "/jobs/{id}/placement" )
  @Produces( MediaType.APPLICATION_JSON )
  public Response getJobPlacement( @PathParam( "id" ) String id ) {
    return validJobId( id ) ? forward( "GET", "/jobs/" + id + "/placement", null, List.of() ) : badJobId();
  }

  /** Every time the job was sent to a worker. */
  @GET
  @Path( "/jobs/{id}/attempts" )
  @Produces( MediaType.APPLICATION_JSON )
  public Response getJobAttempts( @PathParam( "id" ) String id ) {
    return validJobId( id ) ? forward( "GET", "/jobs/" + id + "/attempts", null, List.of() ) : badJobId();
  }

  /** Cancels a job; Tray stops it on Carte if a worker holds it, and answers 409 once it has ended. */
  @POST
  @Path( "/jobs/{id}/cancel" )
  @Produces( MediaType.APPLICATION_JSON )
  public Response cancelJob( @PathParam( "id" ) String id ) {
    return validJobId( id ) ? change( "POST", "/jobs/" + id + "/cancel" ) : badJobId();
  }

  @POST
  @Path( "/workers/{id}/drain" )
  @Produces( MediaType.APPLICATION_JSON )
  public Response drain( @PathParam( "id" ) String id ) {
    return validId( id ) ? change( "POST", "/workers/" + id + "/drain" ) : badId();
  }

  @POST
  @Path( "/workers/{id}/resume" )
  @Produces( MediaType.APPLICATION_JSON )
  public Response resume( @PathParam( "id" ) String id ) {
    return validId( id ) ? change( "POST", "/workers/" + id + "/resume" ) : badId();
  }

  @POST
  @Path( "/workers/{id}/approve" )
  @Produces( MediaType.APPLICATION_JSON )
  public Response approve( @PathParam( "id" ) String id ) {
    return validId( id ) ? change( "POST", "/workers/" + id + "/approve" ) : badId();
  }

  /** Ends a worker's rest after failed runs (CWDI-335), so Tray sends it jobs again now. */
  @POST
  @Path( "/workers/{id}/clear-rest" )
  @Produces( MediaType.APPLICATION_JSON )
  public Response clearRest( @PathParam( "id" ) String id ) {
    return validId( id ) ? change( "POST", "/workers/" + id + "/clear-rest" ) : badId();
  }

  /**
   * Approves runs of the Pentaho Server on a worker, for the keys whose fingerprint the administrator compared with the
   * worker's log. Only the fingerprint is passed on, in a body built here.
   */
  @PUT
  @Path( "/workers/{id}/server-runs" )
  @Consumes( MediaType.APPLICATION_JSON )
  @Produces( MediaType.APPLICATION_JSON )
  public Response approveServerRuns( @PathParam( "id" ) String id, String body ) {
    if ( !validId( id ) ) {
      return badId();
    }
    String fingerprint;
    try {
      String value = body == null ? null : JSON.readTree( body ).path( "fingerprint" ).textValue();
      fingerprint = value == null ? null : value.trim();
    } catch ( IOException | RuntimeException e ) {
      fingerprint = null;
    }
    if ( fingerprint == null || !FINGERPRINT.matcher( fingerprint ).matches() ) {
      return error( 400, "invalid_request", "Give the fingerprint from the worker's log." );
    }
    String json;
    try {
      json = JSON.writeValueAsString( Map.of( "fingerprint", fingerprint ) );
    } catch ( IOException e ) {
      return error( 400, "invalid_request", "Give the fingerprint from the worker's log." );
    }
    return change( "PUT", "/workers/" + id + "/server-runs", 0, json );
  }

  /**
   * Ends the approval of runs of the Pentaho Server on a worker. The runs it holds go on; Tray's answer lists them
   * (CWDI-384), and the Console offers to stop them through {@link #cancelJob}.
   */
  @DELETE
  @Path( "/workers/{id}/server-runs" )
  @Produces( MediaType.APPLICATION_JSON )
  public Response endServerRuns( @PathParam( "id" ) String id ) {
    return validId( id ) ? change( "DELETE", "/workers/" + id + "/server-runs" ) : badId();
  }

  /** Removes an offline or deregistered worker from Tray (Tray refuses any other state with 409). */
  @DELETE
  @Path( "/workers/{id}" )
  @Produces( MediaType.APPLICATION_JSON )
  public Response remove( @PathParam( "id" ) String id ) {
    return validId( id ) ? change( "DELETE", "/workers/" + id + "?force=true" ) : badId();
  }

  private Response forward( String method, String trayPath, UriInfo uriInfo, List<String> allowedParams ) {
    return forward( method, trayPath, uriInfo, allowedParams, 0 );
  }

  private Response forward( String method, String trayPath, UriInfo uriInfo, List<String> allowedParams,
                            int minTimeoutMs ) {
    return forward( method, trayPath, uriInfo, allowedParams, minTimeoutMs, null );
  }

  /** A change to a worker, job or run. Audited whatever the outcome, refused attempts too; the ids in the path are checked. */
  private Response change( String method, String trayPath ) {
    return change( method, trayPath, 0 );
  }

  private Response change( String method, String trayPath, int minTimeoutMs ) {
    return change( method, trayPath, minTimeoutMs, null );
  }

  /** With a JSON body built here, never the caller's; the audit line leaves the body out. */
  private Response change( String method, String trayPath, int minTimeoutMs, String jsonBody ) {
    Response response = forward( method, trayPath, null, List.of(), minTimeoutMs, jsonBody );
    audit.accept( "change: user=" + auditUser() + " " + method + " " + trayPath + " -> HTTP " + response.getStatus() );
    return response;
  }

  /** The signed-in user on one line: a user name could hold anything. */
  private String auditUser() {
    return String.valueOf( userName.get() ).replaceAll( "\\p{Cntrl}", "?" );
  }

  private Response forward( String method, String trayPath, UriInfo uriInfo, List<String> allowedParams,
                            int minTimeoutMs, String jsonBody ) {
    if ( !isAdmin() ) {
      return forbidden();
    }
    TrayProxyConfig c = config.get();
    if ( !c.isEnabled() ) {
      return error( 503, "tray_disabled", "Tray isn't configured on this server (pentaho-solutions/" + TrayProxyConfig.FILE
        + ")." + bundledWhy() );
    }
    if ( !c.isUsable() ) {
      return error( 503, "tray_disabled", "Tray settings are incomplete: " + c.getProblem() );
    }

    String target = c.getUrl() + "/api/v1" + trayPath + query( uriInfo, allowedParams, trayPath.contains( "?" ) );
    HttpRequest.Builder request = HttpRequest.newBuilder( URI.create( target ) )
      .timeout( Duration.ofMillis( Math.max( c.getTimeoutMs(), minTimeoutMs ) ) )
      .header( "Authorization", "Bearer " + c.getAdminToken() )
      .header( "Accept", "application/json" );
    if ( "GET".equals( method ) ) {
      request.GET();
    } else if ( "DELETE".equals( method ) ) {
      request.DELETE();
    } else if ( "PUT".equals( method ) ) {
      request.header( "Content-Type", "application/json" )
        .PUT( HttpRequest.BodyPublishers.ofString( jsonBody == null ? "" : jsonBody, StandardCharsets.UTF_8 ) );
    } else {
      request.POST( HttpRequest.BodyPublishers.noBody() );
    }

    HttpResponse<String> response;
    try {
      response = client( c ).send( request.build(), HttpResponse.BodyHandlers.ofString( StandardCharsets.UTF_8 ) );
    } catch ( IOException e ) {
      logger.warn( "Tray at " + c.getUrl() + " is unreachable: " + e );
      return error( 502, "tray_unreachable", "Tray at " + c.getUrl() + " can't be reached." + bundledWhy() );
    } catch ( InterruptedException e ) {
      Thread.currentThread().interrupt();
      return error( 502, "tray_unreachable", "The call to Tray was interrupted." );
    }

    int status = response.statusCode();
    if ( status == 401 || status == 403 ) {
      logger.error( "Tray refused this server's admin token (HTTP " + status + "); check tray.adminToken" );
      return error( 502, "tray_auth_failed", "Tray refused this server's admin token. Check tray.adminToken." );
    }
    if ( status >= 500 ) {
      logger.warn( "Tray answered HTTP " + status + " for " + method + " " + trayPath );
      return error( 502, "tray_error", "Tray answered HTTP " + status + "." );
    }
    Response.ResponseBuilder out = Response.status( status ).cacheControl( noStore() );
    String body = response.body();
    if ( body != null && !body.isEmpty() && status != 204 ) {
      out.entity( body ).type( MediaType.APPLICATION_JSON );
    }
    return out.build();
  }

  /** Re-encodes only the allowed query parameters, so nothing else reaches Tray. */
  private static String query( UriInfo uriInfo, List<String> allowed, boolean hasQuery ) {
    if ( allowed.isEmpty() || uriInfo == null ) {
      return "";
    }
    MultivaluedMap<String, String> params = uriInfo.getQueryParameters();
    StringBuilder q = new StringBuilder();
    for ( String name : allowed ) {
      List<String> values = params.get( name );
      if ( values == null ) {
        continue;
      }
      for ( String v : values ) {
        q.append( q.length() == 0 && !hasQuery ? '?' : '&' ).append( name ).append( '=' )
          .append( URLEncoder.encode( v, StandardCharsets.UTF_8 ) );
      }
    }
    return q.toString();
  }

  private HttpClient client( TrayProxyConfig c ) {
    if ( http != null ) {
      return http;
    }
    HttpClient h = sharedHttp;
    if ( h == null ) {
      synchronized ( TrayResource.class ) {
        if ( sharedHttp == null ) {
          sharedHttp = HttpClient.newBuilder().connectTimeout( Duration.ofMillis( c.getTimeoutMs() ) )
            .followRedirects( HttpClient.Redirect.NEVER ).build();
        }
        h = sharedHttp;
      }
    }
    return h;
  }

  private boolean isAdmin() {
    try {
      IAuthorizationPolicy p = policy.get();
      return p != null && p.isAllowed( PERMISSION );
    } catch ( RuntimeException e ) {
      logger.warn( "Could not check " + PERMISSION + " for the Tray proxy", e );
      return false;
    }
  }

  private static boolean validId( String id ) {
    return id != null && WORKER_ID.matcher( id ).matches();
  }

  private static boolean validJobId( String id ) {
    return id != null && JOB_ID.matcher( id ).matches();
  }

  private static Response badJobId() {
    return error( 400, "invalid_request", "Not a valid job id." );
  }

  private static Response badId() {
    return error( 400, "invalid_request", "Not a valid worker id." );
  }

  private static Response forbidden() {
    return error( 403, "forbidden", "Tray administration requires the Administer Tray permission." );
  }

  private static Response error( int status, String code, String message ) {
    Map<String, Object> body = new LinkedHashMap<>();
    body.put( "error", code );
    body.put( "message", message );
    return json( status, body );
  }

  private static Response json( int status, Object body ) {
    try {
      return Response.status( status ).entity( JSON.writeValueAsString( body ) ).type( MediaType.APPLICATION_JSON )
        .cacheControl( noStore() ).build();
    } catch ( IOException e ) {
      return Response.serverError().cacheControl( noStore() ).build();
    }
  }

  private static CacheControl noStore() {
    CacheControl cc = new CacheControl();
    cc.setNoStore( true );
    cc.setNoCache( true );
    return cc;
  }

  private static String currentUser() {
    IPentahoSession session = PlatformAccess.session();
    return session == null ? "unknown" : session.getName();
  }

  /** CWDI-330: why the Tray that comes with the server doesn't run, if it doesn't. */
  private static String bundledWhy() {
    try {
      return BundledTrayStatus.why(
        Paths.get( PlatformAccess.applicationContext().getSolutionPath( BundledTrayStatus.FILE ) ).normalize() );
    } catch ( RuntimeException e ) {
      return "";
    }
  }

  /** Reads tray.properties, again only when the file changes. */
  private static TrayProxyConfig loadConfig() {
    java.nio.file.Path file;
    try {
      file = Paths.get( PlatformAccess.applicationContext().getSolutionPath( TrayProxyConfig.FILE ) );
    } catch ( RuntimeException e ) {
      return TrayProxyConfig.disabled();
    }
    FileTime modified;
    try {
      modified = Files.isRegularFile( file ) ? Files.getLastModifiedTime( file ) : null;
    } catch ( IOException e ) {
      modified = null;
    }
    CachedConfig cached = cachedConfig;
    if ( cached != null && cached.file.equals( file ) && java.util.Objects.equals( cached.modified, modified ) ) {
      return cached.config;
    }
    // TODO CWBA-1290: PasswordHelper is a core class; look up IPasswordService instead.
    PasswordHelper passwords = new PasswordHelper();
    TrayProxyConfig loaded = TrayProxyConfig.load( file, passwords::getPassword );
    if ( loaded.isEnabled() && !loaded.isUsable() ) {
      logger.warn( "Tray proxy settings are incomplete: " + loaded.getProblem() );
    }
    cachedConfig = new CachedConfig( file, modified, loaded );
    return loaded;
  }

  private static final class CachedConfig {
    final java.nio.file.Path file;
    final FileTime modified;
    final TrayProxyConfig config;

    CachedConfig( java.nio.file.Path file, FileTime modified, TrayProxyConfig config ) {
      this.file = file;
      this.modified = modified;
      this.config = config;
    }
  }
}
