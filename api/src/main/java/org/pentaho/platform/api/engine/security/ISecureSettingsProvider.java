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

package org.pentaho.platform.api.engine.security;

import java.util.Optional;

/**
 * Grants {@link ISecureSettings} handles, one per plugin id, each to a file the server chooses (CWBA-573). Registered in
 * {@code PentahoSystem} by the plugin that keeps the server's settings key (data-access); get it with
 * {@code PentahoSystem.get( ISecureSettingsProvider.class )}. When it isn't registered, no plugin has secure settings.
 */
public interface ISecureSettingsProvider {

  /** The handle granted to {@code pluginId}; empty for a plugin that is granted none. */
  Optional<ISecureSettings> forPlugin( String pluginId );
}
