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
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.databind.util.StdDateFormat;

import java.text.ParseException;
import java.time.DateTimeException;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.Locale;

/**
 * Where a simple schedule whose start lies in the past should start (CWBA-479).
 *
 * <p>The scheduler plugin hands a past start to Quartz as it is. Quartz then fires every due time it missed within
 * its misfire limit (60 s) at once, or, further back, waits for its check for late runs and starts off the schedule's
 * own rhythm. Moving the start before the plugin sees it avoids both: the start becomes the last due time if that was
 * at most {@link #GRACE} ago (so what is due now runs now, once), or else the next due time.</p>
 *
 * <p>Due times are the start plus whole intervals, counted as the plugin counts them: Daily in calendar days of the
 * schedule's time zone (06:00 stays 06:00 across a daylight-saving change), seconds, minutes and hours as fixed
 * lengths. A schedule that runs once, with a start in the past, starts now.</p>
 */
final class ScheduleStartTimes {

  /** A due time at most this long ago still runs now; below the scheduler's 60 s misfire limit, so it fires at once. */
  static final Duration GRACE = Duration.ofSeconds( 30 );

  private static final DateTimeFormatter INSTANT_WITH_OFFSET =
    DateTimeFormatter.ofPattern( "yyyy-MM-dd'T'HH:mm:ss.SSSXXX", Locale.ROOT );

  private ScheduleStartTimes() {
  }

  /** What was moved, for the log; null when the request stays as it is. */
  record Moved( Instant from, Instant to, ZoneId zone ) {
  }

  /**
   * Moves the start of {@code root}'s simple trigger forward when it lies before {@code now}; changes {@code root}
   * only then. Anything this can't read for certain (no simple trigger, an unknown unit, a start it can't parse)
   * leaves the request as it is, for the plugin to handle as before.
   */
  static Moved moveForward( ObjectNode root, Instant now, ZoneId serverZone ) {
    if ( !( root.get( "simpleJobTrigger" ) instanceof ObjectNode trigger ) ) {
      return null;
    }
    // the plugin sets the request's time zone on the trigger (SchedulerResourceUtil.convertScheduleRequestToJobTrigger)
    JsonNode named = present( root.get( "timeZone" ) ) ? root.get( "timeZone" ) : trigger.get( "timeZone" );
    ZoneId zone = present( named ) ? zoneOf( named ) : serverZone;
    if ( zone == null ) {
      return null;
    }
    Instant start = startOf( trigger, zone );
    if ( start == null || !start.isBefore( now ) ) {
      return null;
    }
    String unit = trigger.path( "uiPassParam" ).asText( "" ).trim().toUpperCase( Locale.ROOT );
    long interval = trigger.path( "repeatInterval" ).asLong( 0 );
    // only RUN_ONCE runs once: the plugin doesn't read repeatCount, so any other unit repeats without limit
    Instant moved = "RUN_ONCE".equals( unit ) ? now : nextStart( start, now, unit.isEmpty() ? "SECONDS" : unit, interval, zone );
    if ( moved == null ) {
      return null;
    }
    Instant end = instantOf( trigger.get( "endTime" ) );
    if ( end != null && moved.isAfter( end ) ) {
      return null; // it would never run: the plugin decides, as before
    }
    // the plugin takes startTime as an exact instant when startHour is negative (QuartzScheduler.getStartDateCalendar)
    trigger.put( "startHour", -1 );
    trigger.put( "startTime", INSTANT_WITH_OFFSET.format( moved.atZone( zone ) ) );
    return new Moved( start, moved, zone );
  }

  /** The first due time to keep: the last one at or before now if within {@link #GRACE}, else the next one. */
  static Instant nextStart( Instant start, Instant now, String unit, long intervalSeconds, ZoneId zone ) {
    if ( "DAILY".equals( unit ) ) {
      long days = intervalSeconds / 86400;
      return days <= 0 ? null : nextDaily( start.atZone( zone ), now, days );
    }
    // the plugin's unit and its integer division (QuartzScheduler.calculateTriggerInterval)
    long step = switch ( unit ) {
      case "SECONDS" -> intervalSeconds;
      case "MINUTES" -> intervalSeconds / 60 * 60;
      case "HOURS" -> intervalSeconds / 3600 * 3600;
      default -> 0;
    };
    if ( step <= 0 ) {
      return null;
    }
    long elapsed = Duration.between( start, now ).getSeconds();
    Instant last = start.plusSeconds( elapsed / step * step );
    return keepOrNext( last, last.plusSeconds( step ), now );
  }

  private static Instant nextDaily( ZonedDateTime start, Instant now, long days ) {
    ZonedDateTime current = now.atZone( start.getZone() );
    long steps = ChronoUnit.DAYS.between( start.toLocalDate(), current.toLocalDate() ) / days;
    ZonedDateTime last = start.plusDays( steps * days );
    while ( last.toInstant().isAfter( now ) && steps > 0 ) {
      steps--;
      last = start.plusDays( steps * days );
    }
    return keepOrNext( last.toInstant(), start.plusDays( ( steps + 1 ) * days ).toInstant(), now );
  }

  private static Instant keepOrNext( Instant last, Instant next, Instant now ) {
    return Duration.between( last, now ).compareTo( GRACE ) <= 0 ? last : next;
  }

  /** The start as the plugin reads it: the fields in {@code zone} when startHour is 0 or more, else startTime. */
  static Instant startOf( ObjectNode trigger, ZoneId zone ) {
    JsonNode hour = trigger.get( "startHour" );
    if ( hour != null && hour.canConvertToInt() && hour.asInt() >= 0 ) {
      try {
        return LocalDateTime.of( trigger.path( "startYear" ).asInt() + 1900, trigger.path( "startMonth" ).asInt() + 1,
          trigger.path( "startDay" ).asInt(), hour.asInt(), trigger.path( "startMin" ).asInt(), 0 ).atZone( zone ).toInstant();
      } catch ( DateTimeException e ) {
        return null;
      }
    }
    return instantOf( trigger.get( "startTime" ) );
  }

  /** A date as the plugin's JSON reader takes it: milliseconds, or ISO-8601 text (no offset meaning UTC). */
  static Instant instantOf( JsonNode value ) {
    if ( value == null || value.isNull() ) {
      return null;
    }
    if ( value.isNumber() ) {
      return Instant.ofEpochMilli( value.asLong() );
    }
    if ( !value.isTextual() || value.asText().isBlank() ) {
      return null;
    }
    try {
      return new StdDateFormat().parse( value.asText() ).toInstant();
    } catch ( ParseException e ) {
      return null;
    }
  }

  private static boolean present( JsonNode name ) {
    return name != null && !name.isNull() && !( name.isTextual() && name.asText().isBlank() );
  }

  /**
   * The zone named, or null for a name it doesn't know: the plugin's java.util.TimeZone would take that as GMT,
   * so the request is left as it is rather than guessed at.
   */
  private static ZoneId zoneOf( JsonNode name ) {
    if ( !name.isTextual() ) {
      return null;
    }
    try {
      return ZoneId.of( name.asText().trim() );
    } catch ( DateTimeException e ) {
      return null;
    }
  }
}
