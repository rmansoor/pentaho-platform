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

package org.pentaho.platform.web.http.filters;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import jakarta.servlet.Filter;
import jakarta.servlet.FilterChain;
import jakarta.servlet.FilterConfig;
import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.ServletRequest;
import jakarta.servlet.ServletResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;
import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.pentaho.platform.api.repository2.unified.IUnifiedRepository;
import org.pentaho.platform.api.repository2.unified.RepositoryFile;
import org.pentaho.platform.api.repository2.unified.RepositoryFilePermission;
import org.pentaho.platform.engine.core.system.PentahoSessionHolder;
import org.pentaho.platform.engine.core.system.PentahoSystem;
import org.pentaho.platform.api.engine.IAuthorizationPolicy;
import org.pentaho.platform.engine.security.SecurityHelper;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;

import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Enumeration;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.function.Function;

/**
 * Checks who a schedule runs as (CWBA-373) and where its output goes (CWBA-374) when it is created or
 * changed. Only an administrator may make a schedule run as another user (the ActionUser job
 * parameter), who must exist; without this, anyone who may schedule could run content as someone else.
 * And it refuses a schedule whose output goes to a folder its owner can't write to (CWBA-374), when it is
 * created or changed: {@code POST …/scheduler/job} and {@code …/job/update} of the scheduler plugin.
 * The plugin ships as a binary, so the check sits in front of it: the request's {@code outputFile}
 * (the output folder) must be a folder the signed-in user may write to; otherwise the answer is 400
 * (no such folder) or 403 (no write access), with the reason as plain text, and the plugin is not
 * called. Requests without an output folder, and anything that isn't a JSON POST, pass unchanged.
 * <p>
 * The same rule holds when a schedule runs: RepositoryFileStreamProvider refuses to write where the
 * owner may not, with a message the run's failure carries.
 */
public class ScheduleOutputFolderFilter implements Filter {

  private static final Log logger = LogFactory.getLog( ScheduleOutputFolderFilter.class );
  private static final ObjectMapper JSON = new ObjectMapper()
    // one JSON value, no duplicate keys: anything the plugin's reader might take differently is refused
    .enable( com.fasterxml.jackson.databind.DeserializationFeature.FAIL_ON_TRAILING_TOKENS )
    .enable( com.fasterxml.jackson.core.JsonParser.Feature.STRICT_DUPLICATE_DETECTION );
  /** A schedule request is small; anything larger is refused (413). */
  static final int MAX_BODY = 1 << 20;
  /** The scheduler's REST, as a normalised path: every write under it is checked. */
  static final String SCOPE = "/plugin/scheduler-plugin/api/scheduler";
  /** Methods that change nothing. */
  static final java.util.Set<String> READS = java.util.Set.of( "GET", "HEAD", "OPTIONS", "TRACE" );

  /** Whether the request goes to the scheduler's REST, however its path is spelled. */
  static boolean inScope( HttpServletRequest req ) {
    String uri = req.getRequestURI();
    String context = req.getContextPath() == null ? "" : req.getContextPath();
    String path = normalise( uri != null && uri.startsWith( context ) ? uri.substring( context.length() ) : String.valueOf( uri ) );
    String scope = SCOPE.toLowerCase( Locale.ROOT );
    return path.equals( scope ) || path.startsWith( scope + "/" );
  }

  /**
   * A path as the container would map it, and then some: path parameters (";jsessionid=…") dropped,
   * percent-decoding applied until stable, "\\" as "/", "//" collapsed, "." and ".." resolved, no
   * trailing "/", lower case.
   */
  static String normalise( String raw ) {
    String path = raw == null ? "" : raw;
    for ( int i = 0; i < 3 && path.contains( "%" ); i++ ) {
      try {
        path = java.net.URLDecoder.decode( path.replace( "+", "%2B" ), java.nio.charset.StandardCharsets.UTF_8 );
      } catch ( IllegalArgumentException e ) {
        break;
      }
    }
    path = path.replace( '\\', '/' );
    StringBuilder out = new StringBuilder();
    java.util.Deque<String> parts = new java.util.ArrayDeque<>();
    for ( String segment : path.split( "/" ) ) {
      int semi = segment.indexOf( ';' );
      String s = semi >= 0 ? segment.substring( 0, semi ) : segment;
      if ( s.isEmpty() || s.equals( "." ) ) {
        continue;
      }
      if ( s.equals( ".." ) ) {
        parts.pollLast();
        continue;
      }
      parts.addLast( s );
    }
    for ( String s : parts ) {
      out.append( '/' ).append( s );
    }
    return out.length() == 0 ? "/" : out.toString().toLowerCase( Locale.ROOT );
  }

