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


package org.pentaho.platform.web.http.context;

import java.nio.file.Paths;
import jakarta.servlet.ServletContextEvent;
import jakarta.servlet.ServletContextListener;
import org.pentaho.platform.plugin.services.connectors.Connectors;
import org.pentaho.platform.web.http.PentahoHttpSessionHelper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Loads the installed connector plugins (CWBA-619), each in its own class loader. It comes right after
 * {@link PluginApplyListener} in web.xml, so staged plugin changes are in place, and before Spring, so the connection
 * types the connectors add are known when the repository reads its connections. It never stops the start.
 */
public class ConnectorRegistryListener implements ServletContextListener {

  private static final Logger log = LoggerFactory.getLogger( ConnectorRegistryListener.class );

  @Override
  public void contextInitialized( ServletContextEvent event ) {
    try {
      String solutions = PentahoHttpSessionHelper.getSolutionPath( event.getServletContext() );
      if ( solutions == null ) {
        log.error( "Connectors: the pentaho-solutions folder was not found; no connector is loaded" );
        return;
      }
      Connectors.start( Paths.get( solutions, "system" ) );
    } catch ( RuntimeException e ) {
      log.error( "Connectors: the installed connectors could not be loaded", e );
    }
  }

  @Override
  public void contextDestroyed( ServletContextEvent event ) {
    Connectors.stop();
  }
}
