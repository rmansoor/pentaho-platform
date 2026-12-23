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

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * The plugin messages of the last plugin load (start-up or "Refresh plugins"), kept so the Plugin Manager can say why
 * a plugin failed. {@link org.pentaho.platform.plugin.services.pluginmgr.PluginMessageLogger} keeps them only for the
 * thread that loaded the plugins and clears them afterwards (CWBA-555).
 */
public final class PluginLoadReport {

  private static volatile List<String> last = List.of();

  private PluginLoadReport() {
  }

  /** Called once the plugins are loaded, with that load's messages. */
  public static void record( List<String> messages ) {
    last = Collections.unmodifiableList( new ArrayList<>( messages ) );
  }

  public static List<String> messages() {
    return last;
  }
}