  private static boolean isBlank( byte[] body ) {
    for ( byte b : body ) {
      if ( !Character.isWhitespace( b ) ) {
        return false;
      }
    }
    return true;
  }

  /** What the filter needs to know about a folder, for the signed-in user. */
  /** A folder as the schedule's owner finds it. CANT_CREATE: writable, but the owner may not create content at all. */
  public enum Folder { WRITABLE, READ_ONLY, MISSING, CANT_CREATE }

  /** Saving any output needs this, besides write access to the folder ("Create Content"). */
  static final String CREATE_CONTENT = "org.pentaho.repository.create";

  /** The job parameter naming who a schedule runs as (IScheduler.RESERVEDMAPKEY_ACTIONUSER). */
  static final String ACTION_USER = "ActionAdapterQuartzJob-ActionUser";
  static final String ADMINISTER_SECURITY = "org.pentaho.security.administerSecurity";

  /** What the filter asks the platform. */
  public interface Platform {
    /** A folder as `user` sees it; null: the signed-in user. */
    Folder folder( String path, String user );

    String currentUser();

    boolean isAdministrator();

    boolean userExists( String user );

    /** CWBA-819: is `user` a service identity, which may never own a schedule? */
    default boolean isServiceIdentity( String user ) {
      return false;
    }

    /** May `user` (null: the signed-in user) create content at all ("Create Content")? */
    default boolean canCreateContent( String user ) {
      return true;
    }

    /** The cloud output provider (data-access), or null when this server has none (CWBA-377). */
    default org.pentaho.platform.api.scheduler2.ICloudOutputTarget cloudOutput() {
      return null;
    }

    /** The connector table target (data-access), or null when this server has none (CWBA-729). */
    default org.pentaho.platform.api.scheduler2.IConnectorRowTarget connectorOutput() {
      return null;
    }

    /** What gives a report's rows (the reporting plugin), or null when this server has none (CWBA-729). */
    default org.pentaho.platform.api.scheduler2.IReportRowSource reportRows() {
      return null;
    }

    /** The scheduler, for cloud schedules (CWBA-377). */
    default org.pentaho.platform.api.scheduler2.IScheduler scheduler() {
      return null;
    }

    /** `user`'s home folder. */
    default String home( String user ) {
      return "/home/" + user;
    }
  }

  private final Platform platform;
  /** Now, for moving a past start (CWBA-479); a fixed clock in tests. */
  Clock clock = Clock.systemDefaultZone();

  public ScheduleOutputFolderFilter() {
    this( new PentahoPlatform() );
  }

  ScheduleOutputFolderFilter( Platform platform ) {
    this.platform = platform;
  }

  /** For tests that only check folders: the signed-in user, not an administrator. */
  ScheduleOutputFolderFilter( Function<String, Folder> folders ) {
    this( new Platform() {
      @Override
      public Folder folder( String path, String user ) {
        return folders.apply( path );
      }

      @Override
      public String currentUser() {
        return "suzy";
      }

      @Override
      public boolean isAdministrator() {
        return false;
      }

      @Override
      public boolean userExists( String user ) {
        return true;
      }
    } );
  }

  @Override
  public void init( FilterConfig config ) {
    // nothing to set up
  }

