/*! ******************************************************************************
 *
 * Pentaho
 *
 * Copyright (C) 2024 - 2026 by Pentaho Canada Inc. : http://www.pentaho.com
 *
 * Use of this software is governed by the Business Source License included
 * in the LICENSE.TXT file.
 *
 * Change Date: 2030-06-15
 ******************************************************************************/

package org.pentaho.platform.web.http.api.resources;

import com.fasterxml.jackson.databind.JsonNode;
import jakarta.ws.rs.core.Response;
import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.pentaho.platform.api.scheduler2.IJob;
import org.pentaho.platform.api.scheduler2.IJobScheduleParam;
import org.pentaho.platform.api.scheduler2.IJobScheduleRequest;
import org.pentaho.platform.api.scheduler2.IJobTrigger;
import org.pentaho.platform.api.scheduler2.IScheduler;
import org.pentaho.platform.api.scheduler2.ISchedulerResource;
import org.pentaho.platform.api.scheduler2.ISimpleJobTrigger;
import org.pentaho.platform.api.scheduler2.JobState;

import java.io.Serializable;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TimeZone;

/**
 * Saves schedules whose output goes to a cloud connection (CWBA-377).
 *
 * <p>The scheduler plugin sends any output path that isn't a repository folder to a fallback (the owner's
 * home), when a schedule is saved and at each run, so a {@code cloud:} target can't go through it as it is.
 * The plugin still builds the job (parameters, lineage, action, owner) from the request, but as a temporary
 * job that can never fire: its output is the owner's home folder and its trigger is far in the future. Its
 * copy then gets the request's real trigger and a {@link CloudOutputStreamProvider}, through
 * {@link IScheduler#createJob(String, String, Map, IJobTrigger, org.pentaho.platform.api.scheduler2.IBackgroundExecutionStreamProvider)},
 * which keeps the provider as it is.</p>
 *
 * <p>It fails closed: if the copy can't be made, the temporary job is removed; if the temporary job can't be
 * removed, neither can the copy stay. An edit makes the new schedule first and removes the old one last,
 * so a failed edit leaves the old schedule as it was; a paused schedule stays paused.</p>
 */
public class CloudSchedules {
  private static final Log logger = LogFactory.getLog( CloudSchedules.class );
  static final String ACTION_USER = "ActionAdapterQuartzJob-ActionUser";
  static final String ACTION_ID = "ActionAdapterQuartzJob-ActionId";
  /** Marks the plugin's temporary job, so one left by a server that stopped mid-save can be removed. */
  static final String TEMPORARY = "helix-cloud-temporary";
  /**
   * When the temporary job was made (milliseconds since 1970). Servers that share one schedule store remove only
   * leftovers older than {@link #LEFTOVER_AGE}, so a server starting up doesn't remove the temporary job of a save
   * another server is making right now (CWBA-605).
   */
  static final String TEMPORARY_SINCE = "helix-cloud-temporary-since";
  /** A temporary job lives for the seconds a save takes; one this old was left by a server that stopped. */
  static final java.time.Duration LEFTOVER_AGE = java.time.Duration.ofHours( 1 );
  /** The temporary job's start: it must never fire. */
  static final Date NEVER = Date.from( ZonedDateTime.of( 2999, 1, 1, 0, 0, 0, 0, ZoneId.of( "UTC" ) ).toInstant() );

  /** A schedule that can't be saved, with the sentence saying why and the status to answer. */
  public static final class Refused extends Exception {
    private final int status;

    public Refused( int status, String message ) {
      super( message );
      this.status = status;
    }

    public int status() {
      return status;
    }
  }

  private final IScheduler scheduler;

  public CloudSchedules( IScheduler scheduler ) {
    this.scheduler = scheduler;
  }

  /**
   * Saves a schedule whose output goes to {@code cloud:<connectionId>/<folder>}.
   *
   * @param request   the schedule request, as the console sends it
   * @param owner     who it runs as (already checked by the filter)
   * @param ownerHome the owner's home folder, a repository folder the plugin accepts
   * @param replacing the schedule an edit replaces, or null for a new one
   * @return the new schedule's id
   */
  public String save( JsonNode request, String owner, String ownerHome, String connectionId, String folder, IJob replacing )
    throws Refused {
    // the output's options: the request's own; when it says nothing, an edit keeps the schedule's and a
    // new schedule never overwrites (losing a file is worse than a failed run)
    Boolean requested = overwriteOf( request );
    String requestedFormat = dateFormatOf( request );
    Object kept = replacing != null && replacing.getJobParams() != null
      ? replacing.getJobParams().get( IScheduler.RESERVEDMAPKEY_STREAMPROVIDER ) : null;
    Boolean overwrite = requested != null ? requested
      : kept instanceof RepositoryFileStreamProvider old ? !old.autoCreateUniqueFilename() : Boolean.FALSE;
    String dateFormat = requestedFormat != null ? requestedFormat
      : kept instanceof RepositoryFileStreamProvider old && old.getAppendDateFormat() != null ? old.getAppendDateFormat() : "";
    return save( request, owner, ownerHome, replacing,
      ( temp, trigger ) -> copy( temp, owner, null, trigger, connectionId, folder, overwrite, dateFormat ) );
  }

