/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package org.pentaho.platform.plugin.services.pipelines;

import org.apache.commons.io.FilenameUtils;
import org.pentaho.platform.api.scheduler2.IBackgroundExecutionStreamProvider;
import org.pentaho.platform.api.scheduler2.IScheduler;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * What a schedule offers a transformation or job as variables (CWDI-347): the time the run was due, the schedule's name
 * and its output folder, under the names files already use.
 *
 * <p>When a schedule is saved, the scheduler plugin stores an empty variable for each one the file uses and the author
 * didn't set. That empty value is what this replaces, also in schedules saved before. A value the author set wins, and so
 * does a parameter the file declares (its default stands). Used on both paths: in the server, the PDI action gets a copy of
 * the parameters with these filled in; on a worker, {@link ScheduledPipeline} hands them over.
 */
final class ScheduleValues {
  /** The time the run was due, ISO-8601 with the server's offset, e.g. 2026-12-24T06:00:00-05:00. */
  static final String DUE = "scheduledFireTime";
  /** The schedule's name. */
  static final String NAME = "jobName";
  /** The output folder, a path in the repository. */
  static final String FOLDER = ScheduledPipeline.OUTPUT_FOLDER;

  private ScheduleValues() {
  }

  /**
   * The parameters with the offered values filled in where the schedule has none, or the same map when there is nothing
   * to fill. Never changes the map it is given.
   *
   * @param name the schedule's name, or null
   * @param zone the zone the due time is written in
   */
  static Map<String, Object> offered( Map<String, Object> params, String name, ZoneId zone ) {
    Map<String, String> offer = new LinkedHashMap<>();
    put( offer, DUE, dueTime( params, zone ) );
    put( offer, NAME, name );
    put( offer, FOLDER, outputFolder( params ) );
    Map<?, ?> declared = params.get( "parameters" ) instanceof Map<?, ?> m ? m : Map.of();
    Map<?, ?> set = params.get( "variables" ) instanceof Map<?, ?> m ? m : Map.of();
    Map<String, Object> out = null;
    Map<String, Object> variables = null;
    for ( Map.Entry<String, String> o : offer.entrySet() ) {
      String key = o.getKey();
      if ( declared.containsKey( key ) || !isEmpty( set.get( key ) ) ) {
        continue; // the file's parameter, or the author's value
      }
      boolean storedEmpty = set.containsKey( key );
      boolean noValue = isEmpty( params.get( key ) );
      if ( !storedEmpty && !noValue ) {
        continue; // already there, as the scheduler hands it over
      }
      if ( out == null ) {
        out = new HashMap<>( params );
      }
      if ( storedEmpty ) {
        if ( variables == null ) {
          variables = new HashMap<>();
          for ( Map.Entry<?, ?> v : set.entrySet() ) {
            if ( v.getKey() != null ) {
              variables.put( v.getKey().toString(), v.getValue() );
            }
          }
          out.put( "variables", variables );
        }
        variables.put( key, o.getValue() );
      }
      if ( noValue ) {
        out.put( key, o.getValue() );
      }
    }
    return out == null ? params : out;
  }

  /** The due time the scheduler hands over (CWBA-607), or null without one. */
  static String dueTime( Map<String, Object> params, ZoneId zone ) {
    Object due = params.get( ScheduledPipeline.DUE_TIME );
    if ( due == null ) {
      return null;
    }
    try {
      long ms = Long.parseLong( due.toString().trim() );
      return ms <= 0 ? null : DateTimeFormatter.ISO_OFFSET_DATE_TIME.format(
        Instant.ofEpochMilli( ms ).truncatedTo( ChronoUnit.SECONDS ).atZone( zone ) );
    } catch ( NumberFormatException e ) {
      return null;
    }
  }

  /** The schedule's output folder: the author's, or the folder of the output the scheduler writes to. */
  static String outputFolder( Map<String, Object> params ) {
    Object set = params.get( FOLDER );
    if ( !isEmpty( set ) ) {
      return set.toString();
    }
    if ( params.get( IScheduler.RESERVEDMAPKEY_STREAMPROVIDER ) instanceof IBackgroundExecutionStreamProvider output
      && output.getOutputPath() != null ) {
      String folder = FilenameUtils.getFullPathNoEndSeparator( output.getOutputPath() );
      return folder == null || folder.isEmpty() ? null : folder;
    }
    return null;
  }

  private static void put( Map<String, String> offer, String key, String value ) {
    if ( value != null && !value.isBlank() ) {
      offer.put( key, value );
    }
  }

  private static boolean isEmpty( Object value ) {
    return value == null || value.toString().isEmpty();
  }
}
