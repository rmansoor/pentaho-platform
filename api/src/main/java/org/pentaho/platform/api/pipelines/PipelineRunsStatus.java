/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package org.pentaho.platform.api.pipelines;

/**
 * Whether pipelines can run ({@link IPipelineRunService#status}).
 *
 * @param ready      whether a run would be accepted now; it may still have to wait for a worker
 * @param reasonCode why not, or what a run would wait for, as a code a page can translate; null when there is nothing
 *                   to say
 * @param reason     the same as a sentence in English; null with {@code reasonCode}
 */
public record PipelineRunsStatus( boolean ready, String reasonCode, String reason ) {
}