  /**
   * Saves a schedule whose output is a table of a connector connection (CWBA-729), as {@link #save(JsonNode, String,
   * String, String, String, IJob)} saves one for a cloud connection.
   */
  public String saveConnector( JsonNode request, String owner, String ownerHome, ConnectorOutputStreamProvider.Target target,
                               IJob replacing ) throws Refused {
    return save( request, owner, ownerHome, replacing, ( temp, trigger ) -> copyToConnector( temp, owner, null, trigger, target ) );
  }

  /** Makes the real schedule from the plugin's temporary job, with the request's trigger; answers its id. */
  @FunctionalInterface
  interface Copier {
    String copy( IJob temporary, IJobTrigger trigger ) throws Exception;
  }

  private String save( JsonNode request, String owner, String ownerHome, IJob replacing, Copier copier ) throws Refused {
    IJobTrigger trigger = trigger( request );
    String temp = createTemporary( request, owner, ownerHome );
    String copy;
    try {
      copy = copier.copy( scheduler.getJob( temp ), trigger );
    } catch ( Refused e ) {
      removeOrLog( temp, "temporary" );
      throw e;
    } catch ( Exception e ) {
      removeOrLog( temp, "temporary" );
      throw new Refused( 500, "The scheduler couldn't save it: " + e.getMessage() );
    }
    try {
      scheduler.removeJob( temp );
    } catch ( Exception e ) {
      removeOrLog( copy, "new" );
      logger.error( "Couldn't remove the temporary job " + temp + "; removed its copy " + copy + " too", e );
      throw new Refused( 500, "The scheduler couldn't save it: a temporary job couldn't be removed." );
    }
    if ( replacing != null ) {
      try {
        if ( replacing.getState() == JobState.PAUSED ) {
          scheduler.pauseJob( copy );
        }
        scheduler.removeJob( replacing.getJobId() );
      } catch ( Exception e ) {
        // the old one stays as it was: the new one goes
        removeOrLog( copy, "new" );
        throw new Refused( 500, "The schedule wasn't changed: " + e.getMessage() );
      }
    }
    return copy;
  }

  /**
   * Copies {@code job} to run as {@code owner}, with {@code trigger}, writing to the cloud target, and
   * returns the copy's id. The original stays; the caller removes it. {@code ownerHome}, when given, is the
   * owner's home folder, which the copy names as its (never written) repository path.
   */
  public String copy( IJob job, String owner, String ownerHome, IJobTrigger trigger, String connectionId, String folder )
    throws Refused, Exception {
    return copy( job, owner, ownerHome, trigger, connectionId, folder, null, null );
  }

  /**
   * As {@link #copy(IJob, String, String, IJobTrigger, String, String)}, with the output's overwrite setting
   * and timestamp format given (null: the job's own). A new schedule's come from its request: the temporary
   * job can't carry them (the request API has no setters for them).
   */
  public String copy( IJob job, String owner, String ownerHome, IJobTrigger trigger, String connectionId, String folder,
                      Boolean overwrite, String appendDateFormat ) throws Refused, Exception {
    Map<String, Serializable> params = paramsOf( job, owner, "a cloud connection" );
    RepositoryFileStreamProvider repo = (RepositoryFileStreamProvider) params.remove( IScheduler.RESERVEDMAPKEY_STREAMPROVIDER );
    Serializable actionId = params.get( ACTION_ID );
    String path = pathOf( repo, ownerHome );
    boolean unique = overwrite != null ? !overwrite : repo.autoCreateUniqueFilename();
    String dateFormat = overwrite != null || appendDateFormat != null ? appendDateFormat : repo.getAppendDateFormat();
    CloudOutputStreamProvider cloud = new CloudOutputStreamProvider( repo.getInputFilePath(), path,
      unique, dateFormat == null || dateFormat.isBlank() ? null : dateFormat, connectionId, folder, job.getJobName() );
    Map<String, Object> asObjects = new HashMap<>( params );
    IJob created = scheduler.createJob( job.getJobName(), actionId.toString(), asObjects, trigger, cloud );
    return created.getJobId();
  }

