/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.platform.pluginmgr.permissions;

import org.pentaho.helix.plugins.manifest.Manifest;
import org.pentaho.platform.api.engine.IAuthorizationAction;

import java.util.Locale;
import java.util.Objects;

/**
 * A permission a plugin declares in its manifest (CWBA-1114), published as an authorization action while the plugin
 * is installed and turned on. Its name is the permission id, which role bindings keep as is; its label and description
 * come from the manifest in the asked language, else English. Administrators hold it through the immutable role
 * bindings, like every other action; when the plugin is gone the action is undefined and nobody holds it.
 */
public final class PluginPermissionAction implements IAuthorizationAction {

  private final String pluginId;
  private final String pluginName;
  private final Manifest.Permission permission;

  public PluginPermissionAction( String pluginId, String pluginName, Manifest.Permission permission ) {
    this.pluginId = Objects.requireNonNull( pluginId );
    this.pluginName = pluginName == null || pluginName.isBlank() ? pluginId : pluginName;
    this.permission = Objects.requireNonNull( permission );
  }

  @Override
  public String getName() {
    return permission.id();
  }

  /** The id of the plugin that declares it. */
  public String getPluginId() {
    return pluginId;
  }

  /** The plugin's name, a product name: not translated. */
  public String getPluginName() {
    return pluginName;
  }

  public Manifest.Permission getPermission() {
    return permission;
  }

  @Override
  public String getLocalizedDisplayName( String locale ) {
    return permission.label( locale( locale ) );
  }

  /** The description in {@code locale}; IAuthorizationAction has no description on helix-10.1. */
  public String getLocalizedDescription( String locale ) {
    String d = permission.description( locale( locale ) );
    return d == null ? "" : d;
  }

  private static Locale locale( String tag ) {
    if ( tag == null || tag.isBlank() ) {
      return Locale.ENGLISH;
    }
    return Locale.forLanguageTag( tag.replace( '_', '-' ) );
  }

  @Override
  public boolean equals( Object o ) {
    return o instanceof PluginPermissionAction a && a.pluginId.equals( pluginId ) && a.getName().equals( getName() );
  }

  @Override
  public int hashCode() {
    return Objects.hash( pluginId, getName() );
  }

  @Override
  public String toString() {
    return getName() + " (" + pluginId + ")";
  }
}
