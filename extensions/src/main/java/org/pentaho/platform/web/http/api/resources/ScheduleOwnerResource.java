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

package org.pentaho.platform.web.http.api.resources;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.pentaho.platform.api.scheduler2.IBlockoutManager;
import org.pentaho.platform.api.scheduler2.IComplexJobTrigger;
import org.pentaho.platform.api.scheduler2.ICronJobTrigger;
import org.pentaho.platform.api.scheduler2.IJob;
import org.pentaho.platform.api.scheduler2.IJobRequest;
import org.pentaho.platform.api.scheduler2.IJobScheduleParam;
import org.pentaho.platform.api.scheduler2.IJobScheduleRequest;
import org.pentaho.platform.api.scheduler2.IJobTrigger;
import org.pentaho.platform.api.scheduler2.IScheduler;
import org.pentaho.platform.api.scheduler2.ISchedulerResource;
import org.pentaho.platform.api.scheduler2.ISimpleJobTrigger;
import org.pentaho.platform.engine.core.system.PentahoSystem;
import org.pentaho.platform.web.http.filters.ScheduleOutputFolderFilter;

import java.io.IOException;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Changes who schedules run as (CWBA-373): {@code POST /api/helix/schedules/owner
 * {"jobIds":[…],"owner":"tiffany"}}, administrators only (Administer Security), else 403.
 * <p>
 * The scheduler keys a job by its owner and keeps the old owner when a job is updated, so a schedule
 * changes owner by being created again as the new owner, with everything else as it was (content,
 * trigger, parameters, output, lineage), through the scheduler's own resource, and the old one removed.
 * The new owner must exist and be able to write to the schedule's output folder; otherwise that job
 * is left as it is and its answer says why. Each change is logged with who made it, the old owner and
 * the new one.
 * <p>
 * Answers {@code {"results":[{"jobId","ok","newJobId"|"problem"}]}}, one per job, in order.
 */
@Path( "/helix/schedules" )
public class ScheduleOwnerResource extends AbstractJaxRSResource {

  private static final Log logger = LogFactory.getLog( ScheduleOwnerResource.class );
  private static final ObjectMapper JSON = new ObjectMapper();
  static final String ACTION_USER = IScheduler.RESERVEDMAPKEY_ACTIONUSER;
  static final String INPUT_FILE = IScheduler.RESERVEDMAPKEY_STREAMPROVIDER_INPUTFILE;
  /** PDI's run parameters, a map of its own in the job. */
  static final String RUN_PARAMETERS = "parameters";

  /** What the resource asks the platform; the filter's answers for users and folders. */
  interface Platform {
    String currentUser();

    boolean isAdministrator();

    boolean userExists( String user );

    ScheduleOutputFolderFilter.Folder folder( String path, String user );

    IScheduler scheduler();

    /** May `user` create content at all? */
    default boolean canCreateContent( String user ) {
      return true;
    }

    /** The cloud output provider (CWBA-377); null when this server has none. */
    default org.pentaho.platform.api.scheduler2.ICloudOutputTarget cloudOutput() {
      return null;
    }

    /** The connector table target (CWBA-729); null when this server has none. */
    default org.pentaho.platform.api.scheduler2.IConnectorRowTarget connectorOutput() {
      return null;
    }

    default String home( String user ) {
      return "/home/" + user;
    }
  }

  private final Platform platform;

  public ScheduleOwnerResource() {
    this( new PentahoPlatform() );
  }

  ScheduleOwnerResource( Platform platform ) {
    this.platform = platform;
  }