  @Override
  public void doFilter( ServletRequest request, ServletResponse response, FilterChain chain )
    throws IOException, ServletException {
    HttpServletRequest req = (HttpServletRequest) request;
    HttpServletResponse res = (HttpServletResponse) response;
    // Mapped to all of /plugin/*: the scheduler's REST is found by its normalised path, whatever spelling
    // the request used (";jsessionid", "//", "/./", encoded characters, a trailing "/", case).
    if ( !inScope( req ) || READS.contains( req.getMethod().toUpperCase( Locale.ROOT ) ) ) {
      chain.doFilter( request, response );
      return;
    }
    // Fails closed: a write must be JSON the filter can read in full, or it doesn't reach the scheduler.
    byte[] body = req.getInputStream().readNBytes( MAX_BODY + 1 );
    if ( body.length > MAX_BODY ) {
      refuse( res, HttpServletResponse.SC_REQUEST_ENTITY_TOO_LARGE, "A schedule request can't be larger than 1 MB." );
      return;
    }
    HttpServletRequest replay = new BodyReplay( req, body );
    if ( isBlank( body ) ) {
      chain.doFilter( replay, response ); // pause, start…: nothing to check
      return;
    }
    String type = req.getContentType();
    if ( type == null || !type.toLowerCase( Locale.ROOT ).split( ";" )[ 0 ].trim().matches( "application/([a-z0-9.+-]*\\+)?json" ) ) {
      refuse( res, HttpServletResponse.SC_UNSUPPORTED_MEDIA_TYPE, "Schedule requests must be JSON." );
      return;
    }
    JsonNode root;
    String owner;
    try {
      root = JSON.readTree( body );
      if ( root == null || !root.isObject() ) {
        throw new Malformed( "A schedule request must be a JSON object." );
      }
      owner = actionUser( root );
    } catch ( Malformed e ) {
      refuse( res, HttpServletResponse.SC_BAD_REQUEST, e.getMessage() );
      return;
    } catch ( IOException | RuntimeException e ) {
      refuse( res, HttpServletResponse.SC_BAD_REQUEST, "The schedule request isn't valid JSON." );
      return;
    }
    String me = platform.currentUser();
    // CWBA-373: who the schedule runs as. Only an administrator may name someone else, who must exist.
    boolean otherOwner = owner != null && !owner.equals( me );
    if ( otherOwner && !platform.isAdministrator() ) {
      logger.warn( "Schedule refused for " + me + ": asked to run it as " + owner + " without Administer Security" );
      refuse( res, HttpServletResponse.SC_FORBIDDEN, "Only an administrator can make a schedule run as another user." );
      return;
    }
    if ( otherOwner && !platform.userExists( owner ) ) {
      refuse( res, HttpServletResponse.SC_BAD_REQUEST, "There is no user " + owner + "." );
      return;
    }
    // CWBA-819: a service identity only shows embedded dashboards; it never owns a schedule
    if ( otherOwner && platform.isServiceIdentity( owner ) ) {
      logger.warn( "Schedule refused for " + me + ": asked to run it as the service identity " + owner );
      refuse( res, HttpServletResponse.SC_BAD_REQUEST, owner + " is a service identity, so no schedule can run as them." );
      return;
    }
    String path = schedulePath( req );
    // CWBA-832: a Report Designer draft is its author's unsaved report; it is saved in a folder before it is scheduled
    if ( ( path.equals( SCOPE.toLowerCase( Locale.ROOT ) + "/job" ) || path.equals( SCOPE.toLowerCase( Locale.ROOT ) + "/job/update" ) )
      && ( org.pentaho.platform.repository2.unified.StudioDrafts.isStudioDraft( root.path( "inputFile" ).asText( "" ) )
        || org.pentaho.platform.repository2.unified.StudioDrafts.isStudioDraft( root.path( "outputFile" ).asText( "" ) ) ) ) {
      refuse( res, HttpServletResponse.SC_BAD_REQUEST, org.pentaho.platform.repository2.unified.StudioDrafts.REFUSED );
      return;
    }
    // CWBA-479: a simple schedule whose start lies in the past starts at its next due time, never with a burst
    if ( ( path.equals( SCOPE.toLowerCase( Locale.ROOT ) + "/job" ) || path.equals( SCOPE.toLowerCase( Locale.ROOT ) + "/job/update" ) )
      && root instanceof ObjectNode object ) {
      ScheduleStartTimes.Moved moved = ScheduleStartTimes.moveForward( object, clock.instant(), ZoneId.systemDefault() );
      if ( moved != null ) {
        logger.info( "Schedule \"" + clean( root.path( "jobName" ).asText( "" ) ) + "\": its start " + moved.from()
          + " was in the past; it starts at " + moved.to() + " (" + moved.zone() + ")" );
        replay = new BodyReplay( req, JSON.writeValueAsBytes( root ) );
      }
    }
    // CWBA-377: a cloud connection as the output; the plugin can't take it as it is (see CloudSchedules)
    String[] cloud = org.pentaho.platform.web.http.api.resources.CloudOutputStreamProvider.parseTarget(
      root.path( "outputFile" ).isTextual() ? root.path( "outputFile" ).asText() : null );
    if ( cloud != null ) {
      saveCloud( req, res, root, me, otherOwner ? owner : me, cloud );
      return;
    }
    // CWBA-729: a connector table as the output, saved the same way
    org.pentaho.platform.web.http.api.resources.ConnectorOutputStreamProvider.Target connector;
    try {
      connector = org.pentaho.platform.web.http.api.resources.ConnectorOutputStreamProvider.parseTarget(
        root.path( "outputFile" ).isTextual() ? root.path( "outputFile" ).asText() : null );
    } catch ( IllegalArgumentException e ) {
      refuse( res, HttpServletResponse.SC_BAD_REQUEST, e.getMessage() );
      return;
    }
    if ( connector != null ) {
      saveConnector( req, res, root, me, otherOwner ? owner : me, connector );
      return;
    }
    String folder = outputFolder( root );
    if ( folder != null ) {
      // the output is written as the schedule's owner: their write access is what counts
      Folder state = platform.folder( folder, otherOwner ? owner : null );
      if ( state == Folder.MISSING && otherOwner && platform.folder( folder, null ) != Folder.MISSING ) {
        // there, but the owner can't even see it: for them it's a folder they can't write to
        state = Folder.READ_ONLY;
      }
      if ( state != Folder.WRITABLE ) {
        logger.warn( "Schedule refused for " + me + ": output folder " + folder + " is " + state
          + ( otherOwner ? " for " + owner : "" ) );
        refuse( res, state == Folder.MISSING ? HttpServletResponse.SC_BAD_REQUEST : HttpServletResponse.SC_FORBIDDEN,
          state == Folder.MISSING
            ? "The output folder " + folder + " doesn't exist."
            : state == Folder.CANT_CREATE
              ? ( otherOwner ? owner + " isn't" : "You aren't" ) + " allowed to create content, so the schedule couldn't save its output."
            : otherOwner
              ? owner + " can't save output in " + folder + ": they don't have permission to write there."
              : "You can't save output in " + folder + ": you don't have permission to write there." );
        return;
      }
    }
    if ( otherOwner ) {
      logger.info( "Audit: " + me + " scheduled \"" + clean( root.path( "jobName" ).asText( "" ) ) + "\" to run as " + owner );
    }
    chain.doFilter( replay, response );
  }

