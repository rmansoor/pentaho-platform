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

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.Test;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/** CWBA-479: where a simple schedule whose start lies in the past starts. */
public class ScheduleStartTimesTest {

  private static final ObjectMapper JSON = new ObjectMapper();
  private static final ZoneId NEW_YORK = ZoneId.of( "America/New_York" );
  private static final ZoneId BERLIN = ZoneId.of( "Europe/Berlin" );

  /** A request as the console sends it: the start as fields, in {@code zone}. */
  private static ObjectNode request( String unit, long interval, LocalDateTime start, ZoneId zone ) {
    ObjectNode root = JSON.createObjectNode();
    root.put( "jobName", "Sales" );
    root.put( "timeZone", zone.getId() );
    ObjectNode t = root.putObject( "simpleJobTrigger" );
    t.put( "uiPassParam", unit );
    t.put( "repeatInterval", interval );
    t.put( "repeatCount", "RUN_ONCE".equals( unit ) ? 0 : -1 );
    t.put( "startHour", start.getHour() );
    t.put( "startMin", start.getMinute() );
    t.put( "startYear", start.getYear() - 1900 );
    t.put( "startMonth", start.getMonthValue() - 1 );
    t.put( "startDay", start.getDayOfMonth() );
    return root;
  }

  private static Instant at( String local, ZoneId zone ) {
    return LocalDateTime.parse( local ).atZone( zone ).toInstant();
  }

  /** The start the plugin will use after the move. */
  private static Instant startSent( ObjectNode root ) {
    ObjectNode t = (ObjectNode) root.get( "simpleJobTrigger" );
    assertEquals( "the plugin takes startTime when startHour is negative", -1, t.get( "startHour" ).asInt() );
    return ScheduleStartTimes.instantOf( t.get( "startTime" ) );
  }

  @Test
  public void aStartNowOrLaterStaysAsItIs() {
    ObjectNode root = request( "HOURS", 3600, LocalDateTime.parse( "2026-12-17T14:00" ), NEW_YORK );
    String before = root.toString();
    assertNull( ScheduleStartTimes.moveForward( root, at( "2026-12-17T14:00:00", NEW_YORK ), NEW_YORK ) );
    assertNull( ScheduleStartTimes.moveForward( root, at( "2026-12-17T13:59:59", NEW_YORK ), NEW_YORK ) );
    assertEquals( before, root.toString() );
  }

  @Test
  public void hourlyStartedTenMinutesAgoRunsFirstAtItsNextHour() {
    ObjectNode root = request( "HOURS", 3600, LocalDateTime.parse( "2026-12-17T14:00" ), NEW_YORK );
    ScheduleStartTimes.moveForward( root, at( "2026-12-17T14:10:00", NEW_YORK ), NEW_YORK );
    assertEquals( at( "2026-12-17T15:00:00", NEW_YORK ), startSent( root ) );
  }

  @Test
  public void aStartAFewSecondsAgoStillRunsNowOnce() {
    // hourly from 14:00, saved at 14:00:20: the 14:00 run is due now; not an hour later
    ObjectNode root = request( "HOURS", 3600, LocalDateTime.parse( "2026-12-17T14:00" ), NEW_YORK );
    ScheduleStartTimes.moveForward( root, at( "2026-12-17T14:00:20", NEW_YORK ), NEW_YORK );
    assertEquals( at( "2026-12-17T14:00:00", NEW_YORK ), startSent( root ) );
  }

  @Test
  public void everyTenSecondsStartedFiftySecondsAgoRunsOnceNowOnItsBeat() {
    // Lane H's measurement: today six runs at once. Started 18:59:00, saved 18:59:50 -> last due 18:59:50
    ObjectNode root = request( "SECONDS", 10, LocalDateTime.parse( "2026-12-17T18:59" ), NEW_YORK );
    ScheduleStartTimes.moveForward( root, at( "2026-12-17T18:59:50", NEW_YORK ), NEW_YORK );
    assertEquals( at( "2026-12-17T18:59:50", NEW_YORK ), startSent( root ) );

    // saved at 18:59:42: last due 18:59:40, 2 s ago -> one run now, then 18:59:50, 19:00:00 …
    root = request( "SECONDS", 10, LocalDateTime.parse( "2026-12-17T18:59" ), NEW_YORK );
    ScheduleStartTimes.moveForward( root, at( "2026-12-17T18:59:42", NEW_YORK ), NEW_YORK );
    assertEquals( at( "2026-12-17T18:59:40", NEW_YORK ), startSent( root ) );
  }