  @POST
  @Path( "/owner" )
  @Consumes( MediaType.APPLICATION_JSON )
  @Produces( MediaType.APPLICATION_JSON )
  public Response changeOwner( String body ) {
    if ( !platform.isAdministrator() ) {
      return Response.status( Response.Status.FORBIDDEN ).type( MediaType.TEXT_PLAIN )
        .entity( "Only an administrator can change who a schedule runs as." ).build();
    }
    JsonNode in;
    try {
      in = JSON.readTree( body == null ? "" : body );
    } catch ( IOException e ) {
      return Response.status( Response.Status.BAD_REQUEST ).build();
    }
    String owner = in == null ? "" : in.path( "owner" ).asText( "" ).trim();
    if ( in == null || owner.isEmpty() || !in.path( "jobIds" ).isArray() || in.path( "jobIds" ).isEmpty() ) {
      return Response.status( Response.Status.BAD_REQUEST ).type( MediaType.TEXT_PLAIN )
        .entity( "Name the schedules (jobIds) and the new owner." ).build();
    }
    if ( !platform.userExists( owner ) ) {
      return Response.status( Response.Status.BAD_REQUEST ).type( MediaType.TEXT_PLAIN )
        .entity( "There is no user " + owner + "." ).build();
    }
    ObjectNode out = JSON.createObjectNode();
    ArrayNode results = out.putArray( "results" );
    for ( JsonNode id : in.path( "jobIds" ) ) {
      ObjectNode r = results.addObject();
      String jobId = id.asText();
      r.put( "jobId", jobId );
      try {
        String newId = changeOwner( jobId, owner );
        r.put( "ok", true );
        r.put( "newJobId", newId );
      } catch ( Refused e ) {
        r.put( "ok", false );
        r.put( "problem", e.getMessage() );
      } catch ( Exception e ) {
        logger.error( "Changing the owner of schedule " + jobId + " to " + owner + " failed", e );
        r.put( "ok", false );
        r.put( "problem", "The scheduler couldn't change it: " + e.getMessage() );
      }
    }
    return Response.ok( out.toString(), MediaType.APPLICATION_JSON ).build();
  }

  /** A job left as it was, and why. */
  static final class Refused extends Exception {
    Refused( String message ) {
      super( message );
    }
  }

  /** Re-creates the job as `owner` and removes the old one; the new job's id. */
  String changeOwner( String jobId, String owner ) throws Exception {
    IScheduler scheduler = platform.scheduler();
    IJob job = scheduler.getJob( jobId );
    if ( job == null ) {
      throw new Refused( "There is no schedule " + jobId + "." );
    }
    String from = job.getUserName();
    if ( owner.equals( from ) ) {
      return jobId;
    }
    // CWBA-377: a schedule whose output goes to a cloud connection is copied with it, checked for the new owner
    Object provider = job.getJobParams() == null ? null : job.getJobParams().get( IScheduler.RESERVEDMAPKEY_STREAMPROVIDER );
    if ( provider instanceof CloudOutputStreamProvider cloud ) {
      return changeCloudOwner( scheduler, job, cloud, from, owner );
    }
    // CWBA-729: one whose rows go to a connector table likewise, checked for the new owner
    if ( provider instanceof ConnectorOutputStreamProvider connector ) {
      return changeConnectorOwner( scheduler, job, connector, from, owner );
    }
    IJobScheduleRequest request = requestFor( job, scheduler, owner );

    String folder = outputFolder( request.getOutputFile() );
    if ( folder != null ) {
      ScheduleOutputFolderFilter.Folder state = platform.folder( folder, owner );
      if ( state == ScheduleOutputFolderFilter.Folder.MISSING && platform.folder( folder, null ) != ScheduleOutputFolderFilter.Folder.MISSING ) {
        // there, but the new owner can't see it (another user's home): a folder they can't write to
        state = ScheduleOutputFolderFilter.Folder.READ_ONLY;
      }
      if ( state != ScheduleOutputFolderFilter.Folder.WRITABLE ) {
        throw new Refused( state == ScheduleOutputFolderFilter.Folder.MISSING
          ? "Its output folder " + folder + " doesn't exist."
          : state == ScheduleOutputFolderFilter.Folder.CANT_CREATE
            ? owner + " isn't allowed to create content, so the schedule couldn't save its output: choose someone who is."
          : owner + " can't save output in " + folder + ": choose a folder they can write to first." );
      }
    }

    ISchedulerResource resource = scheduler.createSchedulerResource();
    Object created = resource.createJob( request );
    String newId = createdId( created );
    IJobRequest old = scheduler.createJobRequest();
    old.setJobId( jobId );
    resource.removeJob( old );
    logger.info( "Audit: " + platform.currentUser() + " changed the owner of schedule \""
      + ScheduleOutputFolderFilter.clean( job.getJobName() ) + "\" (" + ScheduleOutputFolderFilter.clean( jobId )
      + ") from " + from + " to " + owner + "; it is now " + ScheduleOutputFolderFilter.clean( newId ) );
    return newId;
  }

