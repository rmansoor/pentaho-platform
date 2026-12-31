/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.platform.pluginmgr.access;

import com.crosswalkdata.platform.api.permissions.IPluginAccess;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Optional;

/**
 * TEMPORARY allow-all implementation of {@link IPluginAccess} (CWBA-1375).
 * <p>
 * Plugin permissions are NOT enforced on helix-10.1. This class answers every question as if the user held every
 * permission: nothing is missing, no file type is guarded, nothing is hidden. It exists so that code which asks
 * {@code PentahoSystem} for an {@link IPluginAccess}, such as the scheduler's pause gate, finds an answer. Without any
 * implementation that gate skips every scheduled run.
 * <p>
 * It must not ship to a customer. CWBA-1425 ports the real implementation (CWBA-1114, CWBA-1130) and removes this
 * class, its bean and its start-up log line.
 */
public class AllowAllPluginAccess implements IPluginAccess {

  /** The WARN line written once when the bean is created at server start-up. */
  public static final String NOT_ENFORCED =
    "Plugin permissions are not enforced on this server (allow-all plugin access, CWBA-1375; replaced by CWBA-1425)";

  private static final Logger log = LoggerFactory.getLogger( AllowAllPluginAccess.class );

  /** The bean's init method: says once, at start-up, that plugin permissions are not enforced. */
  public void logNotEnforced() {
    log.warn( NOT_ENFORCED );
  }

  /** Nothing is missing: every user may run every file. */
  @Override
  public Optional<Missing> missingToRun( String userName, String filePath ) {
    return Optional.empty();
  }
}