  @Test
  public void everyTenSecondsStartedNinetySecondsAgoNeedNotWaitForTheLateRunCheck() {
    ObjectNode root = request( "SECONDS", 10, LocalDateTime.parse( "2026-12-17T18:58" ), NEW_YORK );
    ScheduleStartTimes.moveForward( root, at( "2026-12-17T18:59:35", NEW_YORK ), NEW_YORK );
    assertEquals( at( "2026-12-17T18:59:30", NEW_YORK ), startSent( root ) );
  }

  @Test
  public void minutesCountInWholeMinutesAsThePluginDoes() {
    // every 15 minutes from 09:00, saved 09:31:10 -> last due 09:30 is 70 s ago -> next 09:45
    ObjectNode root = request( "MINUTES", 900, LocalDateTime.parse( "2026-12-17T09:00" ), BERLIN );
    ScheduleStartTimes.moveForward( root, at( "2026-12-17T09:31:10", BERLIN ), BERLIN );
    assertEquals( at( "2026-12-17T09:45:00", BERLIN ), startSent( root ) );
  }

  @Test
  public void dailyKeepsItsTimeOfDayAcrossADaylightSavingChange() {
    // 06:00 Berlin from 1 March; edited on 2 April (summer time since 29 March) at 07:00 -> 3 April 06:00 CEST
    ObjectNode root = request( "DAILY", 86400, LocalDateTime.parse( "2026-03-01T06:00" ), BERLIN );
    ScheduleStartTimes.moveForward( root, at( "2026-04-02T07:00:00", BERLIN ), BERLIN );
    assertEquals( at( "2026-04-03T06:00:00", BERLIN ), startSent( root ) );

    // New York, 06:00 from 1 October; on 3 November (standard time since 1 November) at 05:00 -> 06:00 that day
    root = request( "DAILY", 86400, LocalDateTime.parse( "2026-10-01T06:00" ), NEW_YORK );
    ScheduleStartTimes.moveForward( root, at( "2026-11-03T05:00:00", NEW_YORK ), NEW_YORK );
    assertEquals( at( "2026-11-03T06:00:00", NEW_YORK ), startSent( root ) );
  }

  @Test
  public void anEditedOldScheduleKeepsItsRhythmAndDoesntRunOnSave() {
    // daily at 06:00 since 2025, edited at 11:20 today -> tomorrow 06:00, not now
    ObjectNode root = request( "DAILY", 86400, LocalDateTime.parse( "2025-02-10T06:00" ), NEW_YORK );
    ScheduleStartTimes.moveForward( root, at( "2026-12-17T11:20:00", NEW_YORK ), NEW_YORK );
    assertEquals( at( "2026-12-18T06:00:00", NEW_YORK ), startSent( root ) );
  }

  @Test
  public void theStartIsReadInTheRequestsTimeZoneNotTheServers() {
    // the server runs in New York; the person schedules 06:00 Berlin: 06:00 Berlin is 00:00 New York
    ObjectNode root = request( "DAILY", 86400, LocalDateTime.parse( "2026-12-01T06:00" ), BERLIN );
    ScheduleStartTimes.moveForward( root, at( "2026-12-17T01:00:00", NEW_YORK ), NEW_YORK );
    assertEquals( at( "2026-12-18T06:00:00", BERLIN ), startSent( root ) );
    assertTrue( "sent with its offset", root.path( "simpleJobTrigger" ).path( "startTime" ).asText().endsWith( "+01:00" ) );
  }

  @Test
  public void aScheduleThatRunsOnceWithAPastStartRunsNow() {
    ObjectNode root = request( "RUN_ONCE", 0, LocalDateTime.parse( "2026-12-17T08:00" ), NEW_YORK );
    Instant now = at( "2026-12-17T10:00:05", NEW_YORK );
    ScheduleStartTimes.moveForward( root, now, NEW_YORK );
    assertEquals( now, startSent( root ) );
  }

