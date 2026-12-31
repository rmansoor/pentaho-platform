/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.platform.pipelines.runtime;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.pentaho.platform.api.engine.IPluginLifecycleListener;
import org.pentaho.platform.engine.core.system.PentahoSessionHolder;
import org.pentaho.platform.plugin.action.kettle.KettleSystemListener;

/**
 * Starts the Kettle engine when the Pipelines runtime plugin loads (CWBA-885, design rule 9): what core's
 * {@code systemListeners.xml} did with {@code KettleSystemListener} before the engine left the web application. Plugins
 * that use the engine ({@code pdi-pur-plugin}, {@code pentaho-pdi-platform-plugin}, Studio Pipelines) declare
 * {@code <requires-plugin id="pipelines"/>}, so they load after this. It runs with this plugin's class loader as the
 * thread's context loader: Kettle finds its plugin types and steps there. A problem is logged; the server goes on.
 */
public class PipelinesLifecycleListener implements IPluginLifecycleListener {

  private static final Logger logger = LogManager.getLogger( PipelinesLifecycleListener.class );

  @Override
  public void init() {
    ClassLoader before = Thread.currentThread().getContextClassLoader();
    Thread.currentThread().setContextClassLoader( getClass().getClassLoader() );
    try {
      new KettleSystemListener().startup( PentahoSessionHolder.getSession() );
      logger.info( "Pipelines: the Kettle engine is started" );
    } catch ( Throwable t ) {
      logger.error( "Pipelines: the Kettle engine could not be started", t );
    } finally {
      Thread.currentThread().setContextClassLoader( before );
    }
  }

  @Override
  public void loaded() {
    // nothing more
  }

  @Override
  public void unLoaded() {
    // Kettle has no stop; the server is going down
  }
}