  /**
   * Copies {@code job} to run as {@code owner}, with {@code trigger}, writing its rows to a connector table (CWBA-729),
   * and returns the copy's id. The original stays; the caller removes it.
   */
  public String copyToConnector( IJob job, String owner, String ownerHome, IJobTrigger trigger,
                                 ConnectorOutputStreamProvider.Target target ) throws Refused, Exception {
    Map<String, Serializable> params = paramsOf( job, owner, "a connector table" );
    RepositoryFileStreamProvider repo = (RepositoryFileStreamProvider) params.remove( IScheduler.RESERVEDMAPKEY_STREAMPROVIDER );
    Serializable actionId = params.get( ACTION_ID );
    ConnectorOutputStreamProvider connector = new ConnectorOutputStreamProvider( repo.getInputFilePath(),
      pathOf( repo, ownerHome ), target.connectionId(), target.table(), target.mode(), job.getJobName() );
    IJob created = scheduler.createJob( job.getJobName(), actionId.toString(), new HashMap<>( params ), trigger, connector );
    return created.getJobId();
  }

  /**
   * A job's parameters for its copy, to run as {@code owner}: the stream provider (a repository one, which the copy
   * replaces) stays in them; the temporary job's marks don't.
   */
  private static Map<String, Serializable> paramsOf( IJob job, String owner, String what ) throws Refused {
    Map<String, Serializable> params = new HashMap<>();
    if ( job.getJobParams() != null ) {
      job.getJobParams().forEach( ( k, v ) -> {
        if ( v instanceof Serializable s ) {
          params.put( k, s );
        }
      } );
    }
    if ( !( params.get( IScheduler.RESERVEDMAPKEY_STREAMPROVIDER ) instanceof RepositoryFileStreamProvider ) ) {
      throw new Refused( 400, "This schedule has no output to send to " + what + "." );
    }
    Serializable actionId = params.get( ACTION_ID );
    if ( actionId == null || actionId.toString().isBlank() ) {
      throw new Refused( 400, "Output from this kind of content can't be sent to " + what + "." );
    }
    params.put( ACTION_USER, owner );
    params.remove( TEMPORARY );
    params.remove( TEMPORARY_SINCE );
    return params;
  }

  /** The output path the copy names (never written): the job's, or its name in {@code ownerHome} when given. */
  private static String pathOf( RepositoryFileStreamProvider repo, String ownerHome ) {
    String path = repo.getOutputFilePath();
    if ( ownerHome != null && path != null ) {
      path = ownerHome + path.substring( path.lastIndexOf( '/' ) );
    }
    return path;
  }