  /**
   * Saves a schedule whose output goes to a cloud connection (CWBA-377): checked here, as its owner, then
   * saved by {@link org.pentaho.platform.web.http.api.resources.CloudSchedules}, never by the plugin as it is.
   */
  private void saveCloud( HttpServletRequest req, HttpServletResponse res, JsonNode root, String me, String runAs,
                          String[] cloud ) throws IOException {
    String path = schedulePath( req );
    String scope = SCOPE.toLowerCase( Locale.ROOT );
    boolean create = path.equals( scope + "/job" );
    boolean update = path.equals( scope + "/job/update" );
    if ( !create && !update ) {
      refuse( res, HttpServletResponse.SC_BAD_REQUEST, "Only a schedule's output can go to a cloud connection." );
      return;
    }
    if ( cloud[ 0 ].isBlank() ) {
      refuse( res, HttpServletResponse.SC_BAD_REQUEST, "Choose the cloud connection for the output." );
      return;
    }
    org.pentaho.platform.api.scheduler2.ICloudOutputTarget target = platform.cloudOutput();
    org.pentaho.platform.api.scheduler2.IScheduler scheduler = platform.scheduler();
    if ( target == null || scheduler == null ) {
      refuse( res, HttpServletResponse.SC_BAD_REQUEST, "Cloud output isn't available on this server." );
      return;
    }
    org.pentaho.platform.api.scheduler2.IJob replacing = null;
    if ( update ) {
      String jobId = root.path( "jobId" ).asText( "" );
      try {
        replacing = jobId.isEmpty() ? null : scheduler.getJob( jobId );
      } catch ( Exception e ) {
        replacing = null;
      }
      if ( replacing == null ) {
        refuse( res, HttpServletResponse.SC_BAD_REQUEST, "There is no schedule " + clean( jobId ) + "." );
        return;
      }
      // an edit keeps the schedule's owner, as the scheduler does; only they or an administrator may make it
      runAs = replacing.getUserName();
      if ( !runAs.equals( me ) && !platform.isAdministrator() ) {
        refuse( res, HttpServletResponse.SC_FORBIDDEN, "Only " + runAs + " or an administrator can change this schedule." );
        return;
      }
    }
    // CWBA-541: HTML only for a report (.prpt), saved as one page with its pictures in it
    String input = root.path( "inputFile" ).asText( "" );
    if ( input.isBlank() && replacing != null && replacing.getJobParams() != null ) {
      Object kept = replacing.getJobParams().get( org.pentaho.platform.util.ActionUtil.QUARTZ_STREAMPROVIDER_INPUT_FILE );
      input = kept == null ? "" : String.valueOf( kept );
    }
    boolean report = input.toLowerCase( Locale.ROOT ).endsWith( ".prpt" );
    for ( JsonNode p : root.path( "jobParameters" ) ) {
      if ( !report && "output-target".equals( p.path( "name" ).asText() )
        && p.path( "stringValue" ).toString().toLowerCase( Locale.ROOT ).contains( "html" ) ) {
        refuse( res, HttpServletResponse.SC_BAD_REQUEST,
          "HTML output can be saved to a cloud connection only for a report (.prpt): choose PDF, Excel or CSV for this file." );
        return;
      }
    }
    boolean otherOwner = !runAs.equals( me );
    if ( !platform.canCreateContent( otherOwner ? runAs : null ) ) {
      refuse( res, HttpServletResponse.SC_FORBIDDEN, ( otherOwner ? runAs + " isn't" : "You aren't" )
        + " allowed to create content, so the schedule couldn't save its output." );
      return;
    }
    String where = target.describe( cloud[ 0 ] );
    where = where == null ? "the cloud connection" : "\"" + where + "\"";
    org.pentaho.platform.api.scheduler2.ICloudOutputTarget.Check check = target.check( cloud[ 0 ], cloud[ 1 ], runAs );
    if ( check != org.pentaho.platform.api.scheduler2.ICloudOutputTarget.Check.OK ) {
      String who = otherOwner ? runAs : "you";
      switch ( check ) {
        case BAD_PATH:
          refuse( res, HttpServletResponse.SC_BAD_REQUEST, "The folder " + clean( cloud[ 1 ] ) + " isn't under the root of " + where + "." );
          return;
        case NO_CONNECTION:
        case NOT_SHARED:
          // the same for both: a connection someone can't use isn't confirmed to them by its id
          refuse( res, HttpServletResponse.SC_FORBIDDEN, "That cloud connection doesn't exist or isn't shared with " + who + "." );
          return;
        case OUTPUT_NOT_ALLOWED:
          refuse( res, HttpServletResponse.SC_FORBIDDEN, where + " doesn't allow scheduled output: an administrator can allow it." );
          return;
        default:
          refuse( res, HttpServletResponse.SC_FORBIDDEN, "That cloud connection can't be used." );
          return;
      }
    }
    String name = clean( root.path( "jobName" ).asText( "" ) );
    try {
      String newId = new org.pentaho.platform.web.http.api.resources.CloudSchedules( scheduler )
        .save( root, runAs, platform.home( runAs ), cloud[ 0 ], cloud[ 1 ], replacing );
      logger.info( "Audit: " + me + ( update ? " changed" : " scheduled" ) + " \"" + name + "\" to run as " + runAs
        + " with its output to " + where + " (" + clean( org.pentaho.platform.api.scheduler2.ICloudOutputTarget.SCHEME
        + cloud[ 0 ] + "/" + cloud[ 1 ] ) + ")" );
      res.setStatus( HttpServletResponse.SC_OK );
      res.setContentType( "text/plain;charset=UTF-8" );
      res.getWriter().write( newId );
    } catch ( org.pentaho.platform.web.http.api.resources.CloudSchedules.Refused e ) {
      logger.warn( "Cloud schedule \"" + name + "\" refused for " + me + ": " + clean( e.getMessage() ) );
      refuse( res, e.status(), e.getMessage() );
    } catch ( RuntimeException e ) {
      logger.error( "Cloud schedule \"" + name + "\" failed for " + me, e );
      refuse( res, HttpServletResponse.SC_INTERNAL_SERVER_ERROR, "The scheduler couldn't save it." );
    }
  }

