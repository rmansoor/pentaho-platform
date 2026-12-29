/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package org.pentaho.platform.web.http.api.resources;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.HeaderParam;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.CacheControl;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import org.apache.commons.logging.LogFactory;
import org.codehaus.enunciate.Facet;
import org.pentaho.di.core.Result;
import org.pentaho.di.core.gui.JobTracker;
import org.pentaho.di.core.logging.KettleLogStore;
import org.pentaho.di.job.Job;
import org.pentaho.di.job.JobEntryResult;
import org.pentaho.di.trans.Trans;
import org.pentaho.di.www.CarteObjectEntry;
import org.pentaho.di.www.CarteSingleton;
import org.pentaho.di.www.JobMap;
import org.pentaho.di.www.TransformationMap;
import org.pentaho.platform.api.engine.IAuthorizationPolicy;
import org.pentaho.platform.engine.core.system.PentahoSessionHolder;
import org.pentaho.platform.engine.core.system.PentahoSystem;
import org.pentaho.platform.security.policy.rolebased.actions.AdministerSecurityAction;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.regex.Pattern;

/**
 * What a job that ran on this server did, entry by entry (CWDI-248). Carte's own XML for a job has only its state,
 * result and log. For administrators only.
 *
 * <p>The answer has the form of a Tray worker's run details, so the console reads both the same way. It holds names,
 * states, results, times and error counts, each picked by name. The job's definition, parameters, variables and file
 * names can hold passwords, and nothing here reads them.
 *
 * <p>It also stops, pauses, resumes and removes runs on this server (CWBA-169): POST only, for administrators, under
 * the platform's CSRF protection, with an audit line naming the administrator, the run and the action. It acts only on
 * this server's Carte maps; runs on Tray workers are stopped on the Tray page.
 */
@Path( "/helix/pdi" )
public class PdiJobEntriesResource {

  static final int MAX_ENTRIES = 2000;
  static final int MAX_NAME = 200;
  /** INFO turns the audit lines on, as for Tray's. */
  static final String AUDIT = "org.pentaho.platform.helix.pdi.audit";
  private static final ObjectMapper JSON = new ObjectMapper();
  /**
   * The console sends this header with every change. A page on another site can't add it to a request without the
   * browser asking this server first (a CORS preflight), so a forged form or link can't change a run.
   */
  static final String REQUESTED_WITH = "X-Requested-With";
  static final String CONSOLE = "helix-console";
  private static final Pattern CARTE_ID = Pattern.compile( "[A-Za-z0-9-]{1,128}" );

  /** This server's runs, as Carte keeps them. */
  interface Runs {
    Trans transformation( String id );

    Job job( String id );

    /** Takes an ended run off the list, with its log lines. */
    void remove( String kind, String id );

    /** Every run on this server: kind (trans or job), id and state. */
    default List<Map<String, Object>> states() {
      return List.of();
    }
  }

  private final BooleanSupplier administrator;
  private final Function<String, Job> jobs;
  private final Runs runs;
  private final Supplier<String> user;
  private final Consumer<String> audit;

  public PdiJobEntriesResource() {
    this( () -> PentahoSystem.get( IAuthorizationPolicy.class ).isAllowed( AdministerSecurityAction.NAME ), new CarteRuns(),
      () -> PentahoSessionHolder.getSession() == null ? "?" : PentahoSessionHolder.getSession().getName(),
      LogFactory.getLog( AUDIT )::info );
  }

  PdiJobEntriesResource( BooleanSupplier administrator, Function<String, Job> jobs ) {
    this( administrator, new Runs() {
      @Override public Trans transformation( String id ) {
        return null;
      }

      @Override public Job job( String id ) {
        return jobs.apply( id );
      }

      @Override public void remove( String kind, String id ) {
        throw new UnsupportedOperationException();
      }
    }, () -> "?", line -> { } );
  }

  PdiJobEntriesResource( BooleanSupplier administrator, Runs runs, Supplier<String> user, Consumer<String> audit ) {
    this.administrator = administrator;
    this.jobs = runs::job;
    this.runs = runs;
    this.user = user;
    this.audit = audit;
  }

  /**
   * The state of each run on this server, as this resource names it. Kettle's own status says "Finished" for a run that
   * was stopped and has ended; this says "stopped", so the console can show it (CWBA-169).
   */
  @GET
  @Path( "/runs" )
  @Produces( MediaType.APPLICATION_JSON )
  @Facet( name = "Unsupported" )
  public Response getStates() throws JsonProcessingException {
    if ( !administrator.getAsBoolean() ) {
      return answer( 403, Map.of( "error", "forbidden", "message", "Only administrators can see this." ) );
    }
    return answer( 200, Map.of( "runs", runs.states() ) );
  }