  private String changeConnectorOwner( IScheduler scheduler, IJob job, ConnectorOutputStreamProvider connector, String from,
                                      String owner ) throws Exception {
    org.pentaho.platform.api.scheduler2.IConnectorRowTarget target = platform.connectorOutput();
    if ( target == null ) {
      throw new Refused( "Writing report rows to a connector table isn't available on this server." );
    }
    org.pentaho.platform.api.scheduler2.IConnectorRowTarget.Check check =
      target.check( connector.getConnectionId(), connector.getTable(), connector.getMode(), owner );
    switch ( check ) {
      case OK:
        break;
      case NO_CONNECTION:
      case NOT_SHARED:
        throw new Refused( "Its connector connection doesn't exist or isn't shared with " + owner + " for Write: share it with them first." );
      default:
        throw new Refused( ConnectorRunActionInvoker.problem( check, owner, "its table", connector.getMode() )
          .replace( ", so nothing was written.", "." ) );
    }
    String newId;
    try {
      newId = new CloudSchedules( scheduler ).copyToConnector( job, owner, platform.home( owner ), job.getJobTrigger(),
        new ConnectorOutputStreamProvider.Target( connector.getConnectionId(), connector.getTable(), connector.getMode() ) );
    } catch ( CloudSchedules.Refused e ) {
      throw new Refused( e.getMessage() );
    }
    try {
      if ( job.getState() == org.pentaho.platform.api.scheduler2.JobState.PAUSED ) {
        scheduler.pauseJob( newId );
      }
      scheduler.removeJob( job.getJobId() );
    } catch ( Exception e ) {
      // the old one stays as it was: the copy goes
      try {
        scheduler.removeJob( newId );
      } catch ( Exception e2 ) {
        logger.error( "Couldn't remove " + newId + " after a failed owner change", e2 );
      }
      throw new Refused( "The scheduler couldn't change it: " + e.getMessage() );
    }
    logger.info( "Audit: " + platform.currentUser() + " changed the owner of schedule \""
      + ScheduleOutputFolderFilter.clean( job.getJobName() ) + "\" (" + ScheduleOutputFolderFilter.clean( job.getJobId() )
      + ") from " + from + " to " + owner + "; it is now " + ScheduleOutputFolderFilter.clean( newId ) );
    return newId;
  }

  private String changeCloudOwner( IScheduler scheduler, IJob job, CloudOutputStreamProvider cloud, String from, String owner )
    throws Exception {
    org.pentaho.platform.api.scheduler2.ICloudOutputTarget target = platform.cloudOutput();
    if ( target == null ) {
      throw new Refused( "Cloud output isn't available on this server." );
    }
    if ( !platform.canCreateContent( owner ) ) {
      throw new Refused( owner + " isn't allowed to create content, so the schedule couldn't save its output: choose someone who is." );
    }
    String where = target.describe( cloud.getConnectionId() );
    where = where == null ? "Its cloud connection" : "\"" + where + "\"";
    org.pentaho.platform.api.scheduler2.ICloudOutputTarget.Check check = target.check( cloud.getConnectionId(), cloud.getFolder(), owner );
    switch ( check ) {
      case OK:
        break;
      case NO_CONNECTION:
      case NOT_SHARED:
        throw new Refused( "Its cloud connection doesn't exist or isn't shared with " + owner + ": share it with them first." );
      case OUTPUT_NOT_ALLOWED:
        throw new Refused( where + " doesn't allow scheduled output." );
      case BAD_PATH:
        throw new Refused( "Its folder isn't under the root of " + where + "." );
      default:
        throw new Refused( "Its cloud connection can't be used." );
    }
    String newId;
    try {
      newId = new CloudSchedules( scheduler ).copy( job, owner, platform.home( owner ), job.getJobTrigger(),
        cloud.getConnectionId(), cloud.getFolder() );
    } catch ( CloudSchedules.Refused e ) {
      throw new Refused( e.getMessage() );
    }
    try {
      if ( job.getState() == org.pentaho.platform.api.scheduler2.JobState.PAUSED ) {
        scheduler.pauseJob( newId );
      }
      scheduler.removeJob( job.getJobId() );
    } catch ( Exception e ) {
      // the old one stays as it was: the copy goes
      try {
        scheduler.removeJob( newId );
      } catch ( Exception e2 ) {
        logger.error( "Couldn't remove " + newId + " after a failed owner change", e2 );
      }
      throw new Refused( "The scheduler couldn't change it: " + e.getMessage() );
    }
    logger.info( "Audit: " + platform.currentUser() + " changed the owner of schedule \""
      + ScheduleOutputFolderFilter.clean( job.getJobName() ) + "\" (" + ScheduleOutputFolderFilter.clean( job.getJobId() )
      + ") from " + from + " to " + owner + "; it is now " + ScheduleOutputFolderFilter.clean( newId ) );
    return newId;
  }

