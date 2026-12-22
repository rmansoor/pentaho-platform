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

package org.pentaho.platform.security.policy.rolebased.actions;

import edu.umd.cs.findbugs.annotations.NonNull;

/**
 * Manage plugins (CWBA-561): install, upgrade, roll back, disable, enable and remove plugins with the Plugin Manager,
 * and see what is installed. Administrators have it, as they have every permission; other roles only when given it in
 * Administration &gt; Permissions.
 */
public class ManagePluginsAction extends AbstractLocalizedAuthorizationAction {
  public static final String NAME = "org.pentaho.helix.plugins.manage";

  @NonNull
  @Override
  public String getName() {
    return NAME;
  }
}
