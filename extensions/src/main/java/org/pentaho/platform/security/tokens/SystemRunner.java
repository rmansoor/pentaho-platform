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

package org.pentaho.platform.security.tokens;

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
