/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package org.pentaho.platform.plugin.services.pipelines;

import org.apache.commons.io.FilenameUtils;
import org.pentaho.platform.api.pipelines.PipelineRunOrigin;
import org.pentaho.platform.api.pipelines.PipelineRunRequest;
import org.pentaho.platform.api.scheduler2.IBackgroundExecutionStreamProvider;
import org.pentaho.platform.api.scheduler2.IScheduler;

import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * A scheduled transformation or job, read from the parameters the scheduler hands to the PDI plugin's action
 * (CWDI-326). It reads them as that action does, so a run gets the same file, options, parameters and variables.
 *
 * @param path     the file's repository path
 * @param schedule the schedule's name
 * @param lineage  the schedule's lineage id, which stays the same when it is edited; null when it has none
 */
record ScheduledPipeline( String path, String schedule, String lineage, Map<String, Object> params ) {
  static final String ACTION = "org.pentaho.platform.plugin.kettle.PdiAction";

  /** The action's own properties, which aren't variables. */
  private static final Set<String> OPTIONS = Set.of( "directory", "transformation", "job", "parameters", "variables",
    "arguments", "logLevel", "clearLog", "runSafeMode", "gatheringMetrics", "startCopyName", "runClustered",
    "expandingRemoteJob", "repositoryName", "monitorStep", "injectorStep", "injectorRows", "inputStream", "logger" );
  /**
   * What the scheduler and the platform put among a schedule's parameters (read from stored schedules of scheduler plugin
   * 11.1). They aren't the author's, so a pipeline on a worker doesn't get them. Only names they really set belong here:
   * any other name is a variable of the author. One the file declares is always handed over, whatever its name.
   */
  static final Set<String> NOT_THE_AUTHORS = Set.of(
    // the schedule and its owner
    "lineage-id", "startTime", "uiPassParam", "previousTriggerNow", "QuartzScheduler-LastExecutionTime", "user_locale",
    // the output
    "appendDateFormat", "autoCreateUniqueFilename", "useJcr", "outputStream",
    // the mail
    "_SCH_EMAIL_TO", "_SCH_EMAIL_CC", "_SCH_EMAIL_BCC", "_SCH_EMAIL_SUBJECT", "_SCH_EMAIL_MESSAGE", "_SCH_EMAIL_ATTACHMENT_NAME",
    // taken out by the scheduler's own invoker, too
    "actionClass", "actionId", "actionUser", "streamProvider" );
  /** The schedule's output folder, a path in the repository. */
  static final String OUTPUT_FOLDER = "jcrOutputPath";
  /** What the schedule offers as variables (CWDI-347, {@link ScheduleValues}). */
  private static final Set<String> OFFERED = Set.of( "scheduledFireTime", "jobName", OUTPUT_FOLDER );
  /** The scheduler's own name space. */
  private static final String INTERNAL = "ActionAdapterQuartzJob-";
  /**
   * The due time of the scheduler's run, in milliseconds (scheduler plugin, CWBA-607): for a run the scheduler runs again
   * after its server died, the original one. Only handed to the action, never stored with the schedule.
   */
  static final String DUE_TIME = INTERNAL + "DueTime";

  /** @throws IllegalArgumentException when the parameters name no file in the repository */
  static ScheduledPipeline of( Map<String, Object> params ) {
    String transformation = text( params.get( "transformation" ) );
    String job = text( params.get( "job" ) );
    String directory = text( params.get( "directory" ) );
    String input = text( params.get( IScheduler.RESERVEDMAPKEY_STREAMPROVIDER_INPUTFILE ) );
    if ( transformation == null && job == null || directory == null && input == null
      || isOutsideTheRepository( directory ) || isOutsideTheRepository( input ) ) {
      throw new IllegalArgumentException( "the schedule names no transformation or job in the repository" );
    }
    String folder = directory == null ? input.substring( 0, input.lastIndexOf( '/' ) + 1 ) : directory;
    String path = ( "/" + folder + "/" + ( transformation != null ? transformation + ".ktr" : job + ".kjb" ) )
      .replaceAll( "/{2,}", "/" );
    String name = text( params.get( "jobName" ) );
    return new ScheduledPipeline( path, name == null ? path.substring( path.lastIndexOf( '/' ) + 1 ) : name,
      text( params.get( IScheduler.RESERVEDMAPKEY_LINEAGE_ID ) ), params );
  }

  private static boolean isOutsideTheRepository( String path ) {
    return path != null && path.contains( ":/" );
  }