  /**
   * Saves a schedule whose report writes its rows to a connector table (CWBA-729): checked here, as its owner, then
   * saved by {@link org.pentaho.platform.web.http.api.resources.CloudSchedules}, never by the plugin as it is.
   */
  private void saveConnector( HttpServletRequest req, HttpServletResponse res, JsonNode root, String me, String runAs,
                              org.pentaho.platform.web.http.api.resources.ConnectorOutputStreamProvider.Target connector )
    throws IOException {
    String path = schedulePath( req );
    String scope = SCOPE.toLowerCase( Locale.ROOT );
    boolean create = path.equals( scope + "/job" );
    boolean update = path.equals( scope + "/job/update" );
    if ( !create && !update ) {
      refuse( res, HttpServletResponse.SC_BAD_REQUEST, "Only a schedule's output can go to a connector table." );
      return;
    }
    org.pentaho.platform.api.scheduler2.IConnectorRowTarget target = platform.connectorOutput();
    org.pentaho.platform.api.scheduler2.IReportRowSource rows = platform.reportRows();
    org.pentaho.platform.api.scheduler2.IScheduler scheduler = platform.scheduler();
    if ( target == null || rows == null || scheduler == null ) {
      refuse( res, HttpServletResponse.SC_BAD_REQUEST, "Writing report rows to a connector table isn't available on this server." );
      return;
    }
    org.pentaho.platform.api.scheduler2.IJob replacing = null;
    if ( update ) {
      String jobId = root.path( "jobId" ).asText( "" );
      try {
        replacing = jobId.isEmpty() ? null : scheduler.getJob( jobId );
      } catch ( Exception e ) {
        replacing = null;
      }
      if ( replacing == null ) {
        refuse( res, HttpServletResponse.SC_BAD_REQUEST, "There is no schedule " + clean( jobId ) + "." );
        return;
      }
      // an edit keeps the schedule's owner, as the scheduler does; only they or an administrator may make it
      runAs = replacing.getUserName();
      if ( !runAs.equals( me ) && !platform.isAdministrator() ) {
        refuse( res, HttpServletResponse.SC_FORBIDDEN, "Only " + runAs + " or an administrator can change this schedule." );
        return;
      }
    }
    String input = root.path( "inputFile" ).asText( "" );
    if ( input.isBlank() && replacing != null && replacing.getJobParams() != null ) {
      Object kept = replacing.getJobParams().get( org.pentaho.platform.util.ActionUtil.QUARTZ_STREAMPROVIDER_INPUT_FILE );
      input = kept == null ? "" : String.valueOf( kept );
    }
    if ( input.isBlank() || !rows.supports( input ) ) {
      refuse( res, HttpServletResponse.SC_BAD_REQUEST, "Only a report's (.prpt) rows can be written to a connector table." );
      return;
    }
    boolean otherOwner = !runAs.equals( me );
    String where = target.describe( connector.connectionId() );
    where = "the table " + connector.table() + " of " + ( where == null ? "the connector connection" : "\"" + where + "\"" );
    org.pentaho.platform.api.scheduler2.IConnectorRowTarget.Check check =
      target.check( connector.connectionId(), connector.table(), connector.mode(), runAs );
    if ( check != org.pentaho.platform.api.scheduler2.IConnectorRowTarget.Check.OK ) {
      String who = otherOwner ? runAs : "you";
      switch ( check ) {
        case NO_CONNECTION:
        case NOT_SHARED:
          // the same for both: a connection someone can't use isn't confirmed to them by its name
          refuse( res, HttpServletResponse.SC_FORBIDDEN, "That connector connection doesn't exist or isn't shared with " + who + " for Write." );
          return;
        case CANNOT_WRITE:
          refuse( res, HttpServletResponse.SC_BAD_REQUEST, "The connector of that connection can't write: choose one whose connector can." );
          return;
        case MODE_NOT_SAFE:
          refuse( res, HttpServletResponse.SC_BAD_REQUEST, "The connector of that connection can't replace a table's rows in one transaction: use APPEND." );
          return;
        case BAD_TABLE:
          refuse( res, HttpServletResponse.SC_BAD_REQUEST, clean( where.substring( 0, 1 ).toUpperCase( Locale.ROOT ) + where.substring( 1 ) ) + " doesn't exist." );
          return;
        default:
          refuse( res, HttpServletResponse.SC_FORBIDDEN, "That connector connection can't be used." );
          return;
      }
    }
    String name = clean( root.path( "jobName" ).asText( "" ) );
    try {
      String newId = new org.pentaho.platform.web.http.api.resources.CloudSchedules( scheduler )
        .saveConnector( root, runAs, platform.home( runAs ), connector, replacing );
      logger.info( "Audit: " + me + ( update ? " changed" : " scheduled" ) + " \"" + name + "\" to run as " + runAs
        + " with its rows to " + clean( where ) + " (" + connector.mode() + ")" );
      res.setStatus( HttpServletResponse.SC_OK );
      res.setContentType( "text/plain;charset=UTF-8" );
      res.getWriter().write( newId );
    } catch ( org.pentaho.platform.web.http.api.resources.CloudSchedules.Refused e ) {
      logger.warn( "Connector schedule \"" + name + "\" refused for " + me + ": " + clean( e.getMessage() ) );
      refuse( res, e.status(), e.getMessage() );
    } catch ( RuntimeException e ) {
      logger.error( "Connector schedule \"" + name + "\" failed for " + me, e );
      refuse( res, HttpServletResponse.SC_INTERNAL_SERVER_ERROR, "The scheduler couldn't save it." );
    }
  }

