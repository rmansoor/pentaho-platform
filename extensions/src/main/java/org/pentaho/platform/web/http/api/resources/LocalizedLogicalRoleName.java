/*! ******************************************************************************
 *
 * Pentaho
 *
 * Copyright (C) 2024 - 2026 by Pentaho Canada Inc. : http://www.pentaho.com
 *
 * Use of this software is governed by the Business Source License included
 * in the LICENSE.TXT file.
 *
 * Change Date: 2030-06-15
 ******************************************************************************/



package org.pentaho.platform.web.http.api.resources;

public class LocalizedLogicalRoleName {

  String roleName;
  String localizedName;
  // CWBA-852: what the permission allows, in the request's language; null when the permission has none
  String description;
  // CWBA-1114: the plugin that declares the permission; null for the server's own permissions
  PluginGroup group;

  /** The plugin a permission belongs to, for the Roles screen's column groups. Its name is a product name. */
  public static class PluginGroup {
    String pluginId;
    String pluginName;

    public PluginGroup() {
    }

    public PluginGroup( String pluginId, String pluginName ) {
      this.pluginId = pluginId;
      this.pluginName = pluginName;
    }

    public String getPluginId() {
      return pluginId;
    }

    public void setPluginId( String pluginId ) {
      this.pluginId = pluginId;
    }

    public String getPluginName() {
      return pluginName;
    }

    public void setPluginName( String pluginName ) {
      this.pluginName = pluginName;
    }
  }

  public LocalizedLogicalRoleName() {

  }

  public LocalizedLogicalRoleName( String roleName, String localizedName ) {
    this.roleName = roleName;
    this.localizedName = localizedName;
  }

  public String getRoleName() {
    return roleName;
  }

  public void setRoleName( String roleName ) {
    this.roleName = roleName;
  }

  public LocalizedLogicalRoleName( String roleName, String localizedName, String description ) {
    this( roleName, localizedName );
    this.description = description;
  }

  public String getLocalizedName() {
    return localizedName;
  }

  public void setLocalizedName( String localizedName ) {
    this.localizedName = localizedName;
  }

  public PluginGroup getGroup() {
    return group;
  }

  public void setGroup( PluginGroup group ) {
    this.group = group;
  }

  public String getDescription() {
    return description;
  }

  public void setDescription( String description ) {
    this.description = description;
  }

}