  /** The plugin builds a job from the request that can never fire, writing (never) to the owner's home. */
  private String createTemporary( JsonNode request, String owner, String ownerHome ) throws Refused {
    IJobScheduleRequest temp = scheduler.createJobScheduleRequest();
    temp.setJobName( text( request, "jobName" ) );
    temp.setInputFile( text( request, "inputFile" ) );
    temp.setOutputFile( ownerHome );
    if ( request.hasNonNull( "actionClass" ) ) {
      temp.setActionClass( text( request, "actionClass" ) );
    }
    if ( request.hasNonNull( "timeZone" ) ) {
      temp.setTimeZone( text( request, "timeZone" ) );
    }
    List<IJobScheduleParam> params = new ArrayList<>();
    for ( JsonNode p : request.path( "jobParameters" ) ) {
      String name = p.path( "name" ).asText( "" );
      if ( name.isEmpty() || ACTION_USER.equals( name ) ) {
        continue;
      }
      List<String> values = new ArrayList<>();
      JsonNode v = p.get( "stringValue" );
      if ( v != null && v.isArray() ) {
        v.forEach( x -> values.add( x.asText() ) );
      } else if ( v != null && !v.isNull() ) {
        values.add( v.asText() );
      }
      params.add( ScheduleOwnerResource.param( scheduler, name, p.path( "type" ).asText( "string" ), values ) );
    }
    params.add( ScheduleOwnerResource.param( scheduler, ACTION_USER, "string", List.of( owner ) ) );
    params.add( ScheduleOwnerResource.param( scheduler, TEMPORARY, "string", List.of( "true" ) ) );
    params.add( ScheduleOwnerResource.param( scheduler, TEMPORARY_SINCE, "string",
      List.of( String.valueOf( System.currentTimeMillis() ) ) ) );
    temp.setJobParameters( params );
    if ( request.path( "pdiParameters" ).isObject() ) {
      Map<String, String> pdi = new HashMap<>();
      request.path( "pdiParameters" ).fields().forEachRemaining( e -> pdi.put( e.getKey(), e.getValue().asText() ) );
      temp.setPdiParameters( pdi );
    }
    // never fires (starts in 2999); a simple trigger keeps the request's own repeat and uiPassParam, so the
    // plugin judges it as it would the same request for the repository (it reads a missing uiPassParam as
    // repeating); a cron schedule's trigger is built and checked here instead
    JsonNode simple = request.get( "simpleJobTrigger" );
    ISimpleJobTrigger never;
    if ( simple != null && simple.isObject() ) {
      never = scheduler.createSimpleJobTrigger( NEVER, null, simple.path( "repeatCount" ).asInt( 0 ),
        simple.path( "repeatInterval" ).asLong( 0 ) );
      if ( simple.hasNonNull( "uiPassParam" ) ) {
        never.setUiPassParam( simple.path( "uiPassParam" ).asText() );
      }
    } else {
      never = scheduler.createSimpleJobTrigger( NEVER, null, 0, 0 );
      never.setUiPassParam( "RUN_ONCE" );
    }
    temp.setSimpleJobTrigger( never );
    ISchedulerResource resource = scheduler.createSchedulerResource();
    Object answer;
    try {
      answer = resource.createJob( temp );
    } catch ( Exception e ) {
      throw new Refused( 500, "The scheduler couldn't save it: " + e.getMessage() );
    }
    if ( answer instanceof Response r ) {
      if ( r.getStatus() >= 300 ) {
        throw new Refused( r.getStatus(), String.valueOf( r.getEntity() ) );
      }
      answer = r.getEntity();
    }
    if ( answer instanceof IJob j ) {
      return j.getJobId();
    }
    if ( answer == null || answer.toString().isBlank() ) {
      throw new Refused( 500, "The scheduler didn't say which schedule it made." );
    }
    return answer.toString();
  }

  /**
   * The request's trigger, built here: a simple trigger (once, minutes, hours, daily) or a cron trigger
   * (weekly, monthly, cron), as the console sends them. Other kinds are refused for cloud output.
   */
  IJobTrigger trigger( JsonNode request ) throws Refused {
    String zone = request.hasNonNull( "timeZone" ) ? text( request, "timeZone" ) : TimeZone.getDefault().getID();
    JsonNode simple = request.get( "simpleJobTrigger" );
    JsonNode cron = request.get( "cronJobTrigger" );
    IJobTrigger trigger;
    JsonNode source;
    if ( simple != null && simple.isObject() ) {
      source = simple;
      ISimpleJobTrigger s = scheduler.createSimpleJobTrigger( start( simple, zone ), end( simple, zone ),
        simple.path( "repeatCount" ).asInt( 0 ), simple.path( "repeatInterval" ).asLong( 0 ) );
      trigger = s;
    } else if ( cron != null && cron.isObject() && !cron.path( "cronString" ).asText( "" ).isBlank() ) {
      source = cron;
      trigger = scheduler.createComplexTrigger( cron.path( "cronString" ).asText() );
      trigger.setStartTime( start( cron, zone ) );
      trigger.setEndTime( end( cron, zone ) );
    } else if ( ( simple == null || simple.isNull() ) && ( cron == null || cron.isNull() ) && !request.hasNonNull( "complexJobTrigger" ) ) {
      // no trigger: Run in background, which the scheduler runs now
      source = request;
      trigger = scheduler.createSimpleJobTrigger( new Date(), null, 0, 0 );
      trigger.setUiPassParam( "RUN_ONCE" );
    } else {
      throw new Refused( 400, "Output to a cloud connection or a connector table needs a schedule that runs once, repeats, or follows a cron expression." );
    }
    if ( source != request && source.hasNonNull( "uiPassParam" ) ) {
      trigger.setUiPassParam( source.path( "uiPassParam" ).asText() );
    }
    trigger.setTimeZone( zone );
    return trigger;
  }

  /**
   * Whether the request lets the output replace an object of the same name, read as the scheduler plugin
   * reads it for the repository: only a job parameter "autoCreateUniqueFilename" of type "boolean" counts
   * (overwrite is its opposite; top-level request fields are ignored by the plugin, and so here). Null when
   * the request doesn't say.
   */
  static Boolean overwriteOf( JsonNode request ) {
    String unique = typedParameter( request, "autoCreateUniqueFilename", "boolean" );
    return unique == null ? null : !Boolean.parseBoolean( unique );
  }

