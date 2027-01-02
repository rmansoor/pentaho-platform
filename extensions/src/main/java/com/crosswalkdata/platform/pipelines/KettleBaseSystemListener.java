/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.platform.pipelines;

import org.apache.commons.lang3.StringUtils;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.core.Appender;
import org.apache.logging.log4j.core.LoggerContext;
import org.apache.logging.log4j.core.appender.RollingFileAppender;
import org.pentaho.di.core.KettleClientEnvironment;
import org.pentaho.di.core.logging.KettleLogStore;
import org.pentaho.platform.api.engine.IPentahoSession;
import org.pentaho.platform.api.engine.IPentahoSystemListener;
import org.pentaho.platform.engine.core.system.PentahoSystem;
import org.pentaho.platform.plugin.action.kettle.Log4jForwardingKettleLoggingEventListener;
import org.pentaho.platform.plugin.action.kettle.PlatformKettleDataSourceProvider;

import java.io.File;

/**
 * Starts Kettle's base layer, which stays in the web application (CWBA-885): database types and connections, password
 * encoders, value types, logging. Core uses it without the engine (data-access connections, the repository's
 * database metadata, data sources). It sets {@code DI_HOME} to {@code system/pipelines} when the start script didn't,
 * sends Kettle's log to the server's, gives Kettle the server's data sources, and starts
 * {@link KettleClientEnvironment}. The engine itself (steps, jobs, Carte) is started by the Pipelines runtime plugin.
 * It was the first half of {@code KettleSystemListener}, and takes its place in {@code systemListeners.xml}. A problem
 * is logged and never stops the server.
 */
public class KettleBaseSystemListener implements IPentahoSystemListener {

  private static final org.apache.logging.log4j.Logger logger = LogManager.getLogger( KettleBaseSystemListener.class );

  private boolean usePlatformLogFile = true;

  @Override
  public boolean startup( IPentahoSession session ) {
    if ( StringUtils.isEmpty( System.getProperty( "DI_HOME" ) ) ) {
      String home = PentahoSystem.getApplicationContext().getSolutionPath( "system" + File.separator + "pipelines" );
      logger.error( "DI_HOME System Property not properly set. The default location of " + home + " will be used." );
      System.setProperty( "DI_HOME", home );
    }
    try {
      if ( usePlatformLogFile && !KettleLogStore.isInitialized() ) {
        KettleLogStore.init( false, false );
        forwardLogging();
      }
      PlatformKettleDataSourceProvider.hookupProvider();
      if ( !KettleClientEnvironment.isInitialized() ) {
        KettleClientEnvironment.init();
      }
    } catch ( Throwable t ) {
      logger.error( "Kettle's base layer (database types, encoders) could not be started", t );
    }
    return true;
  }

  /** Sends Kettle's log records to the server's log file too. */
  private static void forwardLogging() {
    LoggerContext ctx = (LoggerContext) LogManager.getContext( false );
    for ( Appender appender : ctx.getConfiguration().getLoggerConfig( LogManager.getRootLogger().getName() )
      .getAppenders().values() ) {
      if ( appender instanceof RollingFileAppender ) {
        KettleLogStore.getAppender().addLoggingEventListener( new Log4jForwardingKettleLoggingEventListener() );
      }
    }
  }

  @Override
  public void shutdown() {
    // nothing to release
  }

  public void setUsePlatformLogFile( boolean usePlatformLogFile ) {
    this.usePlatformLogFile = usePlatformLogFile;
  }
}
