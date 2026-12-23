/*! ******************************************************************************
 *
 * Pentaho
 *
 * Copyright (C) 2024 - 2026 by Pentaho Canada Inc. : http://www.pentaho.com
 *
 * Use of this software is governed by the Business Source License included
 * in the LICENSE.TXT file.
 *
 * Change Date: 2030-06-15
 ******************************************************************************/

package org.pentaho.platform.web.http.api.resources;

import org.junit.Test;
import org.pentaho.platform.api.action.IAction;
import org.pentaho.platform.api.action.IActionInvokeStatus;
import org.pentaho.platform.api.action.IActionInvoker;
import org.pentaho.platform.api.scheduler2.IConnectorRowTarget;
import org.pentaho.platform.api.scheduler2.IConnectorRowTarget.Check;
import org.pentaho.platform.api.scheduler2.IConnectorRowTarget.Mode;
import org.pentaho.platform.api.scheduler2.IReportRowSource;
import org.pentaho.platform.api.scheduler2.IScheduler;
import org.pentaho.platform.api.scheduler2.RowSource;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** CWBA-729: a connector run writes the report's rows, as its owner, checked at every run; others pass through. */
public class ConnectorRunActionInvokerTest {
  private final IActionInvoker delegate = mock( IActionInvoker.class );
  private final IAction action = mock( IAction.class );
  private final FakeTarget target = new FakeTarget();
  private final FakeSource source = new FakeSource();
  private final List<String> sessions = new ArrayList<>();
  private long limit = 1_000_000;
  private boolean targetInstalled = true;

  private final ConnectorRunActionInvoker invoker = new ConnectorRunActionInvoker( delegate,
    () -> targetInstalled ? target : null, () -> source, () -> limit, new ConnectorRunActionInvoker.RunAs() {
      @Override
      public <T> T run( String user, Callable<T> work ) throws Exception {
        sessions.add( user );
        return work.call();
      }
    } );

  /** A target that keeps what it was given; writes like a connector with or without transactions. */
  static final class FakeTarget implements IConnectorRowTarget {
    final Map<String, Check> checks = new HashMap<>();
    final List<Object[]> table = new ArrayList<>();
    boolean transactions = true;
    String failAt;
    String writtenAs;

    @Override
    public Check check( String connectionId, String table, Mode mode, String user ) {
      return checks.getOrDefault( user, Check.OK );
    }

    @Override
    public String describe( String connectionId ) {
      return "Warehouse";
    }

    @Override
    public Written write( String connectionId, String t, Mode mode, String user, String scheduleName, RowSource rows )
      throws WriteFailed {
      writtenAs = user;
      List<Object[]> kept = new ArrayList<>( table );
      if ( mode == Mode.REPLACE ) {
        table.clear();
      }
      long n = 0;
      try {
        while ( rows.hasNext() ) {
          Object[] r = rows.next();
          if ( failAt != null && failAt.equals( r[ 0 ] ) ) {
            throw new IllegalStateException( "The connector refused a row." );
          }
          table.add( r );
          n++;
        }
      } catch ( RuntimeException e ) {
        if ( transactions ) {
          table.clear();
          table.addAll( kept );
          throw new WriteFailed( e.getMessage(), 0, true, e );
        }
        throw new WriteFailed( e.getMessage(), n, false, e );
      }
      return new Written( n );
    }
  }

  /** The report's rows: one column, the values given; counts as the reporting plugin does. */
  static final class FakeSource implements IReportRowSource {
    List<String> values = List.of( "a", "b", "c" );
    Map<String, Object> parameters;
    boolean closed;

    @Override
    public boolean supports( String path ) {
      return path.endsWith( ".prpt" );
    }

    @Override
    public RowSource rows( String path, Map<String, Object> params, long limit ) {
      parameters = params;
      Iterator<String> it = values.iterator();
      return new RowSource() {
        long read;

        @Override
        public List<Column> columns() {
          return List.of( new Column( "name", String.class ) );
        }

        @Override
        public boolean hasNext() {
          return it.hasNext();
        }

        @Override
        public Object[] next() {
          if ( ++read > limit ) {
            throw new RowLimitExceeded( limit );
          }
          return new Object[] { it.next() };
        }

        @Override
        public void close() {
          closed = true;
        }
      };
    }
  }

  private Map<String, Object> run( String input, Mode mode ) {
    Map<String, Object> params = new HashMap<>();
    params.put( IScheduler.RESERVEDMAPKEY_STREAMPROVIDER,
      new ConnectorOutputStreamProvider( input, "/home/suzy/Sales.*", "Warehouse", "sales.daily", mode, "Sales" ) );
    params.put( "ActionAdapterQuartzJob-ActionUser", "suzy" );
    params.put( "region", "East" );
    return params;
  }

  @Test
  public void otherRunsPassThroughUntouched() throws Exception {
    Map<String, Object> params = new HashMap<>();
    params.put( IScheduler.RESERVEDMAPKEY_STREAMPROVIDER, new RepositoryFileStreamProvider( "/a.prpt", "/home/suzy/a.*", true ) );
    IActionInvokeStatus theirs = mock( IActionInvokeStatus.class );
    when( delegate.invokeAction( action, "suzy", params ) ).thenReturn( theirs );
    assertSame( theirs, invoker.invokeAction( action, "suzy", params ) );
    assertSame( null, invoker.invokeAction( action, "suzy", null ) );
    assertTrue( sessions.isEmpty() );
  }

