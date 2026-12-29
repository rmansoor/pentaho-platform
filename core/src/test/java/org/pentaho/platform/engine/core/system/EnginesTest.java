/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package org.pentaho.platform.engine.core.system;

import org.junit.Test;
import org.pentaho.platform.engine.core.system.Engines.Engine;
import org.pentaho.platform.engine.core.system.Engines.State;

import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class EnginesTest {

  @Test
  public void fileTypesBelongToTheirEngine() {
    assertEquals( Engine.REPORTING, Engines.forFile( "prpt" ) );
    assertEquals( Engine.REPORTING, Engines.forFile( "/public/Sales/Q1.PRPT" ) );
    assertEquals( Engine.REPORTING, Engines.forFile( ":public:a.prpti" ) );
    assertEquals( Engine.REPORTING, Engines.forFile( "x.xtable" ) );
    assertEquals( Engine.PIPELINES, Engines.forFile( "load.ktr" ) );
    assertEquals( Engine.PIPELINES, Engines.forFile( ".kjb" ) );
    assertEquals( Engine.ANALYSIS, Engines.forFile( "a.xview" ) );
    assertEquals( Engine.ANALYSIS, Engines.forFile( "a.xanalyzer" ) );
    assertNull( Engines.forFile( "notes.txt" ) );
    assertNull( Engines.forFile( "/public/folder.prpt/readme" ) );
    assertNull( Engines.forFile( null ) );
  }

  @Test
  public void statesFollowTheLoadedPlugins() {
    List<State> states = Engines.states( List.of( "reporting", "studio-pipelines", "analytics-studio" ) );
    assertEquals( 3, states.size() );
    State reporting = states.get( 0 );
    assertTrue( reporting.runtime() );
    assertFalse( reporting.designer() );
    State pipelines = states.get( 1 );
    assertFalse( pipelines.runtime() );
    assertFalse( "a designer never counts without its runtime", pipelines.designer() );
    State analysis = states.get( 2 );
    assertTrue( analysis.runtime() );
    assertTrue( analysis.designer() );
  }

  @Test
  public void nothingLoadedMeansNothingInstalled() {
    for ( State s : Engines.states( null ) ) {
      assertFalse( s.runtime() );
      assertFalse( s.designer() );
    }
  }

  @Test
  public void byId() {
    assertEquals( Engine.PIPELINES, Engines.byId( "pipelines" ) );
    assertNull( Engines.byId( "olap" ) );
  }
}
