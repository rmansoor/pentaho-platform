/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package org.pentaho.platform.plugin.action.kettle;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.pentaho.di.core.Const;
import org.pentaho.di.core.logging.KettleLogStore;
import org.pentaho.di.core.logging.LogChannel;
import org.pentaho.di.core.logging.LoggingObjectInterface;
import org.pentaho.di.core.logging.LoggingObjectType;
import org.pentaho.di.core.logging.LoggingRegistry;
import org.pentaho.di.core.logging.SimpleLoggingObject;

import java.util.ArrayList;
import java.util.List;
import java.util.Properties;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/** CWDI-648: how the server cleans an in-server run's log, and the logging limits it sets. */
public class KettleLogCleanupTest {

  @Before
  public void setUp() {
    KettleLogStore.init( 5000, 0 );
  }

  @After
  public void tearDown() {
    KettleLogStore.init();
  }

  /** A run with a step and a sub-transformation with its own step, each writing lines. */
  private List<String> run( LoggingObjectInterface[] rootOut ) {
    SimpleLoggingObject rootObject = new SimpleLoggingObject( "job", LoggingObjectType.JOB, null );
    LogChannel root = new LogChannel( rootObject );
    LoggingObjectInterface rootLoggingObject = LoggingRegistry.getInstance().getLoggingObject( root.getLogChannelId() );
    LogChannel step = new LogChannel( new SimpleLoggingObject( "entry", LoggingObjectType.JOBENTRY, rootLoggingObject ) );
    LogChannel sub = new LogChannel( new SimpleLoggingObject( "sub", LoggingObjectType.TRANS,
      LoggingRegistry.getInstance().getLoggingObject( step.getLogChannelId() ) ) );
    LogChannel subStep = new LogChannel( new SimpleLoggingObject( "subStep", LoggingObjectType.STEP,
      LoggingRegistry.getInstance().getLoggingObject( sub.getLogChannelId() ) ) );
    List<String> ids = new ArrayList<>();
    for ( LogChannel c : new LogChannel[] { root, step, sub, subStep } ) {
      for ( int i = 0; i < 10; i++ ) {
        c.logBasic( "line " + i );
      }
      ids.add( c.getLogChannelId() );
    }
    rootOut[0] = LoggingRegistry.getInstance().getLoggingObject( root.getLogChannelId() );
    return ids;
  }

  private static long linesOf( List<String> ids ) {
    Set<String> of = ids.stream().collect( Collectors.toSet() );
    return KettleLogStore.getAppender().getBufferLinesBefore( Long.MAX_VALUE ).stream()
      .filter( l -> of.contains( ( (org.pentaho.di.core.logging.LogMessage) l.getEvent().getMessage() )
        .getLogChannelId() ) ).count();
  }

  @Test
  public void cleaningARunLeavesNoLinesOfItsChildrenAndNoRegistryEntries() {
    LoggingObjectInterface[] root = new LoggingObjectInterface[ 1 ];
    List<String> ids = run( root );
    assertEquals( 40, linesOf( ids ) );

    KettleComponent.cleanLogChannel( root[0] );

    assertEquals( "no line of the run or its children stays in the buffer", 0, linesOf( ids ) );
    for ( String id : ids ) {
      assertFalse( id, LoggingRegistry.getInstance().getMap().containsKey( id ) );
    }
  }

  @Test
  public void theResultLogCapIsSetWhenUnset() {
    Properties system = new Properties();
    List<String> report = KettleSystemListener.applyLogLimits( system );
    assertEquals( "4", system.getProperty( Const.KETTLE_MAX_LOG_BUFFER_SIZE_MB ) );
    assertTrue( report.toString(), report.contains( Const.KETTLE_MAX_LOG_BUFFER_SIZE_MB + "=4 (set here)" ) );
    assertTrue( report.toString(), report.contains( Const.KETTLE_MAX_LOG_SIZE_IN_LINES + " (Kettle's default)" ) );
  }

  @Test
  public void theAdministratorsValueWins() {
    Properties system = new Properties();
    system.setProperty( Const.KETTLE_MAX_LOG_BUFFER_SIZE_MB, "-1" );
    system.setProperty( Const.KETTLE_MAX_LOG_SIZE_IN_LINES, "20000" );
    List<String> report = KettleSystemListener.applyLogLimits( system );
    assertEquals( "-1", system.getProperty( Const.KETTLE_MAX_LOG_BUFFER_SIZE_MB ) );
    assertTrue( report.toString(), report.contains( Const.KETTLE_MAX_LOG_BUFFER_SIZE_MB + "=-1 (yours)" ) );
    assertTrue( report.toString(), report.contains( Const.KETTLE_MAX_LOG_SIZE_IN_LINES + "=20000 (yours)" ) );
  }
}
