/* Copyright (c) 2026 CrossWalk Data. All rights reserved. */

package org.pentaho.platform.security.policy.rolebased.actions;

/**
 * Manage plugins (CWBA-561): install, upgrade, roll back, disable, enable and remove plugins with the Plugin Manager,
 * and see what is installed. Administrators have it, as they have every permission; other roles only when given it in
 * Administration &gt; Permissions.
 */
public class ManagePluginsAction extends AbstractAuthorizationAction {
  public static final String NAME = "org.pentaho.helix.plugins.manage";

  @Override
  public String getName() {
    return NAME;
  }

  @Override
  public String getLocalizedDisplayName( String localeString ) {
    return getResourceBundle( localeString ).getString( NAME );
  }
}