  @Test
  public void aRepeatCountChangesNothingBecauseThePluginDoesntReadIt() {
    // REST callers can send one; scheduler plugin 11.1 repeats such a schedule without limit, so no runs are added
    for ( int count : new int[] { 0, 1, 5 } ) {
      ObjectNode root = request( "HOURS", 3600, LocalDateTime.parse( "2026-12-17T14:00" ), NEW_YORK );
      ( (ObjectNode) root.get( "simpleJobTrigger" ) ).put( "repeatCount", count );
      ScheduleStartTimes.moveForward( root, at( "2026-12-17T14:10:00", NEW_YORK ), NEW_YORK );
      assertEquals( "repeatCount " + count, at( "2026-12-17T15:00:00", NEW_YORK ), startSent( root ) );
      assertEquals( count, root.path( "simpleJobTrigger" ).path( "repeatCount" ).asInt() );
    }
  }

  @Test
  public void anEndBeforeTheMovedStartLeavesTheRequestAsItIs() {
    ObjectNode root = request( "HOURS", 3600, LocalDateTime.parse( "2026-12-17T14:00" ), NEW_YORK );
    ( (ObjectNode) root.get( "simpleJobTrigger" ) ).put( "endTime", "2026-12-17T19:30:00.000Z" ); // 14:30 New York
    String before = root.toString();
    assertNull( ScheduleStartTimes.moveForward( root, at( "2026-12-17T14:40:00", NEW_YORK ), NEW_YORK ) );
    assertEquals( before, root.toString() );
  }

  @Test
  public void whatItCantReadForCertainStaysAsItIs() {
    for ( String json : new String[] {
      "{\"cronJobTrigger\":{\"cronString\":\"0 0 * * * ?\"}}", // cron: not affected
      "{\"simpleJobTrigger\":{\"uiPassParam\":\"HOURS\",\"repeatInterval\":3600}}", // no start: the plugin uses now
      "{\"timeZone\":\"Nowhere/Atlantis\",\"simpleJobTrigger\":{\"uiPassParam\":\"HOURS\",\"repeatInterval\":3600,"
        + "\"startHour\":1,\"startMin\":0,\"startYear\":120,\"startMonth\":0,\"startDay\":1}}", // unknown zone
      "{\"simpleJobTrigger\":{\"uiPassParam\":\"WEEKLY\",\"repeatInterval\":604800,"
        + "\"startHour\":1,\"startMin\":0,\"startYear\":120,\"startMonth\":0,\"startDay\":1}}", // a unit it doesn't know
      "{\"simpleJobTrigger\":{\"uiPassParam\":\"HOURS\",\"repeatInterval\":0,"
        + "\"startHour\":1,\"startMin\":0,\"startYear\":120,\"startMonth\":0,\"startDay\":1}}", // no interval: the plugin refuses it
      "{\"simpleJobTrigger\":{\"uiPassParam\":\"HOURS\",\"repeatInterval\":3600,\"startTime\":\"not a date\"}}" } ) {
      try {
        ObjectNode root = (ObjectNode) JSON.readTree( json );
        assertNull( json, ScheduleStartTimes.moveForward( root, Instant.parse( "2026-12-17T12:00:00Z" ), NEW_YORK ) );
        assertEquals( json, JSON.readTree( json ), root );
      } catch ( java.io.IOException e ) {
        throw new AssertionError( e );
      }
    }
  }

  @Test
  public void aStartTimeInThePluginsFormatsIsRead() {
    assertEquals( Instant.parse( "2026-12-17T11:00:10Z" ),
      ScheduleStartTimes.instantOf( JSON.getNodeFactory().textNode( "2026-12-17T06:00:10.000-05:00" ) ) );
    assertEquals( Instant.parse( "2026-12-17T11:00:10Z" ),
      ScheduleStartTimes.instantOf( JSON.getNodeFactory().numberNode( Instant.parse( "2026-12-17T11:00:10Z" ).toEpochMilli() ) ) );
  }
}