  /** Text for a log line: control characters (a line break could fake another line) replaced. */
  public static String clean( String text ) {
    return text == null ? "" : text.replaceAll( "\\p{Cntrl}", "?" );
  }

  private static void refuse( HttpServletResponse res, int status, String message ) throws IOException {
    res.setStatus( status );
    res.setContentType( "text/plain;charset=UTF-8" );
    res.getWriter().write( message );
  }

  /** A request the filter can't read without guessing: refused (400), saying why. */
  static final class Malformed extends Exception {
    Malformed( String message ) {
      super( message );
    }
  }

  /**
   * The owner the request names (the ActionUser job parameter); null when it names none. Anything that
   * could be read two ways is refused rather than guessed: a "jobParameters" key in another case, a
   * parameter named like ActionUser in another case, more than one ActionUser, or other than one value.
   */
  static String actionUser( JsonNode root ) throws Malformed {
    JsonNode params = null;
    for ( java.util.Iterator<String> names = root.fieldNames(); names.hasNext(); ) {
      String key = names.next();
      if ( key.equalsIgnoreCase( "jobParameters" ) ) {
        if ( !key.equals( "jobParameters" ) ) {
          throw new Malformed( "Write the job parameters as \"jobParameters\"." );
        }
        params = root.get( key );
      }
    }
    if ( params == null || params.isNull() ) {
      return null;
    }
    List<JsonNode> list = new ArrayList<>();
    if ( params.isArray() ) {
      params.forEach( list::add );
    } else if ( params.isObject() ) {
      list.add( params ); // a single parameter, as some JSON writers send one
    } else {
      throw new Malformed( "The job parameters must be a list." );
    }
    String owner = null;
    int found = 0;
    for ( JsonNode p : list ) {
      String name = p.path( "name" ).asText( "" );
      if ( !name.trim().equalsIgnoreCase( ACTION_USER ) ) {
        continue;
      }
      if ( !name.equals( ACTION_USER ) ) {
        throw new Malformed( "The job parameter " + ACTION_USER + " must be written exactly so." );
      }
      if ( ++found > 1 ) {
        throw new Malformed( "A schedule can name only one " + ACTION_USER + "." );
      }
      JsonNode v = p.get( "stringValue" );
      List<String> values = new ArrayList<>();
      if ( v != null && v.isArray() ) {
        for ( JsonNode x : v ) {
          if ( !x.isTextual() ) {
            throw new Malformed( ACTION_USER + " must be a user name." );
          }
          values.add( x.asText() );
        }
      } else if ( v != null && v.isTextual() ) {
        values.add( v.asText() );
      }
      if ( values.size() != 1 || values.get( 0 ).isBlank() ) {
        throw new Malformed( ACTION_USER + " must name exactly one user." );
      }
      owner = values.get( 0 ).trim();
    }
    return owner;
  }