  /** The created job's id from the scheduler resource's answer; a refusal says why. */
  static String createdId( Object created ) throws Refused {
    if ( created instanceof Response response ) {
      Object entity = response.getEntity();
      if ( response.getStatus() >= 300 ) {
        throw new Refused( "The scheduler refused it (" + response.getStatus() + ")"
          + ( entity != null ? ": " + entity : "" ) );
      }
      return entity == null ? null : entity.toString();
    }
    return created == null ? null : created.toString();
  }

  /** The folder of an output path ("/a/b/Name.*" or "/a/b"); null when there is none. */
  static String outputFolder( String output ) {
    if ( output == null || output.isBlank() ) {
      return null;
    }
    String path = output.trim();
    if ( path.endsWith( "*" ) || path.substring( path.lastIndexOf( '/' ) + 1 ).contains( "." ) ) {
      path = path.substring( 0, Math.max( path.lastIndexOf( '/' ), 0 ) );
    }
    return path.isEmpty() ? "/" : path;
  }

  /**
   * The job as a schedule request, everything kept: name, content and output (its stream provider),
   * trigger, time zone, action class and every parameter, as an export of it would carry them; but
   * running as `owner`.
   */
  static IJobScheduleRequest requestFor( IJob job, IScheduler scheduler, String owner ) {
    IJobScheduleRequest request = scheduler.createJobScheduleRequest();
    request.setJobName( job.getJobName() );
    request.setJobState( job.getState() );
    if ( job.getJobTrigger() != null ) {
      request.setDuration( job.getJobTrigger().getDuration() );
    }
    Map<String, Object> params = job.getJobParams() == null ? Map.of() : job.getJobParams();

    Object provider = params.get( IScheduler.RESERVEDMAPKEY_STREAMPROVIDER );
    if ( provider instanceof RepositoryFileStreamProvider files ) {
      request.setInputFile( files.getInputFilePath() );
      request.setOutputFile( files.getOutputFilePath() );
    } else if ( provider instanceof String text ) {
      // "input file = /a/b.prpt:outputFile = /home/x/Name.*"
      String[] parts = text.split( ":outputFile" );
      if ( parts.length == 2 ) {
        request.setInputFile( parts[ 0 ].substring( parts[ 0 ].indexOf( '=' ) + 1 ).trim() );
        request.setOutputFile( parts[ 1 ].substring( parts[ 1 ].indexOf( '=' ) + 1 ).trim() );
      }
    }
    if ( request.getInputFile() == null && params.get( INPUT_FILE ) instanceof String input ) {
      request.setInputFile( input );
    }

    List<IJobScheduleParam> out = new ArrayList<>();
    for ( Map.Entry<String, Object> e : params.entrySet() ) {
      String key = e.getKey();
      Object value = e.getValue();
      if ( IScheduler.RESERVEDMAPKEY_STREAMPROVIDER.equals( key ) || ACTION_USER.equals( key ) || value == null ) {
        continue;
      }
      if ( RUN_PARAMETERS.equals( key ) && value instanceof Map<?, ?> map ) {
        Map<String, String> pdi = new HashMap<>();
        map.forEach( ( k, v ) -> pdi.put( String.valueOf( k ), v == null ? null : String.valueOf( v ) ) );
        request.setPdiParameters( pdi );
        continue;
      }
      if ( IScheduler.RESERVEDMAPKEY_ACTIONCLASS.equals( key ) ) {
        request.setActionClass( String.valueOf( value ) );
      } else if ( IBlockoutManager.TIME_ZONE_PARAM.equals( key ) ) {
        request.setTimeZone( String.valueOf( value ) );
      }
      IJobScheduleParam p = typed( scheduler, key, value );
      if ( p != null ) {
        out.add( p );
      }
    }
    // who it runs as: the scheduler takes the job's owner from this parameter
    out.add( param( scheduler, ACTION_USER, "string", List.of( owner ) ) );
    request.setJobParameters( out );

    IJobTrigger trigger = job.getJobTrigger();
    if ( trigger instanceof ISimpleJobTrigger simple ) {
      request.setSimpleJobTrigger( simple );
    } else if ( trigger instanceof ICronJobTrigger cron ) {
      request.setCronJobTrigger( cron );
    } else if ( trigger instanceof IComplexJobTrigger complex ) {
      // as an export does: a cron trigger parses the complex trigger's cron string
      ICronJobTrigger cron = scheduler.createCronJobTrigger();
      cron.setCronString( complex.getCronString() );
      cron.setStartTime( complex.getStartTime() );
      cron.setEndTime( complex.getEndTime() );
      cron.setDuration( complex.getDuration() );
      cron.setUiPassParam( complex.getUiPassParam() );
      if ( complex.getTimeZone() != null ) {
        cron.setTimeZone( complex.getTimeZone() );
      }
      request.setCronJobTrigger( cron );
    } else if ( trigger != null ) {
      throw new IllegalArgumentException( "Unsupported trigger " + trigger.getClass().getName() );
    }
    return request;
  }

