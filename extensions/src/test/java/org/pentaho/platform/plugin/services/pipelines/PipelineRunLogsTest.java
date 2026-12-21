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

import org.junit.Test;
import org.pentaho.platform.api.pipelines.IPipelineRunService;
import org.pentaho.platform.api.pipelines.PipelineKind;
import org.pentaho.platform.api.pipelines.PipelineRun;
import org.pentaho.platform.api.pipelines.PipelineRunOrigin;
import org.pentaho.platform.api.pipelines.PipelineRunState;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** CWDI-326: one's own runs, administrators all, everybody else none; reads by others than administrators are audited. */
public class PipelineRunLogsTest {
  private final IPipelineRunService runs = mock( IPipelineRunService.class );
  private final List<String> audit = new ArrayList<>();

  private PipelineRunLogs as( String user, boolean administrator ) {
    return new PipelineRunLogs( () -> user, () -> administrator, ( run, reader ) -> audit.add( reader + " read " + run.id() ) );
  }

  private void suzyStarted( PipelineRunOrigin origin ) {
    when( runs.get( "r1" ) ).thenReturn( Optional.of( new PipelineRun( "r1", PipelineKind.JOB, "/public/a.kjb", "a", "suzy", origin, null,
      PipelineRunState.RUNNING, null, null, 0, null, null, null, null, null ) ) );
    when( runs.log( anyString(), anyInt() ) ).thenReturn( List.of( "<b>line</b>" ) );
  }

  @Test
  public void thePersonWhoStartedItReadsItAndEveryReadIsAudited() {
    for ( PipelineRunOrigin origin : PipelineRunOrigin.values() ) { // a schedule's run belongs to its owner
      audit.clear();
      suzyStarted( origin );
      assertEquals( Optional.of( List.of( "<b>line</b>" ) ), as( "suzy", false ).read( runs, "r1", 10 ) );
      as( "suzy", false ).read( runs, "r1", 10 );
      assertEquals( List.of( "suzy read r1", "suzy read r1" ), audit );
    }
  }

  @Test
  public void anAdministratorReadsAllWithoutAnAuditRecord() {
    suzyStarted( PipelineRunOrigin.RUN_NOW );
    assertTrue( as( "admin", true ).read( runs, "r1", 10 ).isPresent() );
    assertTrue( audit.isEmpty() );
  }

  @Test
  public void nobodyElseReadsItEvenIfTheServiceShowsTheRun() {
    suzyStarted( PipelineRunOrigin.RUN_NOW );
    for ( String user : new String[] { "pat", "Suzy", "", null } ) {
      assertTrue( as( user, false ).read( runs, "r1", 10 ).isEmpty() );
    }
    verify( runs, never() ).log( anyString(), anyInt() );
    assertTrue( audit.isEmpty() );
  }

  @Test
  public void aRunThatIsntThereAnswersTheSame() {
    when( runs.get( "nope" ) ).thenReturn( Optional.empty() );
    assertTrue( as( "admin", true ).read( runs, "nope", 10 ).isEmpty() );
  }

  @Test
  public void theNumberOfLinesIsLimited() {
    suzyStarted( PipelineRunOrigin.RUN_NOW );
    as( "admin", true ).read( runs, "r1", 1_000_000 );
    verify( runs ).log( "r1", 5000 );
    as( "admin", true ).read( runs, "r1", -3 );
    verify( runs ).log( "r1", 1 );
  }
}
