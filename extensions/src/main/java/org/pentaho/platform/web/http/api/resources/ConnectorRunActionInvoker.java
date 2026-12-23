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

import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.pentaho.platform.action.ActionInvokeStatus;
import org.pentaho.platform.api.action.IAction;
import org.pentaho.platform.api.action.IActionInvokeStatus;
import org.pentaho.platform.api.action.IActionInvoker;
import org.pentaho.platform.api.scheduler2.IConnectorRowTarget;
import org.pentaho.platform.api.scheduler2.IReportRowSource;
import org.pentaho.platform.api.scheduler2.IScheduler;
import org.pentaho.platform.api.scheduler2.RowSource;
import org.pentaho.platform.engine.core.system.PentahoSystem;
import org.pentaho.platform.engine.security.SecurityHelper;

import java.io.IOException;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.function.LongSupplier;
import java.util.function.Supplier;

/**
 * Runs a schedule whose output is a connector table (CWBA-729): instead of rendering the report, it runs the report's
 * main query with the schedule's parameter values and writes the rows to the table, as the schedule's owner.
 *
 * <p>A run whose stream provider isn't a {@link ConnectorOutputStreamProvider} is passed on as it is: same arguments,
 * same status object or exception, nothing else done. A connector run never reaches the plugin's invoker, so it can't
 * write a file instead.</p>
 *
 * <p>At every run, in a session of the owner: the owner must be a user (never the system); the target is checked
 * again (a share revoked since the last run refuses this one); the rows come from {@link IReportRowSource}, at most
 * {@link #MAX_ROWS} of them; {@link IConnectorRowTarget} writes them (REPLACE in one transaction). Anything that stops
 * it fails the run, with the reason, and, when rows may have stayed in the table, at most how many.</p>
 */
public class ConnectorRunActionInvoker implements IActionInvoker {
  private static final Log logger = LogFactory.getLog( ConnectorRunActionInvoker.class );
  /** Audit lines: who ran which schedule into which table, and what happened. */
  private static final Log audit = LogFactory.getLog( "org.pentaho.platform.scheduler.connector.audit" );

  /** System setting: the most rows one run may write. */
  static final String MAX_ROWS = "scheduler.connector-max-rows";
  static final long DEFAULT_MAX_ROWS = 1_000_000L;

  private final IActionInvoker delegate;
  private final Supplier<IConnectorRowTarget> targets;
  private final Supplier<IReportRowSource> sources;
  private final LongSupplier maxRows;
  private final RunAs runAs;

  /** Runs work in a session of a user. */
  @FunctionalInterface
  interface RunAs {
    <T> T run( String user, Callable<T> work ) throws Exception;
  }

  public ConnectorRunActionInvoker( IActionInvoker delegate ) {
    this( delegate, () -> PentahoSystem.get( IConnectorRowTarget.class ), () -> PentahoSystem.get( IReportRowSource.class ),
      ConnectorRunActionInvoker::maxRows, new RunAs() {
        @Override
        public <T> T run( String user, Callable<T> work ) throws Exception {
          return SecurityHelper.getInstance().runAsUser( user, work );
        }
      } );
  }

  ConnectorRunActionInvoker( IActionInvoker delegate, Supplier<IConnectorRowTarget> targets,
                             Supplier<IReportRowSource> sources, LongSupplier maxRows, RunAs runAs ) {
    this.delegate = delegate;
    this.targets = targets;
    this.sources = sources;
    this.maxRows = maxRows;
    this.runAs = runAs;
  }

  @Override
  public IActionInvokeStatus invokeAction( IAction action, String user, Map<String, Object> params ) throws Exception {
    Object provider = params == null ? null : params.get( IScheduler.RESERVEDMAPKEY_STREAMPROVIDER );
    if ( !( provider instanceof ConnectorOutputStreamProvider connector ) ) {
      return delegate.invokeAction( action, user, params );
    }
    ActionInvokeStatus status = new ActionInvokeStatus();
    status.setStreamProvider( connector );
    String schedule = connector.getScheduleName();
    try {
      if ( user == null || user.isBlank() || "system session".equals( user ) ) {
        // the rows are written as a person, whose shares are checked: never as the system
        throw new IOException( "This schedule has no owner, so nothing was written to the table." );
      }
      String done = runAs.run( user, () -> write( connector, user, params ) );
      audit.info( "Audit: schedule \"" + clean( schedule ) + "\" of " + user + ": " + done );
      status.setExecutionStatus( true );
    } catch ( Exception e ) {
      String reason = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
      audit.warn( "Audit: schedule \"" + clean( schedule ) + "\" of " + clean( user ) + " refused or failed: " + clean( reason ) );
      logger.error( "Schedule \"" + clean( schedule ) + "\" couldn't write its rows: " + clean( reason ) );
      // the scheduler fails the run with this (never retried as a "start-up" failure: the status says it failed)
      status.setThrowable( e instanceof IOException ? e : new IOException( reason, e ) );
      status.setExecutionStatus( false );
    }
    return status;
  }

