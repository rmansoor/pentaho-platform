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

package org.pentaho.platform.plugin.services.pipelines;

import java.io.StringWriter;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;

import javax.xml.transform.OutputKeys;
import javax.xml.transform.Transformer;
import javax.xml.transform.TransformerFactory;
import javax.xml.transform.dom.DOMSource;
import javax.xml.transform.stream.StreamResult;

import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.pentaho.di.cluster.HttpUtil;
import org.pentaho.di.core.Result;
import org.pentaho.di.core.xml.XMLHandler;
import org.pentaho.di.www.SlaveServerJobStatus;
import org.pentaho.di.www.SlaveServerTransStatus;
import org.pentaho.di.www.WebResult;
import org.pentaho.platform.api.engine.IPentahoSession;
import org.pentaho.platform.api.pipelines.IPipelineRunLogAccess;
import org.pentaho.platform.api.pipelines.IPipelineRunService;
import org.pentaho.platform.api.pipelines.IPipelineServerRuns;
import org.pentaho.platform.api.pipelines.PipelineKind;
import org.pentaho.platform.api.pipelines.PipelineRun;
import org.pentaho.platform.api.pipelines.PipelineRunControl;
import org.pentaho.platform.api.pipelines.PipelineRunOrigin;
import org.pentaho.platform.api.pipelines.PipelineRunRefused;
import org.pentaho.platform.api.pipelines.PipelineRunRequest;
import org.pentaho.platform.api.pipelines.PipelineRunState;
import org.pentaho.platform.engine.core.system.PentahoSessionHolder;
import org.pentaho.platform.engine.core.system.PentahoSystem;
import org.w3c.dom.Document;
import org.w3c.dom.Node;

/**
 * The server's own Carte, as Spoon and Kitchen use it to run a transformation or job "on a remote server", while
 * pipelines run on workers ({@code pipelines/use-run-service}). Carte would run them inside this server, so its calls
 * that start something are answered here instead:
 * <ul>
 *   <li>{@code addTrans}, {@code addJob} (and their {@code register} names) keep the pipeline Spoon sent, for its
 *   sender only, and answer with an id as Carte does;</li>
 *   <li>{@code prepareExec} accepts it; {@code startExec}, {@code startTrans} and {@code startJob} hand it to the run
 *   service as a {@link PipelineRunOrigin#SPOON} run, with the parameters, variables, arguments, log level, safe mode,
 *   metrics and start entry Spoon sent;</li>
 *   <li>{@code transStatus} and {@code jobStatus} answer from the run, in Carte's words, so Spoon follows it as before;
 *   the log comes once the run has ended, and only when {@link IPipelineRunLogAccess} allows it (which audits the
 *   read);</li>
 *   <li>{@code stopTrans} and {@code stopJob} stop the run;</li>
 *   <li>the calls that would still run something here are refused with a sentence: sending resources with the run
 *   ({@code addExport}, {@code registerPackage}), and running a file of the server or the repository directly
 *   ({@code runTrans}, {@code runJob}, {@code executeTrans}, {@code executeJob}).</li>
 * </ul>
 * Everything else, and every call while the switch is off, goes to Carte as before. Who may call Carte at all doesn't
 * change: that is {@code KettleAccessFilter}'s rule.
 */
public class SpoonRuns {

  private static final Log logger = LogFactory.getLog( SpoonRuns.class );

  /** An answer for the caller, as Carte would give it. */
  public record Answer( int status, String contentType, String body ) {
  }

  static final String XML = "text/xml;charset=UTF-8";
  static final String TEXT = "text/plain;charset=UTF-8";

  static final String EXPORT_REFUSED = "Runs go to workers on this server, and resources sent with a run aren't"
    + " supported there. In the run configuration, turn off \"Send resources to this server\".";
  static final String DIRECT_REFUSED = "Runs go to workers on this server, so it doesn't run files itself. Send the"
    + " transformation or job from Spoon, or use POST /pentaho/api/pipeline-runs.";
  static final String NO_SERVICE = "Runs go to workers on this server, but no place to run them is set up. Ask an"
    + " administrator.";
  static final String UNKNOWN = "There is no such transformation or job, or it wasn't sent by you.";
  static final String NO_PAUSE = "A run on a worker can't be paused. Stop it instead.";