  /** @param recipients the reference of {@link ScheduledRunRecipients#keep}, or null */
  PipelineRunRequest request( boolean overlapping, String recipients ) {
    PipelineRunRequest.Builder request = PipelineRunRequest.ofFile( path, PipelineRunOrigin.SCHEDULE )
      .startedBy( lineage, schedule )
      .parameters( texts( params.get( "parameters" ) ) )
      .variables( variables() )
      .arguments( arguments() )
      .logLevel( text( params.get( "logLevel" ) ) )
      .safeMode( isOn( "runSafeMode" ) )
      .gatherMetrics( isOn( "gatheringMetrics" ) )
      .onEnd( ScheduledRunEndListener.ID, context( recipients ) );
    if ( path.endsWith( ".kjb" ) ) {
      request.startEntry( text( params.get( "startCopyName" ) ) );
    }
    if ( lineage != null && !overlapping ) {
      request.skipIfUnfinished();
    }
    String requestId = requestId();
    if ( requestId != null ) {
      request.requestId( requestId );
    }
    return request.build();
  }

  /**
   * The schedule and the due time (CWBA-607): when the scheduler runs the same due time again, after the server that ran
   * it first died, the run service gives the first run instead of starting a second. Null without either.
   */
  String requestId() {
    String due = text( params.get( DUE_TIME ) );
    if ( lineage == null || due == null ) {
      return null;
    }
    try {
      return "schedule:" + lineage + "@" + Long.parseLong( due.trim() );
    } catch ( NumberFormatException e ) {
      return null;
    }
  }

  /** What the end listener needs; stored with the run, so nothing personal and no values of the pipeline's parameters. */
  private Map<String, String> context( String recipients ) {
    Map<String, String> context = new HashMap<>();
    context.put( ScheduledRunEndListener.SCHEDULE, schedule );
    if ( lineage != null ) {
      context.put( ScheduledRunEndListener.LINEAGE, lineage );
    }
    if ( recipients != null ) {
      context.put( ScheduledRunEndListener.RECIPIENTS, recipients );
    }
    return context;
  }

  /**
   * As the action does: the schedule's variables, then every other parameter of its author as a variable too. An empty
   * value doesn't replace a variable the schedule sets.
   *
   * <p>When a schedule is saved, the scheduler plugin stores an empty value for each variable the file uses and the
   * author didn't set, and that empty value stays. For the due time, the schedule's name and the output folder,
   * {@link ScheduleValues} fills those in before this is made (CWDI-347); an author's value of these wins over the
   * scheduler's own entry of the same name.
   */
  private Map<String, String> variables() {
    Map<String, String> variables = new HashMap<>( texts( params.get( "variables" ) ) );
    params.forEach( ( name, value ) -> {
      if ( name == null || OPTIONS.contains( name ) || NOT_THE_AUTHORS.contains( name ) || name.startsWith( INTERNAL )
        || !( value instanceof CharSequence || value instanceof Number || value instanceof Boolean || value instanceof Date ) ) {
        return;
      }
      String text = value.toString();
      if ( OFFERED.contains( name ) && !variables.getOrDefault( name, "" ).isEmpty() ) {
        return; // the author's value, or what the schedule offers (CWDI-347), not the scheduler's own entry
      }
      if ( !text.isEmpty() || variables.getOrDefault( name, "" ).isEmpty() ) {
        variables.put( name, text );
      }
    } );
    if ( !params.containsKey( OUTPUT_FOLDER )
      && params.get( IScheduler.RESERVEDMAPKEY_STREAMPROVIDER ) instanceof IBackgroundExecutionStreamProvider output ) {
      String folder = FilenameUtils.getFullPathNoEndSeparator( output.getOutputPath() );
      if ( folder != null && !folder.isEmpty() ) {
        variables.put( OUTPUT_FOLDER, folder );
      }
    }
    return variables;
  }

  private List<String> arguments() {
    Object value = params.get( "arguments" );
    if ( value instanceof Object[] array ) {
      return java.util.Arrays.stream( array ).map( a -> a == null ? "" : a.toString() ).toList();
    }
    if ( value instanceof List<?> list ) {
      return list.stream().map( a -> a == null ? "" : a.toString() ).toList();
    }
    String one = text( value );
    return one == null ? List.of() : List.of( one );
  }

  private boolean isOn( String name ) {
    return Boolean.parseBoolean( text( params.get( name ) ) );
  }

  private static Map<String, String> texts( Object value ) {
    Map<String, String> texts = new HashMap<>();
    if ( value instanceof Map<?, ?> map ) {
      map.forEach( ( k, v ) -> {
        if ( k != null && v != null ) {
          texts.put( k.toString(), v.toString() );
        }
      } );
    }
    return texts;
  }

  private static String text( Object value ) {
    return value == null || value.toString().isBlank() ? null : value.toString();
  }
}
