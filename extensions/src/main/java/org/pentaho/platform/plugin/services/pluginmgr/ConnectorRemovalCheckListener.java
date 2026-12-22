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

package org.pentaho.platform.plugin.services.pluginmgr;

import java.nio.file.Paths;
import java.time.Clock;
import org.pentaho.platform.api.engine.IPentahoSession;
import org.pentaho.platform.api.engine.IPentahoSystemListener;
import org.pentaho.platform.engine.core.system.PentahoSystem;
import org.pentaho.platform.plugin.services.connectors.ConnectorUse;
import org.pentaho.platform.plugin.services.pluginmgr.manager.WantedStartup;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Decides the connector plugin removals {@code plugins.yaml} deferred at this start (CWBA-704): a plugin is removed at
 * the next start only if no saved connection uses its connectors. It is the last listener in systemListeners.xml and
 * reads the connections on its own thread, with system rights, once every other listener has run. Checked on a live
 * server: from {@link PluginAdapter} the repository isn't set up yet (the connections can't all be seen, and signing
 * in there broke a later listener), and the start-up identity of the listeners is refused the connections folder.
 * Never stops the start; when the check fails, nothing is removed.
 */
public class ConnectorRemovalCheckListener implements IPentahoSystemListener {

  private static final Logger log = LoggerFactory.getLogger( ConnectorRemovalCheckListener.class );

  @Override
  public boolean startup( IPentahoSession session ) {
    if ( WantedStartup.deferredRemovals().isEmpty() ) {
      return true;
    }
    java.nio.file.Path system = Paths.get( PentahoSystem.getApplicationContext().getSolutionPath( "system" ) );
    Thread check = new Thread( () -> {
      try {
        WantedStartup.checkDeferredRemovals( system, Clock.systemUTC(), ConnectorUse::allConnections );
      } catch ( RuntimeException | LinkageError e ) {
        log.error( "Plugin Manager: the connector plugin removal check failed; no such plugin is removed", e );
      }
    }, "plugin-manager-connector-check" );
    check.setDaemon( true );
    check.start();
    return true;
  }

  @Override
  public void shutdown() {
    // nothing held
  }
}
