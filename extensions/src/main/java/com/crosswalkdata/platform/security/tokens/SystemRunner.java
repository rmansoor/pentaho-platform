/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.platform.security.tokens;

import java.util.concurrent.Callable;

/** Runs repository work as the system user (the token stores read and write their records as the system). */
public interface SystemRunner {
  <T> T run( Callable<T> work ) throws Exception;

  /** The platform's own: {@code SecurityHelper.runAsSystem}. */
  static SystemRunner platform() {
    return new SystemRunner() {
      @Override
      public <T> T run( Callable<T> work ) throws Exception {
        return org.pentaho.platform.engine.security.SecurityHelper.getInstance().runAsSystem( work );
      }
    };
  }
}