  /** What Spoon sent and hasn't started yet; kept this long. */
  static final Duration KEPT = Duration.ofMinutes( 30 );
  /** At most this many sent or started pipelines are remembered; the oldest are forgotten first. */
  static final int MOST = 1000;
  static final int MOST_LOG_LINES = 5000;

  private final PipelineRunSettings settings;
  private final Supplier<IPipelineRunService> service;
  private final PipelineRunAccess access;
  private final Supplier<IPipelineRunLogAccess> logAccess;
  private final Supplier<String> user;
  private final Clock clock;

  /** By the id Spoon was given. */
  private final Map<String, Sent> sent = new LinkedHashMap<>( 16, 0.75f, false ) {
    @Override
    protected boolean removeEldestEntry( Map.Entry<String, Sent> eldest ) {
      return size() > MOST;
    }
  };

  /** One pipeline Spoon sent: what it is, who sent it and, once started, its run. */
  private static final class Sent {
    final PipelineKind kind;
    final String name;
    final String user;
    final Instant at;
    PipelineRunRequest.Builder request;
    String runId;
    /** The log of an ended run, read once: it doesn't change any more. */
    String endLog;

    Sent( PipelineKind kind, String name, String user, Instant at, PipelineRunRequest.Builder request ) {
      this.kind = kind;
      this.name = name;
      this.user = user;
      this.at = at;
      this.request = request;
    }
  }

  /** CWDI-327: where a run that stays in the server's own Carte is written down. */
  private final Supplier<IPipelineServerRuns> serverRuns;

  private static final SpoonRuns INSTANCE = new SpoonRuns();

  /** The one the server uses: what Spoon sent is kept between its calls. */
  public static SpoonRuns get() {
    return INSTANCE;
  }

  SpoonRuns() {
    this( new PipelineRunSettings(), () -> PentahoSystem.get( IPipelineRunService.class ), new PipelineRunAccess(),
      () -> PentahoSystem.get( IPipelineRunLogAccess.class ), SpoonRuns::sessionUser, Clock.systemUTC() );
  }

  SpoonRuns( PipelineRunSettings settings, Supplier<IPipelineRunService> service, PipelineRunAccess access,
             Supplier<IPipelineRunLogAccess> logAccess, Supplier<String> user, Clock clock ) {
    this( settings, service, access, logAccess, user, clock, () -> PentahoSystem.get( IPipelineServerRuns.class ) );
  }

  SpoonRuns( PipelineRunSettings settings, Supplier<IPipelineRunService> service, PipelineRunAccess access,
             Supplier<IPipelineRunLogAccess> logAccess, Supplier<String> user, Clock clock,
             Supplier<IPipelineServerRuns> serverRuns ) {
    this.serverRuns = serverRuns;
    this.settings = settings;
    this.service = service;
    this.access = access;
    this.logAccess = logAccess;
    this.user = user;
    this.clock = clock;
  }

  private static String sessionUser() {
    IPentahoSession session = PentahoSessionHolder.getSession();
    return session == null ? null : session.getName();
  }

  /** Carte's calls that start a transformation or job in the server itself. */
  private static final java.util.Set<String> STARTS = java.util.Set.of( "/startExec", "/startTrans", "/startJob", "/runTrans",
    "/runJob", "/executeTrans", "/executeJob", "/addExport", "/registerPackage" );

  /**
   * CWDI-327: while runs stay in the server, a call to its Carte that starts a transformation or job is logged and
   * audited. The parameters are read only for such a call, so Carte's other calls keep their bodies untouched.
   *
   * @param path  the servlet's path, such as {@code /startExec}; one trailing "/" doesn't matter
   * @param query the request's parameters, the first value of each
   */
  public void recordServerRun( String path, Supplier<Map<String, String>> query ) {
    String p = path == null ? "" : path.endsWith( "/" ) ? path.substring( 0, path.length() - 1 ) : path;
    if ( STARTS.contains( p ) ) {
      recordServerRun( p, query.get() );
    }
  }

