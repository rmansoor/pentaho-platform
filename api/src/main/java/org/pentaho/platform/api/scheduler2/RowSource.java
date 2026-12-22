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

import java.util.Iterator;
import java.util.List;

/**
 * Rows a scheduled run writes to a connector table (CWBA-729): the columns, then the rows one at a time. Only
 * platform types, so the reporting plugin that makes them and the data-access plugin that writes them needn't know
 * each other. Closing it releases what it holds (a query's result, a database connection), whether or not every
 * row was read.
 */
public interface RowSource extends Iterator<Object[]>, AutoCloseable {

  /** A column: its name as the query gives it, and the Java type of its values ({@code Object} when unknown). */
  record Column( String name, Class<?> type ) {
    public Column {
      if ( name == null || name.isBlank() ) {
        throw new IllegalArgumentException( "A column needs a name" );
      }
      type = type == null ? Object.class : type;
    }
  }

  /** The columns, in the order of each row's values. */
  List<Column> columns();

  /**
   * The next row, as many values as there are columns (null for a missing value).
   *
   * @throws RowLimitExceeded when the run's row limit is passed: the write must stop, and undo what it can
   */
  @Override
  Object[] next();

  @Override
  void close();

  /** Thrown by {@link #next()} or {@link #hasNext()} when there are more rows than a run may write. */
  final class RowLimitExceeded extends RuntimeException {
    private final long limit;

    public RowLimitExceeded( long limit ) {
      super( "The report has more than " + limit + " rows, the most a schedule may write to a table."
        + " Narrow it with its parameters, or ask an administrator to raise the limit." );
      this.limit = limit;
    }

    public long limit() {
      return limit;
    }
  }
}