  /**
   * Stops, pauses, resumes or removes a run on this server. Pause and resume are for transformations. Stop, pause and
   * resume need a run that hasn't ended, remove one that has; otherwise 409 says why. The answer is the run's state.
   *
   * @param kind trans or job
   * @param id the run's Carte object id, from the server's PDI status
   * @param action stop, pause, resume or remove
   * @param requestedWith must be {@value #CONSOLE}, else 403
   */
  @POST
  @Path( "/runs/{kind: trans|job}/{id}/{action: stop|pause|resume|remove}" )
  @Produces( MediaType.APPLICATION_JSON )
  @Facet( name = "Unsupported" )
  public Response control( @PathParam( "kind" ) String kind, @PathParam( "id" ) String id,
                           @PathParam( "action" ) String action,
                           @HeaderParam( REQUESTED_WITH ) String requestedWith ) throws JsonProcessingException {
    if ( !CONSOLE.equals( requestedWith ) ) {
      return answer( 403, Map.of( "error", "forbidden", "message", "Send the header " + REQUESTED_WITH + ": " + CONSOLE
        + " with this request." ) );
    }
    if ( !administrator.getAsBoolean() ) {
      audit.accept( "PDI run " + action + " refused: user=" + user.get() + " kind=" + kind + " run=" + safe( id ) );
      return answer( 403, Map.of( "error", "forbidden", "message", "Only administrators can change runs." ) );
    }
    boolean trans = "trans".equals( kind );
    if ( id == null || !CARTE_ID.matcher( id ).matches() ) {
      return answer( 400, Map.of( "error", "invalid_request", "message", "Not a valid run id." ) );
    }
    if ( !trans && ( "pause".equals( action ) || "resume".equals( action ) ) ) {
      return answer( 400, Map.of( "error", "invalid_request", "message", "Only transformations can be paused." ) );
    }
    Trans t = trans ? runs.transformation( id ) : null;
    Job j = trans ? null : runs.job( id );
    if ( t == null && j == null ) {
      return answer( 404, Map.of( "error", "run_gone", "message", "This server has no such run any more." ) );
    }
    String before = trans ? state( t ) : state( j );
    boolean ended = !"running".equals( before ) && !"waiting".equals( before ) && !"paused".equals( before );
    String refusal = switch ( action ) {
      case "remove" -> ended ? null : "run_active";
      case "pause" -> ended ? "run_ended" : "paused".equals( before ) ? "already_paused" : null;
      case "resume" -> ended ? "run_ended" : "paused".equals( before ) ? null : "not_paused";
      default -> ended ? "run_ended" : null;
    };
    if ( refusal != null ) {
      return answer( 409, Map.of( "error", refusal, "state", before, "message", switch ( refusal ) {
        case "run_active" -> "The run hasn't ended yet. Stop it first.";
        case "already_paused" -> "The run is already paused.";
        case "not_paused" -> "The run isn't paused.";
        default -> "The run has already ended.";
      } ) );
    }
    audit.accept( "PDI run " + action + ": user=" + user.get() + " kind=" + kind + " run=" + id + " name="
      + safe( trans ? t.getName() : j.getJobname() ) + " was=" + before );
    switch ( action ) {
      case "stop" -> {
        if ( trans ) {
          t.stopAll();
        } else {
          j.stopAll();
        }
      }
      case "pause" -> t.pauseRunning();
      case "resume" -> t.resumeRunning();
      default -> runs.remove( kind, id );
    }
    return answer( 200, Map.of( "state", "remove".equals( action ) ? "removed" : trans ? state( t ) : state( j ) ) );
  }

  /** For a log line: at most 200 characters, no line breaks. */
  private static String safe( String text ) {
    if ( text == null ) {
      return "";
    }
    String one = text.replaceAll( "[\\r\\n\\t]", " " );
    return one.length() > MAX_NAME ? one.substring( 0, MAX_NAME ) : one;
  }

  static String state( Trans trans ) {
    if ( trans.isFinished() || ( trans.isStopped() && !trans.isRunning() ) ) {
      return trans.isStopped() ? "stopped" : trans.getErrors() > 0 ? "failed" : "finished";
    }
    if ( trans.isPaused() ) {
      return "paused";
    }
    return trans.isRunning() ? "running" : "waiting";
  }