  /** The request's output folder ({@code outputFile}), without a trailing "/"; null when it names none. */
  static String outputFolder( byte[] body ) {
    try {
      return outputFolder( JSON.readTree( body ) );
    } catch ( IOException | RuntimeException e ) {
      return null;
    }
  }

  static String outputFolder( JsonNode root ) {
    JsonNode out = root.path( "outputFile" );
    return folderOf( out.isTextual() ? out.asText() : null );
  }

  /**
   * The folder a schedule's {@code outputFile} names, without a trailing "/"; null when it names none.
   * A full output path ("…/Name.*") names its folder. Also used for imported schedules (CWBA-378).
   */
  public static String folderOf( String outputFile ) {
    String folder = outputFile == null ? "" : outputFile.trim();
    if ( folder.isEmpty() ) {
      return null;
    }
    if ( folder.endsWith( ".*" ) ) {
      folder = folder.substring( 0, Math.max( folder.lastIndexOf( '/' ), 0 ) );
    }
    while ( folder.length() > 1 && folder.endsWith( "/" ) ) {
      folder = folder.substring( 0, folder.length() - 1 );
    }
    return folder.isEmpty() ? "/" : folder;
  }

  /** The platform as the filter asks it. */
  public static final class PentahoPlatform implements Platform {
    @Override
    public boolean canCreateContent( String user ) {
      try {
        java.util.concurrent.Callable<Boolean> allowed = () -> {
          IAuthorizationPolicy policy = PentahoSystem.get( IAuthorizationPolicy.class );
          return policy == null || policy.isAllowed( CREATE_CONTENT );
        };
        return user == null ? allowed.call() : SecurityHelper.getInstance().runAsUser( user, allowed );
      } catch ( Exception e ) {
        logger.warn( "Couldn't check Create Content for " + user, e );
        return false;
      }
    }

    @Override
    public org.pentaho.platform.api.scheduler2.ICloudOutputTarget cloudOutput() {
      return PentahoSystem.get( org.pentaho.platform.api.scheduler2.ICloudOutputTarget.class );
    }

    @Override
    public org.pentaho.platform.api.scheduler2.IConnectorRowTarget connectorOutput() {
      return PentahoSystem.get( org.pentaho.platform.api.scheduler2.IConnectorRowTarget.class );
    }

    @Override
    public org.pentaho.platform.api.scheduler2.IReportRowSource reportRows() {
      return PentahoSystem.get( org.pentaho.platform.api.scheduler2.IReportRowSource.class );
    }

    @Override
    public org.pentaho.platform.api.scheduler2.IScheduler scheduler() {
      return PentahoSystem.get( org.pentaho.platform.api.scheduler2.IScheduler.class, "IScheduler2", null );
    }

    @Override
    public String home( String user ) {
      return org.pentaho.platform.repository2.ClientRepositoryPaths.getUserHomeFolderPath( user );
    }

    @Override
    public Folder folder( String path, String user ) {
      if ( user == null ) {
        return asOwner( path );
      }
      try {
        return SecurityHelper.getInstance().runAsUser( user, () -> asOwner( path ) );
      } catch ( Exception e ) {
        logger.warn( "Couldn't check " + path + " as " + user, e );
        return Folder.READ_ONLY;
      }
    }

    @Override
    public String currentUser() {
      return PentahoSessionHolder.getSession() != null ? PentahoSessionHolder.getSession().getName() : null;
    }

