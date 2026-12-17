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

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.CacheControl;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import org.codehaus.enunciate.Facet;
import org.pentaho.di.core.Result;
import org.pentaho.di.core.gui.JobTracker;
import org.pentaho.di.job.Job;
import org.pentaho.di.job.JobEntryResult;
import org.pentaho.di.www.CarteSingleton;
import org.pentaho.platform.api.engine.IAuthorizationPolicy;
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
import java.util.function.Function;

/**
 * What a job that ran on this server did, entry by entry (CWDI-248). Carte's own XML for a job has only its state,
 * result and log. For administrators only.
 *
 * <p>The answer has the form of a Tray worker's run details, so the console reads both the same way. It holds names,
 * states, results, times and error counts, each picked by name. The job's definition, parameters, variables and file
 * names can hold passwords, and nothing here reads them.
 */
@Path( "/helix/pdi" )
public class PdiJobEntriesResource {

  static final int MAX_ENTRIES = 2000;
  static final int MAX_NAME = 200;
  private static final ObjectMapper JSON = new ObjectMapper();

  private final BooleanSupplier administrator;
  private final Function<String, Job> jobs;

  public PdiJobEntriesResource() {
    this( () -> PentahoSystem.get( IAuthorizationPolicy.class ).isAllowed( AdministerSecurityAction.NAME ),
      id -> CarteSingleton.getInstance().getJobMap().findJob( id ) );
  }

  PdiJobEntriesResource( BooleanSupplier administrator, Function<String, Job> jobs ) {
    this.administrator = administrator;
    this.jobs = jobs;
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