  /**
   * CWBA-1194: takes a finished in-server run out of the maps behind /kettle/status, with its lines in the central log
   * store. {@code job} and {@code trans} are what the PDI plugin's action ran (either may be null, or not an engine
   * object); only that run's own entry goes, and only once its engine has finished.
   *
   * @return how many entries were removed
   */
  public static int releaseFinished( Object job, Object trans ) {
    return releaseFinished( job, trans, () -> CarteSingleton.getInstance().getJobMap(),
      () -> CarteSingleton.getInstance().getTransformationMap() );
  }

  /** {@link #releaseFinished(Object, Object)} on the given maps, asked for only when there is a finished run. */
  public static int releaseFinished( Object job, Object trans, Supplier<JobMap> jobs,
                                     Supplier<TransformationMap> transformations ) {
    int removed = 0;
    if ( job instanceof Job j && j.isFinished() ) {
      JobMap map = jobs.get();
      for ( CarteObjectEntry entry : map.getJobObjects() ) {
        if ( map.getJob( entry ) == j ) {
          KettleLogStore.discardLines( j.getLogChannelId(), true );
          map.removeJob( entry );
          removed++;
          break;
        }
      }
    }
    if ( trans instanceof Trans t && t.isFinished() ) {
      TransformationMap map = transformations.get();
      for ( CarteObjectEntry entry : map.getTransformationObjects() ) {
        if ( map.getTransformation( entry ) == t ) {
          KettleLogStore.discardLines( t.getLogChannelId(), true );
          map.removeTransformation( entry );
          removed++;
          break;
        }
      }
    }
    return removed;
  }

  /** The maps behind /kettle/status. */
  static final class CarteRuns implements Runs {
    @Override public Trans transformation( String id ) {
      CarteObjectEntry entry = transEntry( id );
      return entry == null ? null : CarteSingleton.getInstance().getTransformationMap().getTransformation( entry );
    }

    @Override public Job job( String id ) {
      return CarteSingleton.getInstance().getJobMap().findJob( id );
    }

    @Override public void remove( String kind, String id ) {
      if ( "trans".equals( kind ) ) {
        CarteObjectEntry entry = transEntry( id );
        Trans trans = entry == null ? null : CarteSingleton.getInstance().getTransformationMap().getTransformation( entry );
        if ( trans != null ) {
          KettleLogStore.discardLines( trans.getLogChannelId(), true );
          CarteSingleton.getInstance().getTransformationMap().removeTransformation( entry );
        }
      } else {
        for ( CarteObjectEntry entry : CarteSingleton.getInstance().getJobMap().getJobObjects() ) {
          if ( id.equals( entry.getId() ) ) {
            Job job = CarteSingleton.getInstance().getJobMap().getJob( entry );
            if ( job != null ) {
              KettleLogStore.discardLines( job.getLogChannelId(), true );
            }
            CarteSingleton.getInstance().getJobMap().removeJob( entry );
            return;
          }
        }
      }
    }

    @Override public List<Map<String, Object>> states() {
      List<Map<String, Object>> out = new ArrayList<>();
      for ( CarteObjectEntry entry : CarteSingleton.getInstance().getTransformationMap().getTransformationObjects() ) {
        Trans trans = CarteSingleton.getInstance().getTransformationMap().getTransformation( entry );
        if ( trans != null ) {
          out.add( Map.of( "kind", "trans", "id", entry.getId(), "state", state( trans ) ) );
        }
      }
      for ( CarteObjectEntry entry : CarteSingleton.getInstance().getJobMap().getJobObjects() ) {
        Job job = CarteSingleton.getInstance().getJobMap().getJob( entry );
        if ( job != null ) {
          out.add( Map.of( "kind", "job", "id", entry.getId(), "state", state( job ) ) );
        }
      }
      return out;
    }

    private static CarteObjectEntry transEntry( String id ) {
      for ( CarteObjectEntry entry : CarteSingleton.getInstance().getTransformationMap().getTransformationObjects() ) {
        if ( id.equals( entry.getId() ) ) {
          return entry;
        }
      }
      return null;
    }
  }

  /** @param id the job's Carte object id, from the server's PDI status */
  @GET
  @Path( "/jobs/{id}/details" )
  @Produces( MediaType.APPLICATION_JSON )
  @Facet( name = "Unsupported" )
  public Response getDetails( @PathParam( "id" ) String id ) throws JsonProcessingException {
    if ( !administrator.getAsBoolean() ) {
      return answer( 403, Map.of( "error", "forbidden", "message", "Only administrators can see this." ) );
    }
    Job job = id == null || id.isBlank() || id.length() > 128 ? null : jobs.apply( id );
    if ( job == null ) {
      return answer( 404, Map.of( "error", "run_gone", "message", "This server has no such job." ) );
    }
    Map<String, Object> details = new LinkedHashMap<>();
    details.put( "kind", "job" );
    String state = state( job );
    details.put( "state", state );
    details.put( "entries", entries( job.getJobTracker(), state ) );
    return answer( 200, details );
  }