    @Override
    public boolean isAdministrator() {
      IAuthorizationPolicy policy = PentahoSystem.get( IAuthorizationPolicy.class );
      return policy != null && policy.isAllowed( ADMINISTER_SECURITY );
    }

    @Override
    public boolean isServiceIdentity( String user ) {
      return SERVICE_IDENTITIES.is( user, java.util.List.of() );
    }

    private static final org.pentaho.platform.web.http.security.ServiceIdentities SERVICE_IDENTITIES =
      new org.pentaho.platform.web.http.security.ServiceIdentities();

    @Override
    public boolean userExists( String user ) {
      UserDetailsService users = PentahoSystem.get( UserDetailsService.class );
      if ( users == null ) {
        return true; // nothing to ask: the scheduler decides
      }
      try {
        return users.loadUserByUsername( user ) != null;
      } catch ( UsernameNotFoundException e ) {
        return false;
      }
    }
  }

  /** The folder for the current user, who also needs Create Content to save anything in it. */
  static Folder asOwner( String path ) {
    Folder folder = repositoryFolder( path );
    IAuthorizationPolicy policy = PentahoSystem.get( IAuthorizationPolicy.class );
    return folder == Folder.WRITABLE && policy != null && !policy.isAllowed( CREATE_CONTENT ) ? Folder.CANT_CREATE : folder;
  }

  static Folder repositoryFolder( String path ) {
    IUnifiedRepository repository = PentahoSystem.get( IUnifiedRepository.class );
    if ( repository == null ) {
      return Folder.WRITABLE; // nothing to check against: the plugin and the run decide
    }
    RepositoryFile file = repository.getFile( path );
    if ( file == null || !file.isFolder() ) {
      return Folder.MISSING;
    }
    return repository.hasAccess( path, EnumSet.of( RepositoryFilePermission.WRITE ) ) ? Folder.WRITABLE : Folder.READ_ONLY;
  }

  @Override
  public void destroy() {
    // nothing to release
  }

  /** The request's path in the webapp, normalised as {@link #normalise} does, in lower case. */
  private static String schedulePath( HttpServletRequest req ) {
    String context = req.getContextPath() == null ? "" : req.getContextPath();
    String uri = req.getRequestURI() == null ? "" : req.getRequestURI();
    return normalise( uri.startsWith( context ) ? uri.substring( context.length() ) : uri );
  }

  /** The request with the body this filter read, for the plugin to read again. */
  static final class BodyReplay extends HttpServletRequestWrapper {
    private final byte[] body;
    /**
     * One stream for the request, as the container gives: callers (the plugin's JAX-RS stack) may ask
     * for it more than once and expect to carry on where they were, not to read the body again.
     */
    private ServletInputStream stream;
    private BufferedReader reader;

    BodyReplay( HttpServletRequest request, byte[] body ) {
      super( request );
      this.body = body;
    }

    @Override
    public synchronized ServletInputStream getInputStream() {
      if ( stream == null ) {
        stream = newStream();
      }
      return stream;
    }

    private ServletInputStream newStream() {
      ByteArrayInputStream in = new ByteArrayInputStream( body );
      return new ServletInputStream() {
        @Override
        public boolean isFinished() {
          return in.available() == 0;
        }

        @Override
        public boolean isReady() {
          return true;
        }

        @Override
        public void setReadListener( ReadListener listener ) {
          throw new UnsupportedOperationException();
        }

        @Override
        public int read() {
          return in.read();
        }

        @Override
        public int read( byte[] b, int off, int len ) {
          return in.read( b, off, len );
        }
      };
    }

    @Override
    public synchronized BufferedReader getReader() {
      if ( reader == null ) {
        String encoding = getCharacterEncoding();
        reader = new BufferedReader( new InputStreamReader( getInputStream(),
          encoding != null ? java.nio.charset.Charset.forName( encoding ) : StandardCharsets.UTF_8 ) );
      }
      return reader;
    }

    @Override
    public int getContentLength() {
      return body.length;
    }

    @Override
    public long getContentLengthLong() {
      return body.length;
    }

    // the body may have been rewritten (CWBA-479): its length header must match it
    @Override
    public String getHeader( String name ) {
      return "content-length".equalsIgnoreCase( name ) ? String.valueOf( body.length ) : super.getHeader( name );
    }

    @Override
    public Enumeration<String> getHeaders( String name ) {
      return "content-length".equalsIgnoreCase( name )
        ? Collections.enumeration( List.of( String.valueOf( body.length ) ) ) : super.getHeaders( name );
    }

    @Override
    public int getIntHeader( String name ) {
      return "content-length".equalsIgnoreCase( name ) ? body.length : super.getIntHeader( name );
    }
  }
}
