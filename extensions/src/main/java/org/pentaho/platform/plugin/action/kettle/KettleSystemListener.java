/*! ******************************************************************************
 *
 * Pentaho
 *
 * Copyright (C) 2024 - 2026 by Pentaho Canada Inc. : http://www.pentaho.com
 *
 * Use of this software is governed by the Business Source License included
 * in the LICENSE.TXT file.
 *
 * Change Date: 2030-06-15
 ******************************************************************************/



package org.pentaho.platform.plugin.action.kettle;

import com.google.common.annotations.VisibleForTesting;
import org.apache.commons.lang3.StringUtils;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.core.Appender;
import org.apache.logging.log4j.core.LoggerContext;
import org.apache.logging.log4j.core.config.Configuration;
import org.pentaho.di.cluster.SlaveServer;
import org.pentaho.di.core.KettleEnvironment;
import org.pentaho.di.core.exception.KettleException;
import org.pentaho.di.core.logging.KettleLogStore;
import org.pentaho.di.core.logging.LogChannel;
import org.pentaho.di.core.xml.XMLHandler;
import org.pentaho.di.www.CarteSingleton;
import org.pentaho.di.www.SlaveServerConfig;
import org.pentaho.platform.api.engine.IPentahoSession;
import org.pentaho.platform.api.engine.IPentahoSystemListener;
import org.pentaho.platform.engine.core.system.PentahoSystem;
import org.pentaho.platform.plugin.action.messages.Messages;
import org.pentaho.platform.util.logging.Logger;
import org.pentaho.platform.util.xml.XMLParserFactoryProducer;
import org.w3c.dom.Document;
import org.w3c.dom.Node;
import org.xml.sax.SAXException;

import javax.xml.parsers.ParserConfigurationException;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.List;
import java.util.Map;
import java.util.Properties;

public class KettleSystemListener implements IPentahoSystemListener {

  /**
   * If {@code true}, send Kettle output to the platform log file (e.g. pentaho.log) in addition to its normal
   * destinations.
   */
  private boolean usePlatformLogFile = true;

  private org.apache.logging.log4j.Logger logger = LogManager.getLogger( getClass() );

  public boolean startup( final IPentahoSession session ) {

    // Default DI_HOME System Property if not set
    if ( StringUtils.isEmpty( System.getProperty( "DI_HOME" ) ) ) {
      String defaultKettleHomePath = PentahoSystem.getApplicationContext().getSolutionPath( "system" + File.separator
          + "kettle" );
      logger.error( "DI_HOME System Property not properly set. The default location of " + defaultKettleHomePath
          + " will be used." );
      System.setProperty( "DI_HOME", defaultKettleHomePath );
    }

    if ( usePlatformLogFile ) {
      KettleLogStore.init( false, false );
      initLogging();
    }

    hookInDataSourceProvider();

    try {
      KettleSystemListener.environmentInit( session );
      logger.info( "Kettle logging limits of this server (CWDI-648): " + String.join( ", ",
        applyLogLimits( System.getProperties() ) ) );
    } catch ( Throwable t ) {
      t.printStackTrace();
      Logger.error( KettleSystemListener.class.getName(), Messages.getInstance().getErrorString(
        "KettleSystemListener.ERROR_0001_PLUGIN_LOAD_FAILED" ) ); //$NON-NLS-1$
    }

    try {
      String slaveServerConfigFilename =
          "system" + File.separator + "kettle" + File.separator + "slave-server-config.xml"; //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
      File slaveServerConfigFile =
          new File( PentahoSystem.getApplicationContext().getSolutionPath( slaveServerConfigFilename ) );
      if ( slaveServerConfigFile.exists() ) {
        try ( InputStream is = new FileInputStream( slaveServerConfigFile ) ) {
          Node configNode = getSlaveServerConfigNode( is );
          SlaveServerConfig config = new DIServerConfig( new LogChannel( "Slave server config" ), configNode );
          config.setFilename( slaveServerConfigFile.getAbsolutePath() );
          SlaveServer slaveServer = new SlaveServer();
          config.setSlaveServer( slaveServer );
          CarteSingleton.setSlaveServerConfig( config );
        }
      }
    } catch ( Throwable t ) {
      t.printStackTrace();
      Logger.error( KettleSystemListener.class.getName(), t.getMessage() );
    }

    return true;
  }

