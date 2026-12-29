/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package org.pentaho.platform.security.sso;

import org.pentaho.platform.api.engine.IPlatformReadyListener;
import org.pentaho.platform.api.engine.IPluginLifecycleListener;

/** Checks settings that need the running platform, such as role names, once it is ready. Named in plugin.xml. */
public class SsoReadyListener implements IPluginLifecycleListener, IPlatformReadyListener {

  @Override
  public void ready() {
    // null when the plugin's settings have a mistake: its beans were not made, and the log says why
    NamedUserRoles roles = NamedUserRoles.live();
    if ( roles != null ) {
      roles.report();
    }
    TenantRoles tenants = TenantRoles.live();
    if ( tenants != null ) {
      tenants.report( true );
    }
  }

  @Override
  public void init() {
    // nothing to do
  }

  @Override
  public void loaded() {
    // too early: the repository's roles may not be readable yet
  }

  @Override
  public void unLoaded() {
    // nothing to do
  }
}