  /** In the owner's session: checks, reads the rows and writes them; what was done, for the audit. */
  private String write( ConnectorOutputStreamProvider connector, String user, Map<String, Object> params ) throws IOException {
    IConnectorRowTarget target = targets.get();
    IReportRowSource source = sources.get();
    if ( target == null ) {
      throw new IOException( "Writing to connector tables isn't available on this server, so nothing was written." );
    }
    String id = connector.getConnectionId();
    String table = connector.getTable();
    IConnectorRowTarget.Mode mode = connector.getMode();
    String described = target.describe( id );
    String where = "the table " + table + " of " + ( described == null ? "the connector connection" : "\"" + described + "\"" );
    String input = connector.getInputFilePath();
    if ( source == null || input == null || !source.supports( input ) ) {
      throw new IOException( "Only a report's rows can be written to a connector table, and this server can't read them"
        + " from " + input + ", so nothing was written to " + where + "." );
    }
    IConnectorRowTarget.Check check = target.check( id, table, mode, user );
    if ( check != IConnectorRowTarget.Check.OK ) {
      throw new IOException( problem( check, user, where, mode ) );
    }
    long limit = maxRows.getAsLong();
    try ( RowSource rows = source.rows( input, reportParameters( params ), limit ) ) {
      IConnectorRowTarget.Written written = target.write( id, table, mode, user, connector.getScheduleName(), rows );
      return "wrote " + written.rows() + " rows to " + where + " (" + mode + ")";
    } catch ( IConnectorRowTarget.WriteFailed e ) {
      String left = e.rolledBack() || e.rowsWritten() == 0
        ? " Nothing was written to " + where + "."
        : " Up to " + e.rowsWritten() + " rows may have stayed in " + where + ": the connector doesn't undo a write"
          + " that stopped halfway.";
      throw new IOException( e.getMessage() + left, e );
    } catch ( RowSource.RowLimitExceeded e ) {
      // a source that ran past its limit before any write began
      throw new IOException( e.getMessage() + " Nothing was written to " + where + ".", e );
    } catch ( IllegalArgumentException e ) {
      throw new IOException( "The report's parameters aren't valid: " + e.getMessage() + " Nothing was written to "
        + where + ".", e );
    }
  }

  /** The schedule's parameters as the report gets them: without the scheduler's own entries. */
  static Map<String, Object> reportParameters( Map<String, Object> params ) {
    Map<String, Object> out = new HashMap<>();
    params.forEach( ( k, v ) -> {
      if ( k != null && !k.startsWith( "ActionAdapterQuartzJob-" ) && !k.startsWith( "::" )
        && !IScheduler.RESERVEDMAPKEY_STREAMPROVIDER.equals( k )
        && !k.equals( CloudSchedules.TEMPORARY ) && !k.equals( CloudSchedules.TEMPORARY_SINCE ) ) {
        out.put( k, v );
      }
    } );
    return out;
  }

  /** The sentence a failed check gives, for the run's history and the person scheduling. */
  public static String problem( IConnectorRowTarget.Check check, String user, String where, IConnectorRowTarget.Mode mode ) {
    switch ( check ) {
      case NO_CONNECTION:
      case NOT_SHARED:
        return "The connector connection doesn't exist or isn't shared with " + user + " for Write, so nothing was written.";
      case CANNOT_WRITE:
        return "The connector of " + where + " can't write, so nothing was written.";
      case MODE_NOT_SAFE:
        return "The connector of " + where + " can't " + ( mode == IConnectorRowTarget.Mode.REPLACE
          ? "replace a table's rows in one transaction" : "write in this mode" ) + ", so nothing was written.";
      case BAD_TABLE:
        return where.substring( 0, 1 ).toUpperCase() + where.substring( 1 ) + " doesn't exist, so nothing was written.";
      default:
        return "Nothing was written to " + where + ".";
    }
  }

  /** The system setting, when it is a positive number; otherwise the default. */
  static long maxRows() {
    try {
      String v = PentahoSystem.getSystemSetting( MAX_ROWS, null );
      if ( v != null && Long.parseLong( v.trim() ) > 0 ) {
        return Long.parseLong( v.trim() );
      }
    } catch ( RuntimeException e ) {
      // the default
    }
    return DEFAULT_MAX_ROWS;
  }

  private static String clean( String text ) {
    return text == null ? "" : text.replaceAll( "\\p{Cntrl}", "?" );
  }

  @Override
  public boolean isSupportedAction( IAction action ) {
    return delegate.isSupportedAction( action );
  }

  IActionInvoker delegate() {
    return delegate;
  }
}