  void recordServerRun( String path, Map<String, String> query ) {
    if ( !STARTS.contains( path ) ) {
      return;
    }
    try {
      IPipelineServerRuns runs = serverRuns.get();
      if ( runs != null ) {
        runs.record( "spoon", describe( path, query ) );
      }
    } catch ( RuntimeException e ) {
      logger.debug( "A Carte run couldn't be recorded", e );
    }
  }

  /** The file, or what Carte knows the run by: Carte's calls name it differently. */
  private static String describe( String path, Map<String, String> query ) {
    Map<String, String> q = query == null ? Map.of() : query;
    for ( String key : new String[] { "trans", "job", "name" } ) {
      String v = q.get( key );
      if ( v != null && !v.isBlank() ) {
        return v.length() > 300 ? v.substring( 0, 300 ) : v;
      }
    }
    return "Carte " + path.substring( 1 );
  }

  /** Whether Carte's calls are answered here at all. */
  public boolean handsOver() {
    return settings.useRunService();
  }

  /**
   * The answer to one of Carte's calls, or empty when Carte answers it.
   *
   * @param path  the servlet's path, such as {@code /addTrans}; one trailing "/" doesn't matter
   * @param query the request's parameters, the first value of each
   * @param body  what was posted, or null
   */
  public Optional<Answer> answer( String path, Map<String, String> query, Supplier<String> body ) {
    String p = path == null ? "" : path.endsWith( "/" ) ? path.substring( 0, path.length() - 1 ) : path;
    if ( !handsOver() ) {
      recordServerRun( p, query );
      return Optional.empty();
    }
    switch ( p ) {
      case "/addTrans", "/registerTrans":
        return Optional.of( keep( PipelineKind.TRANSFORMATION, body.get() ) );
      case "/addJob", "/registerJob":
        return Optional.of( keep( PipelineKind.JOB, body.get() ) );
      case "/prepareExec":
        return Optional.of( prepare( query.get( "id" ) ) );
      case "/startExec", "/startTrans", "/startJob":
        return Optional.of( start( query.get( "id" ) ) );
      case "/transStatus", "/jobStatus":
        return status( query.get( "id" ), "Y".equalsIgnoreCase( query.get( "xml" ) ) );
      case "/stopTrans", "/stopJob":
        return stop( query.get( "id" ) );
      case "/pauseTrans":
        return mine( query.get( "id" ) ).map( s -> result( WebResult.STRING_ERROR, NO_PAUSE, null ) );
      case "/removeTrans", "/removeJob", "/cleanupTrans":
        return forget( query.get( "id" ) );
      case "/addExport", "/registerPackage":
        logger.warn( "Refused a run sent with its resources to the server's own Carte by " + user.get() );
        return Optional.of( result( WebResult.STRING_ERROR, EXPORT_REFUSED, null ) );
      case "/runTrans", "/runJob", "/executeTrans", "/executeJob":
        logger.warn( "Refused " + p + " on the server's own Carte by " + user.get() + ": runs go to workers" );
        return Optional.of( result( WebResult.STRING_ERROR, DIRECT_REFUSED, null ) );
      default:
        return Optional.empty();
    }
  }

  private Answer keep( PipelineKind kind, String xml ) {
    Received received;
    try {
      received = read( kind, xml );
    } catch ( Exception e ) {
      return result( WebResult.STRING_ERROR, "The " + word( kind ) + " couldn't be read: " + e.getMessage(), null );
    }
    String id = UUID.randomUUID().toString();
    synchronized ( sent ) {
      sent.put( id, new Sent( kind, received.name, user.get(), clock.instant(), received.request.requestId( id ) ) );
    }
    return result( WebResult.STRING_OK, "The " + word( kind ) + " is ready to run on a worker.", id );
  }

  private Answer prepare( String id ) {
    Optional<Sent> s = mine( id );
    if ( s.isEmpty() ) {
      return result( WebResult.STRING_ERROR, UNKNOWN, id );
    }
    return result( WebResult.STRING_OK, "Ready.", id );
  }

