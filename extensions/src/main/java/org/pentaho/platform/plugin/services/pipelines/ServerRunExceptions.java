/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package org.pentaho.platform.plugin.services.pipelines;

import java.util.Map;

/**
 * The one list of what runs a transformation or job inside this server even when pipelines run only on workers
 * (CWDI-327). A test fails when the platform's own code starts one anywhere else, so a new place has to be handed over
 * or added here with its reason.
 */
public final class ServerRunExceptions {

  private ServerRunExceptions() {
  }

  /** Classes of the platform that create a {@code Trans} or {@code Job}, and why they may. */
  public static final Map<String, String> IN_PLATFORM = Map.of(
    "org.pentaho.platform.plugin.action.kettle.KettleComponent",
    "Action sequences: hands saved transformations and jobs over while runs in the server aren't allowed; a sequence "
      + "that reads rows back keeps running here (CWDI-331)",
    "org.pentaho.platform.admin.StatsDatabaseCheck",
    "The server's own check of its statistics database at start, from a job shipped with the server",
    "org.pentaho.platform.admin.GatherStatsAction",
    "The server's own statistics job, shipped with the server" );

  /**
   * Outside the platform, in plugins and engines. They run a transformation in memory to read rows, or as a report's
   * data source; they aren't pipeline runs and stay in the server (decided 2026-12-20).
   */
  public static final Map<String, String> ELSEWHERE = Map.of(
    "CDA joins", "Joins two CDA data sources in memory",
    "CSV metadata models", "Reads an uploaded CSV file into its model",
    "Data source wizard", "Previews and loads data into a data source",
    "Reports and CDA files that run a .ktr", "The transformation is the report's data source; its rows go into the report" );
}