  /**
   * Sends Kettle's logs to the platform log as well.
   */
  @SuppressWarnings( "unchecked" )
  protected void initLogging() {
    // Find the platform file listener (if any) and make sure it gets data from Kettle.
    // We listen to the log records from Kettle and pass logging along
    //

    LoggerContext ctx = (LoggerContext) LogManager.getContext( false );
    Configuration config = ctx.getConfiguration();
    Map<String, Appender> appenderMap = config.getLoggerConfig( LogManager.getRootLogger().getName() ).getAppenders();
    for ( Appender appender : appenderMap.values() ) {
      if ( appender instanceof org.apache.logging.log4j.core.appender.RollingFileAppender ) {
        Log4jForwardingKettleLoggingEventListener listener = new Log4jForwardingKettleLoggingEventListener();
        KettleLogStore.getAppender().addLoggingEventListener( listener );
      }
    }
  }

  private void hookInDataSourceProvider() {
    try {
      @SuppressWarnings( "unused" )
      Class<?> clazz = Class.forName( "org.pentaho.di.core.database.DataSourceProviderInterface" ); //$NON-NLS-1$
      PlatformKettleDataSourceProvider.hookupProvider();
    } catch ( Exception ignored ) {
      // if here, then it's because we're running with an older
      // kettle.
    }
  }

  public static Map readProperties( final IPentahoSession session ) {

    Properties props = new Properties();
    String kettlePropsFilename = "system" + File.separator + "kettle" + File.separator + "kettle.properties"; //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$

    InputStream is = null;
    try {
      File f = new File( PentahoSystem.getApplicationContext().getSolutionPath( kettlePropsFilename ) );
      if ( !f.exists() ) {
        return props;
      }
      is = new FileInputStream( f );
      props.load( is );
    } catch ( IOException ioe ) {
      Logger.error( KettleSystemListener.class.getName(), Messages.getInstance().getString(
        "KettleSystemListener.ERROR_0003_PROPERTY_FILE_READ_FAILED" ) + ioe.getMessage(), ioe ); //$NON-NLS-1$
    } finally {
      if ( is != null ) {
        try {
          is.close();
        } catch ( IOException e ) {
          // ignore
        }
      }
    }

    props.put( "pentaho.solutionpath", "solution:" ); //$NON-NLS-1$ //$NON-NLS-2$
    return props;

  }

  /**
   * The server's Kettle logging limits (CWDI-648), each set only where the administrator hasn't set it (in
   * {@code kettle.properties} or as a {@code -D} option, which both end up as system properties). Without a limit, a
   * job's {@code Result} keeps a copy of all its log text, and a job that loops runs the server out of memory.
   */
  static final Map<String, String> LOG_LIMITS = java.util.Collections.singletonMap(
    org.pentaho.di.core.Const.KETTLE_MAX_LOG_BUFFER_SIZE_MB, "4" );

  /** What is reported alongside the limits: the values in force, set by the administrator or Kettle's defaults. */
  static final List<String> REPORTED = java.util.Arrays.asList( org.pentaho.di.core.Const.KETTLE_MAX_LOG_SIZE_IN_LINES,
    org.pentaho.di.core.Const.KETTLE_MAX_LOG_TIMEOUT_IN_MINUTES, org.pentaho.di.core.Const.KETTLE_MAX_JOB_TRACKER_SIZE,
    org.pentaho.di.core.Const.KETTLE_MAX_JOB_ENTRIES_LOGGED );

  /**
   * Sets each limit that has no value yet.
   *
   * @return {@code NAME=value (set here)}, {@code (yours)} or {@code (Kettle's default)} for each limit and reported value
   */
  static List<String> applyLogLimits( java.util.Properties system ) {
    List<String> report = new java.util.ArrayList<>();
    for ( Map.Entry<String, String> e : LOG_LIMITS.entrySet() ) {
      String current = system.getProperty( e.getKey() );
      if ( current == null || current.trim().isEmpty() ) {
        system.setProperty( e.getKey(), e.getValue() );
        report.add( e.getKey() + "=" + e.getValue() + " (set here)" );
      } else {
        report.add( e.getKey() + "=" + current.trim() + " (yours)" );
      }
    }
    for ( String name : REPORTED ) {
      String current = system.getProperty( name );
      report.add( current == null || current.trim().isEmpty() ? name + " (Kettle's default)"
        : name + "=" + current.trim() + " (yours)" );
    }
    return report;
  }

  public static void environmentInit( final IPentahoSession session ) throws KettleException {
    // init kettle without simplejndi
    KettleEnvironment.init( false );
  }

  public void shutdown() {
    // Nothing required
  }

  public void setUsePlatformLogFile( final boolean usePlatformLogFile ) {
    this.usePlatformLogFile = usePlatformLogFile;
  }

  @VisibleForTesting
  Node getSlaveServerConfigNode( InputStream is )
    throws SAXException, IOException, ParserConfigurationException {
    Document document = XMLParserFactoryProducer.createSecureDocBuilderFactory().newDocumentBuilder().parse( is );
    return XMLHandler.getSubNode( document, SlaveServerConfig.XML_TAG );
  }
}
