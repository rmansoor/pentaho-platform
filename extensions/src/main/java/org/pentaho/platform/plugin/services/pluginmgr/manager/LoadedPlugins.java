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

import java.util.List;
import java.util.Set;

import org.pentaho.platform.api.engine.IPluginManager;
import org.pentaho.platform.plugin.services.pluginmgr.PentahoSystemPluginManager;

/**
 * The plugins that really loaded (CWBA-838): the registered ones without those whose registration failed half way. A
 * plugin whose lifecycle listener, class loader or Spring context fails stays in
 * {@link IPluginManager#getRegisteredPlugins()}, because its plugin object is registered first.
 */
public final class LoadedPlugins {

  private LoadedPlugins() {
  }

  /** The ids of the plugins that loaded; empty without a plugin manager. */
  public static List<String> of( IPluginManager pm ) {
    if ( pm == null ) {
      return List.of();
    }
    Set<String> failed = pm instanceof PentahoSystemPluginManager p ? p.getFailedPlugins() : Set.of();
    return pm.getRegisteredPlugins().stream().filter( id -> !failed.contains( id ) ).toList();
  }
}