  @Test
  public void theRowsAreWrittenAsTheOwnerWithTheSchedulesParameters() throws Exception {
    IActionInvokeStatus status = invoker.invokeAction( action, "suzy", run( "/public/Sales.prpt", Mode.APPEND ) );
    assertTrue( status.isExecutionSuccessful() );
    assertNull( status.getThrowable() );
    assertEquals( 3, target.table.size() );
    assertEquals( "suzy", target.writtenAs );
    assertEquals( List.of( "suzy" ), sessions );
    assertEquals( Map.of( "region", "East" ), source.parameters );
    assertTrue( "the rows are released", source.closed );
    verify( delegate, never() ).invokeAction( any(), anyString(), any() );
  }

  @Test
  public void aShareRevokedSinceTheLastRunRefusesTheNextOne() throws Exception {
    assertTrue( invoker.invokeAction( action, "suzy", run( "/public/Sales.prpt", Mode.APPEND ) ).isExecutionSuccessful() );
    target.checks.put( "suzy", Check.NOT_SHARED );
    IActionInvokeStatus status = invoker.invokeAction( action, "suzy", run( "/public/Sales.prpt", Mode.APPEND ) );
    assertFalse( status.isExecutionSuccessful() );
    assertEquals( "The connector connection doesn't exist or isn't shared with suzy for Write, so nothing was written.",
      status.getThrowable().getMessage() );
    assertEquals( 3, target.table.size() );
  }

  @Test
  public void neverAsTheSystem() throws Exception {
    for ( String nobody : new String[] { null, "", "system session" } ) {
      IActionInvokeStatus status = invoker.invokeAction( action, nobody, run( "/public/Sales.prpt", Mode.APPEND ) );
      assertFalse( status.isExecutionSuccessful() );
      assertEquals( "This schedule has no owner, so nothing was written to the table.", status.getThrowable().getMessage() );
    }
    assertTrue( sessions.isEmpty() );
    assertTrue( target.table.isEmpty() );
  }

  @Test
  public void theRowLimitRollsBackWhereTheConnectorCan() throws Exception {
    target.table.add( new Object[] { "old" } );
    limit = 2;
    IActionInvokeStatus status = invoker.invokeAction( action, "suzy", run( "/public/Sales.prpt", Mode.REPLACE ) );
    assertFalse( status.isExecutionSuccessful() );
    assertEquals( "The report has more than 2 rows, the most a schedule may write to a table. Narrow it with its"
      + " parameters, or ask an administrator to raise the limit. Nothing was written to the table sales.daily of \"Warehouse\".",
      status.getThrowable().getMessage() );
    assertEquals( "the table is as it was", 1, target.table.size() );
    assertEquals( "old", target.table.get( 0 )[ 0 ] );
  }

  @Test
  public void aFailedAppendWithoutTransactionsSaysHowManyRowsStayed() throws Exception {
    target.transactions = false;
    target.failAt = "c";
    IActionInvokeStatus status = invoker.invokeAction( action, "suzy", run( "/public/Sales.prpt", Mode.APPEND ) );
    assertFalse( status.isExecutionSuccessful() );
    assertEquals( "The connector refused a row. Up to 2 rows may have stayed in the table sales.daily of \"Warehouse\":"
      + " the connector doesn't undo a write that stopped halfway.", status.getThrowable().getMessage() );
    assertEquals( 2, target.table.size() );
  }

  @Test
  public void onlyAReportsRowsAndOnlyWithATarget() throws Exception {
    IActionInvokeStatus status = invoker.invokeAction( action, "suzy", run( "/public/Load.ktr", Mode.APPEND ) );
    assertFalse( status.isExecutionSuccessful() );
    assertTrue( status.getThrowable().getMessage(), status.getThrowable().getMessage().startsWith( "Only a report's rows" ) );
    targetInstalled = false;
    status = invoker.invokeAction( action, "suzy", run( "/public/Sales.prpt", Mode.APPEND ) );
    assertEquals( "Writing to connector tables isn't available on this server, so nothing was written.",
      status.getThrowable().getMessage() );
    assertTrue( target.table.isEmpty() );
  }

  @Test
  public void theProviderNeverWritesAFile() {
    ConnectorOutputStreamProvider p = new ConnectorOutputStreamProvider( "/a.prpt", "/home/suzy/a.*", "W", "t", Mode.APPEND, "A" );
    try {
      p.getOutputStream();
      throw new AssertionError( "a file was opened" );
    } catch ( Exception e ) {
      assertTrue( e instanceof IOException );
    }
  }

  @Test
  public void theSchedulersOwnEntriesArentReportParameters() {
    Map<String, Object> params = run( "/a.prpt", Mode.APPEND );
    params.put( "::session", "x" );
    params.put( "lines", List.of( "only" ) );
    Map<String, Object> out = ConnectorRunActionInvoker.reportParameters( params );
    assertEquals( Map.of( "region", "East", "lines", List.of( "only" ) ), out );
  }

  @Test
  public void theLimitIsASystemSettingWithADefault() {
    assertEquals( 1_000_000L, ConnectorRunActionInvoker.DEFAULT_MAX_ROWS );
    verifyNoInteractions( delegate );
  }
}