  private Answer start( String id ) {
    Optional<Sent> found = mine( id );
    if ( found.isEmpty() ) {
      return result( WebResult.STRING_ERROR, UNKNOWN, id );
    }
    Sent s = found.get();
    synchronized ( s ) {
      if ( s.runId != null ) {
        return result( WebResult.STRING_OK, "It was started before.", id );
      }
      if ( clock.instant().isAfter( s.at.plus( KEPT ) ) ) {
        return result( WebResult.STRING_ERROR, "This " + word( s.kind ) + " was sent too long ago. Run it again.", id );
      }
      IPipelineRunService runs = service.get();
      if ( runs == null ) {
        return result( WebResult.STRING_ERROR, NO_SERVICE, id );
      }
      try {
        PipelineRun run = runs.submit( s.request.build() ).run();
        s.runId = run.id();
        s.request = null;
        logger.info( "The " + word( s.kind ) + " '" + s.name + "' from Spoon went to the run service as run " + run.id()
          + " for " + s.user );
        return result( WebResult.STRING_OK, "It runs on a worker: run " + run.id() + ".", id );
      } catch ( PipelineRunRefused e ) {
        return result( WebResult.STRING_ERROR, e.getMessage(), id );
      } catch ( IllegalArgumentException e ) {
        return result( WebResult.STRING_ERROR, "This " + word( s.kind ) + " can't run: " + e.getMessage(), id );
      }
    }
  }

  private Optional<Answer> status( String id, boolean xml ) {
    Optional<Sent> found = mine( id );
    if ( found.isEmpty() ) {
      return known( id ) ? Optional.of( notMine( xml ) ) : Optional.empty();
    }
    Sent s = found.get();
    Optional<PipelineRun> run = run( s );
    String description = run.map( r -> description( r.state() ) ).orElse( s.runId == null ? WAITING_TO_START : "Stopped" );
    String error = run.map( r -> r.state().hasEnded() && !r.succeeded() && r.reason() != null ? r.reason() : null )
      .orElse( s.runId == null ? null : "The run service no longer knows this run." );
    String log = run.filter( r -> r.state().hasEnded() ).map( r -> endLog( s, r ) ).orElse( "" );
    long errors = run.map( r -> r.state().hasEnded() && !r.succeeded() ? Math.max( 1L, r.errors() ) : r.errors() )
      .orElse( s.runId == null ? 0L : 1L );
    if ( !xml ) {
      StringBuilder text = new StringBuilder();
      text.append( s.name ).append( ": " ).append( description );
      run.ifPresent( r -> text.append( " (run " ).append( r.id() ).append( " on a worker)" ) );
      if ( error != null ) {
        text.append( "\n" ).append( error );
      }
      if ( !log.isEmpty() ) {
        text.append( "\n\n" ).append( log );
      }
      return Optional.of( new Answer( 200, TEXT, text.toString() ) );
    }
    Result result = new Result();
    result.setNrErrors( errors );
    result.setResult( errors == 0 );
    run.ifPresent( r -> result.setExitStatus( r.exitStatus() == null ? 0 : r.exitStatus() ) );
    int lines = log.isEmpty() ? 0 : log.split( "\n", -1 ).length;
    try {
      String packed = HttpUtil.encodeBase64ZippedString( log );
      if ( s.kind == PipelineKind.JOB ) {
        SlaveServerJobStatus status = new SlaveServerJobStatus( s.name, id, description );
        status.setErrorDescription( error );
        status.setLoggingString( packed );
        status.setFirstLoggingLineNr( 0 );
        status.setLastLoggingLineNr( lines );
        status.setLogDate( new Date( clock.millis() ) );
        status.setResult( result );
        return Optional.of( new Answer( 200, XML, XMLHandler.getXMLHeader() + status.getXML() ) );
      }
      SlaveServerTransStatus status = new SlaveServerTransStatus( s.name, id, description );
      status.setErrorDescription( error );
      status.setLoggingString( packed );
      status.setFirstLoggingLineNr( 0 );
      status.setLastLoggingLineNr( lines );
      status.setLogDate( new Date( clock.millis() ) );
      status.setResult( result );
      return Optional.of( new Answer( 200, XML, XMLHandler.getXMLHeader() + status.getXML() ) );
    } catch ( Exception e ) {
      logger.error( "Couldn't write the status of run " + s.runId, e );
      return Optional.of( new Answer( 500, TEXT, "The status couldn't be written." ) );
    }
  }

