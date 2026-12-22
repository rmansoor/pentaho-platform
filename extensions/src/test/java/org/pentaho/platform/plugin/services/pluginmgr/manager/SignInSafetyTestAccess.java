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

package org.pentaho.platform.plugin.services.pluginmgr.manager;

/** Lets tests in other packages start as at a fresh start: no tickets, failures or toggles. */
public final class SignInSafetyTestAccess {
  private SignInSafetyTestAccess() {
  }

  public static void reset() {
    SignInSafety.reset();
    PluginToggles.reset();
  }
}
