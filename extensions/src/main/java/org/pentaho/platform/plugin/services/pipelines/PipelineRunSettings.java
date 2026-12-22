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

package org.pentaho.platform.plugin.services.pipelines;

import org.pentaho.platform.engine.core.system.PentahoSystem;

/**
 * The server's settings for running pipelines through {@link org.pentaho.platform.api.pipelines.IPipelineRunService}
 * (CWDI-326), in system/pentaho.xml. Both are off unless set to true.
 */
public class PipelineRunSettings {
  /** Whether schedules and the other callers hand their pipelines to the run service. */
  static final String USE_RUN_SERVICE = "pipelines/use-run-service";
  /** Whether a schedule may start a run while its earlier one hasn't ended. */
  static final String OVERLAPPING_SCHEDULE_RUNS = "pipelines/overlapping-schedule-runs";

  public boolean useRunService() {
    return isOn( USE_RUN_SERVICE );
  }

  public boolean overlappingScheduleRuns() {
    return isOn( OVERLAPPING_SCHEDULE_RUNS );
  }

  private static boolean isOn( String setting ) {
    return "true".equalsIgnoreCase( String.valueOf( PentahoSystem.getSystemSetting( setting, "false" ) ).trim() );
  }
}