  /** Spoon only follows a run while Carte calls it running, so a run in the queue is "Initializing" too. */
  static final String WAITING_TO_START = "Initializing";

  static String description( PipelineRunState state ) {
    return switch ( state ) {
      case WAITING, PREPARING -> WAITING_TO_START;
      case RUNNING, STOPPING -> "Running";
      case PAUSED -> "Paused";
      case FINISHED -> "Finished";
      case STOPPED -> "Stopped";
      case FAILED, LOST, EXPIRED -> "Finished (with errors)";
    };
  }

  /** The log of an ended run, read and audited once, if the caller may see it. */
  private String endLog( Sent s, PipelineRun run ) {
    synchronized ( s ) {
      if ( s.endLog == null ) {
        IPipelineRunLogAccess rule = logAccess.get();
        IPipelineRunService runs = service.get();
        s.endLog = rule != null && runs != null && rule.openLog( run )
          ? String.join( "\n", runs.log( run.id(), MOST_LOG_LINES ) ) : "";
      }
      return s.endLog;
    }
  }

  private Optional<Answer> stop( String id ) {
    Optional<Sent> found = mine( id );
    if ( found.isEmpty() ) {
      return known( id ) ? Optional.of( result( WebResult.STRING_ERROR, UNKNOWN, id ) ) : Optional.empty();
    }
    Sent s = found.get();
    synchronized ( s ) {
      if ( s.runId == null ) {
        forgetNow( id );
        return Optional.of( result( WebResult.STRING_OK, "It hadn't started, and won't.", id ) );
      }
    }
    IPipelineRunService runs = service.get();
    Optional<PipelineRun> run = run( s );
    if ( runs == null || run.isEmpty() || run.get().state().hasEnded() ) {
      return Optional.of( result( WebResult.STRING_OK, "The run has already ended.", id ) );
    }
    runs.control( s.runId, PipelineRunControl.STOP );
    logger.info( "Run " + s.runId + " was stopped from Spoon by " + user.get() );
    return Optional.of( result( WebResult.STRING_OK, "The run on the worker is stopping.", id ) );
  }

  private Optional<Answer> forget( String id ) {
    Optional<Sent> found = mine( id );
    if ( found.isEmpty() ) {
      return known( id ) ? Optional.of( result( WebResult.STRING_ERROR, UNKNOWN, id ) ) : Optional.empty();
    }
    forgetNow( id );
    return Optional.of( result( WebResult.STRING_OK, "Removed from this list. A run that is going goes on.", id ) );
  }

  private void forgetNow( String id ) {
    synchronized ( sent ) {
      sent.remove( id );
    }
  }

  /** What the current user sent under this id. */
  private Optional<Sent> mine( String id ) {
    if ( id == null ) {
      return Optional.empty();
    }
    Sent s;
    synchronized ( sent ) {
      s = sent.get( id );
    }
    String who = user.get();
    return s != null && who != null && who.equals( s.user ) ? Optional.of( s ) : Optional.empty();
  }

  /** Whether somebody sent something under this id, so Carte mustn't be asked about it. */
  private boolean known( String id ) {
    synchronized ( sent ) {
      return id != null && sent.containsKey( id );
    }
  }

  private Optional<PipelineRun> run( Sent s ) {
    IPipelineRunService runs = service.get();
    if ( s.runId == null || runs == null ) {
      return Optional.empty();
    }
    return runs.get( s.runId ).filter( access::mayUse );
  }

  private static Answer notMine( boolean xml ) {
    return xml ? result( WebResult.STRING_ERROR, UNKNOWN, null ) : new Answer( 404, TEXT, UNKNOWN );
  }

  private static Answer result( String result, String message, String id ) {
    return new Answer( 200, XML, XMLHandler.getXMLHeader() + new WebResult( result, message, id ).getXML() );
  }

  private static String word( PipelineKind kind ) {
    return kind == PipelineKind.JOB ? "job" : "transformation";
  }

  /** The pipeline and its run settings, read from what Spoon sent; anything else in there, such as a repository login, is left alone. */
  record Received( String name, PipelineRunRequest.Builder request ) {
  }

