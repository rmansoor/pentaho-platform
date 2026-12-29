/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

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
