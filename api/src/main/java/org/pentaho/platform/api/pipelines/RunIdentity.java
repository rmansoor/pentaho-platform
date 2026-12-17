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

package org.pentaho.platform.api.pipelines;

import java.time.Instant;

/**
 * The run behind a token ({@link IPipelineRunTokens#resolve}).
 *
 * @param user     whose rights count; pass this name on as the acting user
 * @param runId    the run, for audit lines
 * @param workerId the worker the token was given to, for audit lines
 * @param ends     when the token ends at the latest, unless it is extended
 */
public record RunIdentity( String user, String runId, String workerId, Instant ends ) {
}
