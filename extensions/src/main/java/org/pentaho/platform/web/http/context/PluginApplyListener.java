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

import jakarta.servlet.ServletContextEvent;
import jakarta.servlet.ServletContextListener;
import org.pentaho.platform.plugin.services.pluginmgr.manager.PluginStartup;
import org.pentaho.platform.web.http.PentahoHttpSessionHelper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.Clock;

/**
 * Applies the Plugin Manager's staged changes before anything reads a plugin folder (CWBA-558). It is the first
 * listener in web.xml, before Spring starts, so no plugin class loader holds a folder that is about to move. It runs
 * once per start: "Refresh plugins" never applies anything.
 */
public class PluginApplyListener implements ServletContextListener {

  private static final Logger log = LoggerFactory.getLogger( PluginApplyListener.class );

  @Override
  public void contextInitialized( ServletContextEvent event ) {
    try {
      String solutions = PentahoHttpSessionHelper.getSolutionPath( event.getServletContext() );
      if ( solutions == null ) {
        log.error( "Plugin Manager: the pentaho-solutions folder was not found; staged plugin changes are not applied" );
        return;
      }
      Path system = Paths.get( solutions, "system" );
      PluginStartup.apply( system, Clock.systemUTC() );
    } catch ( RuntimeException e ) {
      // never stop the start
      log.error( "Plugin Manager: staged plugin changes could not be applied", e );
    }
  }

  @Override
  public void contextDestroyed( ServletContextEvent event ) {
    // nothing to do
  }
}