  /** The scheduler's format for a "date" job parameter (JobScheduleParam's isodatetime). */
  static final String DATE_PARAM = "yyyy-MM-dd'T'HH:mm:ss.SSSZZZ";

  static IJobScheduleParam typed( IScheduler scheduler, String key, Object value ) {
    if ( value instanceof Collection<?> list ) {
      List<String> strings = new ArrayList<>();
      list.forEach( v -> strings.add( String.valueOf( v ) ) );
      return param( scheduler, key, "string", strings );
    }
    if ( value instanceof String s ) {
      return param( scheduler, key, "string", List.of( s ) );
    }
    if ( value instanceof Boolean b ) {
      return param( scheduler, key, "boolean", List.of( b.toString() ) );
    }
    if ( value instanceof Number n ) {
      return param( scheduler, key, "number", List.of( n.toString() ) );
    }
    if ( value instanceof Date d ) {
      // as the scheduler's JobScheduleParam writes and reads them: an offset without a colon (-0500)
      return param( scheduler, key, "date", List.of( new SimpleDateFormat( DATE_PARAM ).format( d ) ) );
    }
    return null; // other objects aren't something a request carries
  }

  static IJobScheduleParam param( IScheduler scheduler, String name, String type, List<String> values ) {
    IJobScheduleParam p = scheduler.createJobScheduleParam();
    p.setName( name );
    p.setType( type );
    p.setStringValue( new ArrayList<>( values ) );
    return p;
  }

  /** The platform as the resource asks it. */
  static final class PentahoPlatform implements Platform {
    private final ScheduleOutputFolderFilter.PentahoPlatform users = new ScheduleOutputFolderFilter.PentahoPlatform();

    @Override
    public boolean canCreateContent( String user ) {
      return users.canCreateContent( user );
    }

    @Override
    public org.pentaho.platform.api.scheduler2.ICloudOutputTarget cloudOutput() {
      return users.cloudOutput();
    }

    @Override
    public org.pentaho.platform.api.scheduler2.IConnectorRowTarget connectorOutput() {
      return users.connectorOutput();
    }

    @Override
    public String home( String user ) {
      return users.home( user );
    }

    @Override
    public String currentUser() {
      return users.currentUser();
    }

    @Override
    public boolean isAdministrator() {
      return users.isAdministrator();
    }

    @Override
    public boolean userExists( String user ) {
      return users.userExists( user );
    }

    @Override
    public ScheduleOutputFolderFilter.Folder folder( String path, String user ) {
      return users.folder( path, user );
    }

    @Override
    public IScheduler scheduler() {
      return PentahoSystem.get( IScheduler.class, "IScheduler2", null );
    }
  }
}
