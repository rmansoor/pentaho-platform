/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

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