  /** The request's timestamp format, as the plugin reads it: a "string" job parameter "appendDateFormat"; null when none. */
  static String dateFormatOf( JsonNode request ) {
    return typedParameter( request, "appendDateFormat", "string" );
  }

  private static String typedParameter( JsonNode request, String name, String type ) {
    for ( JsonNode p : request.path( "jobParameters" ) ) {
      if ( name.equals( p.path( "name" ).asText() ) && type.equals( p.path( "type" ).asText() ) ) {
        JsonNode v = p.get( "stringValue" );
        return v != null && v.isArray() && v.size() > 0 ? v.get( 0 ).asText() : v != null && !v.isNull() ? v.asText() : null;
      }
    }
    return null;
  }

  /** startTime (ISO), else startYear (since 1900), startMonth (0-11), startDay, startHour, startMin in the zone; else now. */
  static Date start( JsonNode t, String zone ) throws Refused {
    if ( t.hasNonNull( "startTime" ) ) {
      return instant( t.path( "startTime" ).asText(), zone );
    }
    if ( t.path( "startYear" ).asInt( -1 ) >= 0 && t.path( "startMonth" ).asInt( -1 ) >= 0 && t.path( "startDay" ).asInt( -1 ) > 0 ) {
      LocalDateTime local = LocalDateTime.of( t.path( "startYear" ).asInt() + 1900, t.path( "startMonth" ).asInt() + 1,
        t.path( "startDay" ).asInt(), Math.max( t.path( "startHour" ).asInt( 0 ), 0 ), Math.max( t.path( "startMin" ).asInt( 0 ), 0 ) );
      return Date.from( local.atZone( ZoneId.of( zone ) ).toInstant() );
    }
    return new Date();
  }

  static Date end( JsonNode t, String zone ) throws Refused {
    return t.hasNonNull( "endTime" ) && !t.path( "endTime" ).asText().isBlank() ? instant( t.path( "endTime" ).asText(), zone ) : null;
  }

  static Date instant( String text, String zone ) throws Refused {
    try {
      return Date.from( OffsetDateTime.parse( text ).toInstant() );
    } catch ( DateTimeParseException e ) {
      try {
        return Date.from( LocalDateTime.parse( text ).atZone( ZoneId.of( zone ) ).toInstant() );
      } catch ( DateTimeParseException e2 ) {
        throw new Refused( 400, "The schedule's time \"" + text + "\" isn't one the server can read." );
      }
    }
  }

  /**
   * Removes temporary jobs a server left when it stopped between making one and removing it (they never
   * fire, but would show in the schedule list); says how many. Only those older than {@link #LEFTOVER_AGE}: with
   * several servers on one schedule store, a younger one belongs to a save in progress on another server.
   */
  public int removeLeftovers() {
    return removeLeftovers( System.currentTimeMillis() );
  }

  int removeLeftovers( long now ) {
    int removed = 0;
    try {
      List<IJob> left = scheduler.getJobs( job -> job.getJobParams() != null
        && "true".equals( String.valueOf( job.getJobParams().get( TEMPORARY ) ) )
        && isLeftover( job.getJobParams().get( TEMPORARY_SINCE ), now ) );
      for ( IJob job : left == null ? List.<IJob>of() : left ) {
        try {
          scheduler.removeJob( job.getJobId() );
          removed++;
          logger.warn( "Removed a temporary job left by an interrupted cloud schedule save: " + job.getJobId() );
        } catch ( Exception e ) {
          logger.warn( "Couldn't remove the leftover temporary job " + job.getJobId() + ": " + e.getMessage() );
        }
      }
    } catch ( Exception e ) {
      logger.warn( "Couldn't look for leftover temporary jobs: " + e.getMessage() );
    }
    return removed;
  }

  /** No time (made before CWBA-605) or an unreadable one counts as left over, as all temporary jobs did before. */
  static boolean isLeftover( Object since, long now ) {
    if ( since == null ) {
      return true;
    }
    String text = String.valueOf( since instanceof List<?> list && list.size() == 1 ? list.get( 0 ) : since ).trim();
    try {
      return now - Long.parseLong( text ) >= LEFTOVER_AGE.toMillis();
    } catch ( NumberFormatException e ) {
      return true;
    }
  }

  private void removeOrLog( String jobId, String what ) {
    try {
      scheduler.removeJob( jobId );
    } catch ( Exception e ) {
      logger.error( "Couldn't remove the " + what + " job " + jobId + " after a failed cloud schedule", e );
    }
  }

  private static String text( JsonNode node, String field ) {
    JsonNode v = node.get( field );
    return v == null || v.isNull() ? null : v.asText();
  }
}
