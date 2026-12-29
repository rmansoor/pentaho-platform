/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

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
