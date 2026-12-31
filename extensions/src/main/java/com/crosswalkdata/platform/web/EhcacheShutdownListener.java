/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.platform.web;

import jakarta.servlet.ServletContextEvent;
import jakarta.servlet.ServletContextListener;
import net.sf.ehcache.CacheManager;
import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;

import java.util.ArrayList;
import java.util.List;

/**
 * Stops every Ehcache cache manager when the web application stops (CWBA-1380). Ehcache keeps a non-daemon thread
 * for each cache that can overflow to disk ({@code pentahoCache.data}, {@code libloader-data.data} and others), and
 * they keep the server's process alive after Tomcat has stopped. The listener that did this before was Ehcache's
 * own, written for the {@code javax.servlet} API, and it was removed from web.xml with the move to Jakarta.
 *
 * <p>Register it first in web.xml: the container stops listeners in reverse order, so it runs after the listeners that
 * still use a cache while they stop.
 */
public class EhcacheShutdownListener implements ServletContextListener {

  private static final Log logger = LogFactory.getLog( EhcacheShutdownListener.class );

  @Override
  public void contextInitialized( ServletContextEvent event ) {
    // nothing to start
  }

  @Override
  public void contextDestroyed( ServletContextEvent event ) {
    shutdownAll();
  }

  /** Shuts down each cache manager that is still alive; one that fails does not keep the others running. */
  static void shutdownAll() {
    List<CacheManager> managers = new ArrayList<>( CacheManager.ALL_CACHE_MANAGERS );
    for ( CacheManager manager : managers ) {
      try {
        manager.shutdown();
      } catch ( RuntimeException e ) {
        logger.warn( "Couldn't shut down the cache manager " + manager.getName(), e );
      }
    }
  }
}
