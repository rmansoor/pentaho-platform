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

package org.pentaho.platform.api.scheduler2;

import java.io.IOException;

/**
 * Where a scheduled run's rows go when its schedule names a table of a connector connection (CWBA-729) instead of a
 * folder: {@code outputFile} is {@code connector:<connectionId>/<table>?mode=APPEND|REPLACE}. The data-access plugin,
 * which owns connector connections, implements this and publishes it in PentahoSystem.
 *
 * <p>Every call names the user it is for: the schedule's owner, never the system. Only a connection shared with that
 * user for Write, on a connector that can write, is offered and accepted; the check is made when the schedule is
 * saved and again before every run. The table must already exist. Messages never hold a secret, and errors from the
 * connector are masked as for reads.</p>
 */
public interface IConnectorRowTarget {

  /** The prefix of an {@code outputFile} that names a connector table. */
  String SCHEME = "connector:";

  /** How the rows go into the table. */
  enum Mode {
    /** Added to the rows already there. */
    APPEND,
    /** The table's rows are replaced, in one transaction: only on a connector that can do both. */
    REPLACE
  }

  /** Whether a user may write to a table of a connection, and if not, why. */
  enum Check {
    OK,
    /** There is no connection with that id. */
    NO_CONNECTION,
    /** The connection isn't shared with the user for Write. */
    NOT_SHARED,
    /** The connection's connector can't write. */
    CANNOT_WRITE,
    /** The mode needs what the connector can't do (REPLACE without transactions). */
    MODE_NOT_SAFE,
    /** No such table, or a name that isn't one. */
    BAD_TABLE
  }

  /** What a finished write did. */
  record Written( long rows ) {
  }

  /**
   * A write that failed. {@link #rowsWritten()} is how many rows may have stayed in the table: 0 when it was rolled
   * back, otherwise the rows the connector was given before the failure (it may have kept fewer).
   */
  class WriteFailed extends IOException {
    private final long rowsWritten;
    private final boolean rolledBack;

    public WriteFailed( String message, long rowsWritten, boolean rolledBack, Throwable cause ) {
      super( message, cause );
      this.rowsWritten = rowsWritten;
      this.rolledBack = rolledBack;
    }

    public long rowsWritten() {
      return rowsWritten;
    }

    public boolean rolledBack() {
      return rolledBack;
    }
  }

  /** Checks, for {@code user}, a connection, a table and a mode. Used when a schedule is saved and before every run. */
  Check check( String connectionId, String table, Mode mode, String user );

  /** The connection's name, for messages and the audit; never a secret. Null when there is none. */
  String describe( String connectionId );

  /**
   * Writes every row of {@code rows} to the table as {@code user}, checking access again. REPLACE is one transaction
   * (it is accepted only from connectors with transactions), so a failed REPLACE leaves the old rows; a failed APPEND
   * may leave the rows written before the failure, which {@link WriteFailed#rowsWritten()} bounds. The implementation audits the write (user, schedule, connection, table, rows; never a
   * secret). It doesn't close {@code rows}.
   *
   * @throws WriteFailed when the write fails or is refused, with a message fit for the run's history
   */
  Written write( String connectionId, String table, Mode mode, String user, String scheduleName, RowSource rows )
    throws WriteFailed;
}
