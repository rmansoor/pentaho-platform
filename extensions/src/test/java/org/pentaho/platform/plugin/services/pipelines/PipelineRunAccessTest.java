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
import org.pentaho.platform.api.pipelines.PipelineKind;
import org.pentaho.platform.api.pipelines.PipelineRun;
import org.pentaho.platform.api.pipelines.PipelineRunOrigin;
import org.pentaho.platform.api.pipelines.PipelineRunState;

import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/** CWDI-326: one's own runs, administrators all, everybody else none; every read of a log is audited. */
public class PipelineRunAccessTest {
  private final List<String> audit = new ArrayList<>();

  private PipelineRunAccess as( String user, boolean administrator ) {
    return new PipelineRunAccess( () -> user, () -> administrator, ( run, reader ) -> audit.add( reader + " read " + run.id() ) );
  }

  private static PipelineRun suzys( PipelineRunOrigin origin ) {
    return new PipelineRun( "r1", PipelineKind.JOB, "/public/a.kjb", "a", "suzy", origin, null, PipelineRunState.RUNNING, null, null, 0, null, null, null, null, null );
  }

  @Test
  public void thePersonWhoStartedItAndAdministratorsReadItAndEveryReadIsAudited() {
    for ( PipelineRunOrigin origin : PipelineRunOrigin.values() ) { // a schedule's run belongs to its owner
      audit.clear();
      assertTrue( as( "suzy", false ).openLog( suzys( origin ) ) );
      assertTrue( as( "suzy", false ).openLog( suzys( origin ) ) );
      assertTrue( as( "admin", true ).openLog( suzys( origin ) ) );
      assertEquals( List.of( "suzy read r1", "suzy read r1", "admin read r1" ), audit );
    }
  }

  @Test
  public void nobodyElseDoes() {
    for ( String user : new String[] { "pat", "Suzy", "", null } ) {
      assertFalse( as( user, false ).openLog( suzys( PipelineRunOrigin.RUN_NOW ) ) );
      assertFalse( as( user, false ).mayUse( suzys( PipelineRunOrigin.RUN_NOW ) ) );
    }
    for ( String nobody : new String[] { "", null } ) {
      assertFalse( "without a sign-in nobody is an administrator", as( nobody, true ).openLog( suzys( PipelineRunOrigin.RUN_NOW ) ) );
      assertFalse( as( nobody, true ).isAdministrator() );
    }
    assertTrue( audit.isEmpty() );
  }

  @Test
  public void askingWhetherARunMayBeUsedIsntARead() {
    assertTrue( as( "suzy", false ).mayUse( suzys( PipelineRunOrigin.RUN_NOW ) ) );
    assertTrue( as( "admin", true ).mayUse( suzys( PipelineRunOrigin.RUN_NOW ) ) );
    assertTrue( audit.isEmpty() );
  }
}