  private static Response answer( int status, Map<String, Object> body ) throws JsonProcessingException {
    CacheControl noStore = new CacheControl();
    noStore.setNoStore( true );
    noStore.setPrivate( true );
    return Response.status( status ).type( MediaType.APPLICATION_JSON ).entity( JSON.writeValueAsString( body ) )
      .cacheControl( noStore ).build();
  }

  static String state( Job job ) {
    if ( !job.isFinished() && ( job.isActive() || !job.isStopped() ) ) {
      return job.isActive() ? "running" : "waiting"; // a stopped job runs on until its entry has ended
    }
    return job.isStopped() ? "stopped" : job.getErrors() > 0 ? "failed" : "finished";
  }

  private record Part( String name, int copy ) {
  }

  /**
   * The entries in the order they last ran. Kettle notes the start and the end of each execution separately; the end is
   * the one with a result. In a job that has ended, an entry without an end stopped or failed with it.
   * <p>
   * Kettle doesn't say which entry was cut short when somebody stopped the job: its result looks like any other. But before
   * it starts an entry it checks that the job wasn't stopped. So what ended before the last start went through, and what
   * ended after it may have been cut short: that is "stopped", which here means that it ended when the job was stopped.
   * <p>
   * A Tray worker's SubRuns (pentaho-kettle, plugins/tray) has the same rule, and stopped-job.json in both tests is the same
   * example. The words are in the console's and the Tray page's i18n, the contract in Tray's api/openapi.yaml.
   */
  static List<Map<String, Object>> entries( JobTracker tracker, String jobState ) {
    Map<Part, Map<String, Object>> rows = new LinkedHashMap<>();
    List<JobTracker> all = tracker == null ? null : tracker.getJobTrackers();
    Set<Part> afterLastStart = new HashSet<>();
    for ( JobTracker one : all == null ? List.<JobTracker>of() : new ArrayList<>( all ) ) {
      JobEntryResult note = one.getJobEntryResult();
      if ( note == null || note.getJobEntryName() == null ) {
        continue; // about the job itself
      }
      Part part = new Part( note.getJobEntryName(), note.getJobEntryNr() );
      Result result = note.getResult();
      if ( result == null ) {
        afterLastStart.clear();
        Map<String, Object> before = rows.remove( part );
        if ( rows.size() == MAX_ENTRIES ) {
          rows.remove( rows.keySet().iterator().next() ); // a job that loops over very many: the latest count
        }
        rows.put( part, started( part, before, note.getLogDate() ) );
      } else {
        Map<String, Object> row = rows.computeIfAbsent( part, p -> started( p, null, note.getLogDate() ) );
        ended( row, result, note.getLogDate() );
        afterLastStart.add( part );
      }
    }
    boolean over = !"running".equals( jobState ) && !"waiting".equals( jobState );
    List<Map<String, Object>> out = new ArrayList<>( rows.values() );
    for ( Map<String, Object> row : out ) {
      if ( over && "running".equals( row.get( "state" ) ) ) {
        row.put( "state", "stopped".equals( jobState ) ? "stopped" : "failed" );
      }
    }
    if ( "stopped".equals( jobState ) ) {
      for ( Part part : afterLastStart ) {
        Map<String, Object> row = rows.get( part );
        if ( row != null && "finished".equals( row.get( "state" ) ) ) {
          row.put( "state", "stopped" );
          row.remove( "result" ); // Kettle's "true" would say that it went through
        }
      }
    }
    return out;
  }

  private static Map<String, Object> started( Part part, Map<String, Object> before, Date at ) {
    Map<String, Object> row = new LinkedHashMap<>();
    row.put( "name", part.name().length() > MAX_NAME ? part.name().substring( 0, MAX_NAME ) : part.name() );
    row.put( "copy", part.copy() );
    row.put( "execution", before == null ? 1 : (int) before.get( "execution" ) + 1 );
    row.put( "state", "running" );
    row.put( "started", at.toInstant().toString() );
    row.put( "opens", false );
    return row;
  }

  private static void ended( Map<String, Object> row, Result result, Date at ) {
    row.put( "state", result.isStopped() ? "stopped" : result.getNrErrors() > 0 ? "failed" : "finished" );
    row.put( "ended", at.toInstant().toString() );
    row.put( "ms", Math.max( 0, at.getTime() - Instant.parse( (String) row.get( "started" ) ).toEpochMilli() ) );
    row.put( "result", result.getResult() );
    row.put( "errors", result.getNrErrors() );
  }
}
