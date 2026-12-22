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

import java.util.Map;

/**
 * The rows of a report's main query, run with given parameter values (CWBA-729): what a schedule writes to a
 * connector table instead of a rendered file. The reporting plugin implements it and publishes it in PentahoSystem;
 * the platform can't depend on that plugin.
 *
 * <p>It runs as the thread's session: the schedule's owner. The rows are the data the report's layout would be
 * filled from (no totals, no subreports), in the query's order.</p>
 */
public interface IReportRowSource {

  /**
   * Whether this can give rows for the content at {@code path} (today: a {@code .prpt} report).
   */
  boolean supports( String path );

  /**
   * Runs the main query of the report at {@code path} with {@code parameters} (as a schedule holds them; anything
   * that isn't one of the report's parameters is ignored) and answers its rows. At most {@code limit} rows are read;
   * one more makes the source throw {@link RowSource.RowLimitExceeded}.
   *
   * @throws IllegalArgumentException when the report's parameters aren't valid, saying which
   * @throws java.io.IOException      when the report can't be read or its query fails, saying why
   */
  RowSource rows( String path, Map<String, Object> parameters, long limit ) throws java.io.IOException;
}