  static Received read( PipelineKind kind, String xml ) throws Exception {
    if ( xml == null || xml.isBlank() ) {
      throw new IllegalArgumentException( "nothing was sent" );
    }
    boolean job = kind == PipelineKind.JOB;
    Document document = XMLHandler.loadXMLString( xml );
    Node config = XMLHandler.getSubNode( document, job ? "job_configuration" : "transformation_configuration" );
    if ( config == null ) {
      throw new IllegalArgumentException( "it isn't a " + ( job ? "job" : "transformation" ) + " configuration" );
    }
    Node pipeline = XMLHandler.getSubNode( config, job ? "job" : "transformation" );
    Node execution = XMLHandler.getSubNode( config, job ? "job_execution_configuration"
      : "transformation_execution_configuration" );
    if ( pipeline == null ) {
      throw new IllegalArgumentException( "the " + ( job ? "job" : "transformation" ) + " is missing" );
    }
    Node info = job ? pipeline : XMLHandler.getSubNode( pipeline, "info" );
    String name = info == null ? null : XMLHandler.getTagValue( info, "name" );
    String directory = info == null ? null : XMLHandler.getTagValue( info, "directory" );
    String path = name != null && directory != null && directory.startsWith( "/" )
      ? ( directory.endsWith( "/" ) ? directory : directory + "/" ) + name + ( job ? ".kjb" : ".ktr" ) : null;

    PipelineRunRequest.Builder request = PipelineRunRequest.ofContent( kind, text( pipeline ), path, PipelineRunOrigin.SPOON );
    if ( execution != null ) {
      request.parameters( pairs( execution, "parameters", "parameter", false ) );
      request.variables( pairs( execution, "variables", "variable", true ) );
      request.arguments( new ArrayList<>( pairs( execution, "arguments", "argument", false ).values() ) );
      String level = XMLHandler.getTagValue( execution, "log_level" );
      if ( level != null && !level.isBlank() ) {
        request.logLevel( level );
      }
      request.safeMode( "Y".equalsIgnoreCase( XMLHandler.getTagValue( execution, "safe_mode" ) ) );
      request.gatherMetrics( "Y".equalsIgnoreCase( XMLHandler.getTagValue( execution, "gather_metrics" ) ) );
      String startEntry = job ? XMLHandler.getTagValue( execution, "start_copy_name" ) : null;
      if ( startEntry != null && !startEntry.isBlank() ) {
        request.startEntry( startEntry );
      }
    }
    return new Received( name == null ? word( kind ) : name, request );
  }

  /**
   * Name and value pairs, in their order, without empty names. Spoon also sends its own {@code Internal.*} variables,
   * which describe where it runs; the worker sets its own.
   */
  private static Map<String, String> pairs( Node parent, String listTag, String itemTag, boolean variables ) {
    Map<String, String> values = new LinkedHashMap<>();
    Node list = XMLHandler.getSubNode( parent, listTag );
    if ( list == null ) {
      return values;
    }
    int count = XMLHandler.countNodes( list, itemTag );
    for ( int i = 0; i < count; i++ ) {
      Node item = XMLHandler.getSubNodeByNr( list, itemTag, i );
      String name = XMLHandler.getTagValue( item, "name" );
      String value = XMLHandler.getTagValue( item, "value" );
      if ( name == null || name.isBlank() || variables && name.startsWith( "Internal." ) ) {
        continue;
      }
      values.put( name, value == null ? "" : value );
    }
    return values;
  }

  private static String text( Node node ) throws Exception {
    TransformerFactory factory = TransformerFactory.newInstance();
    factory.setAttribute( javax.xml.XMLConstants.ACCESS_EXTERNAL_DTD, "" );
    factory.setAttribute( javax.xml.XMLConstants.ACCESS_EXTERNAL_STYLESHEET, "" );
    Transformer transformer = factory.newTransformer();
    transformer.setOutputProperty( OutputKeys.OMIT_XML_DECLARATION, "no" );
    transformer.setOutputProperty( OutputKeys.ENCODING, "UTF-8" );
    StringWriter out = new StringWriter();
    transformer.transform( new DOMSource( node ), new StreamResult( out ) );
    return out.toString();
  }
}
