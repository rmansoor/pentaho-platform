/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package org.pentaho.platform.plugin.services.pipelines;

import org.junit.Test;
import org.pentaho.platform.api.scheduler2.IBackgroundExecutionStreamProvider;
import org.pentaho.platform.api.scheduler2.IScheduler;

import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.HashMap;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** CWDI-347: what a schedule offers a transformation or job. */
public class ScheduleValuesTest {
  private static final ZoneId NEW_YORK = ZoneId.of( "America/New_York" );
  private static final ZoneId TOKYO = ZoneId.of( "Asia/Tokyo" );
  /** 2026-12-24 06:00 in New York. */
  private static final long DUE = OffsetDateTime.parse( "2026-12-24T06:00:00-05:00" ).toInstant().toEpochMilli();

  /** As the scheduler plugin stores a schedule whose file uses all three and whose author set none of them. */
  private static Map<String, Object> stored() {
    Map<String, Object> params = new HashMap<>();
    params.put( "directory", "public/etl" );
    params.put( "transformation", "Load" );
    params.put( "variables", new HashMap<>( Map.of( "scheduledFireTime", "", "jobName", "", "jcrOutputPath", "", "REGION", "EMEA" ) ) );
    params.put( ScheduledPipeline.DUE_TIME, String.valueOf( DUE ) );
    IBackgroundExecutionStreamProvider output = mock( IBackgroundExecutionStreamProvider.class );
    when( output.getOutputPath() ).thenReturn( "/home/suzy/out/Load.*" );
    params.put( IScheduler.RESERVEDMAPKEY_STREAMPROVIDER, output );
    return params;
  }

  @SuppressWarnings( "unchecked" )
  private static Map<String, Object> variables( Map<String, Object> params ) {
    return (Map<String, Object>) params.get( "variables" );
  }

  @Test
  public void theStoredEmptyValuesAreFilledOnACopy() {
    Map<String, Object> params = stored();
    Map<String, Object> before = new HashMap<>( params );
    Map<String, Object> before2 = new HashMap<>( variables( params ) );
    Map<String, Object> out = ScheduleValues.offered( params, "Nightly load", NEW_YORK );
    assertEquals( "2026-12-24T06:00:00-05:00", variables( out ).get( "scheduledFireTime" ) );
    assertEquals( "Nightly load", variables( out ).get( "jobName" ) );
    assertEquals( "/home/suzy/out", variables( out ).get( "jcrOutputPath" ) );
    assertEquals( "the author's other variables stay", "EMEA", variables( out ).get( "REGION" ) );
    assertEquals( "the schedule isn't changed", before, params );
    assertEquals( before2, variables( params ) );
  }

  @Test
  public void theDueTimeNamesItsOffsetSoAWorkerElsewhereReadsTheSameMoment() {
    String tokyo = ScheduleValues.dueTime( stored(), TOKYO );
    assertEquals( "2026-12-24T20:00:00+09:00", tokyo );
    assertEquals( DUE, OffsetDateTime.parse( tokyo ).toInstant().toEpochMilli() );
  }

  @Test
  public void aLateStartOrARunAgainStillGetsTheTimeItWasDue() {
    // the scheduler hands over Quartz's scheduled fire time, not the start (CWBA-607); nothing here looks at the clock
    assertEquals( "2026-12-24T06:00:00-05:00", ScheduleValues.dueTime( stored(), NEW_YORK ) );
  }

  @Test
  public void theAuthorsValueWins() {
    Map<String, Object> params = stored();
    variables( params ).put( "jobName", "Mine" );
    variables( params ).put( "scheduledFireTime", "2020-01-01" );
    Map<String, Object> out = ScheduleValues.offered( params, "Nightly load", NEW_YORK );
    assertEquals( "Mine", variables( out ).get( "jobName" ) );
    assertEquals( "2020-01-01", variables( out ).get( "scheduledFireTime" ) );
    assertEquals( "/home/suzy/out", variables( out ).get( "jcrOutputPath" ) );
  }

  @Test
  public void aParameterTheFileDeclaresKeepsItsDefault() {
    Map<String, Object> params = stored();
    params.put( "parameters", new HashMap<>( Map.of( "scheduledFireTime", "" ) ) );
    Map<String, Object> out = ScheduleValues.offered( params, "Nightly load", NEW_YORK );
    assertEquals( "", variables( out ).get( "scheduledFireTime" ) );
    assertFalse( out.containsKey( "scheduledFireTime" ) );
    assertEquals( "Nightly load", variables( out ).get( "jobName" ) );
  }

  @Test
  public void aFileThatDoesntUseThemGetsThemAsTheActionsOwnParameters() {
    Map<String, Object> params = stored();
    params.remove( "variables" );
    Map<String, Object> out = ScheduleValues.offered( params, "Nightly load", NEW_YORK );
    assertNull( "no variables are made up", out.get( "variables" ) );
    assertEquals( "2026-12-24T06:00:00-05:00", out.get( "scheduledFireTime" ) );
    assertEquals( "Nightly load", out.get( "jobName" ) );
    assertEquals( "/home/suzy/out", out.get( "jcrOutputPath" ) );
  }

  @Test
  public void withNothingToFillItIsTheSameMap() {
    Map<String, Object> params = new HashMap<>();
    params.put( "transformation", "Load" );
    params.put( "jobName", "Nightly load" );
    params.put( "scheduledFireTime", "set" );
    params.put( "jcrOutputPath", "/home/suzy" );
    assertSame( params, ScheduleValues.offered( params, "Nightly load", NEW_YORK ) );
  }

  @Test
  public void withoutADueTimeNoneIsOffered() {
    Map<String, Object> params = stored();
    params.remove( ScheduledPipeline.DUE_TIME );
    Map<String, Object> out = ScheduleValues.offered( params, "Nightly load", NEW_YORK );
    assertEquals( "", variables( out ).get( "scheduledFireTime" ) );
    params.put( ScheduledPipeline.DUE_TIME, "soon" );
    assertNull( ScheduleValues.dueTime( params, NEW_YORK ) );
    params.put( ScheduledPipeline.DUE_TIME, "0" );
    assertNull( ScheduleValues.dueTime( params, NEW_YORK ) );
  }

  @Test
  public void theAuthorsOutputFolderWins() {
    Map<String, Object> params = stored();
    params.put( "jcrOutputPath", "/public/reports" );
    assertEquals( "/public/reports", ScheduleValues.outputFolder( params ) );
    params.remove( IScheduler.RESERVEDMAPKEY_STREAMPROVIDER );
    params.remove( "jcrOutputPath" );
    assertNull( ScheduleValues.outputFolder( params ) );
  }
}
