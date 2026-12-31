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
import java.util.Map;
import java.util.Properties;

public class KettleSystemListener implements IPentahoSystemListener {

  /**
   * If {@code true}, send Kettle output to the platform log file (e.g. pentaho.log) in addition to its normal
   * destinations.
   */
  private boolean usePlatformLogFile = true;

  private org.apache.logging.log4j.Logger logger = LogManager.getLogger( getClass() );

  /**
   * Starts the Kettle engine (CWBA-885: as the Pipelines runtime plugin starts): its plugin types, steps and job entries,
   * and the server's Carte configuration. Kettle's base layer (DI_HOME, logging, data sources, database types) was
   * started before by core's {@code KettleBaseSystemListener}.
   */
  public boolean startup( final IPentahoSession session ) {

    try {
      KettleSystemListener.environmentInit( session );
    } catch ( Throwable t ) {
      t.printStackTrace();
      Logger.error( KettleSystemListener.class.getName(), Messages.getInstance().getErrorString(
        "KettleSystemListener.ERROR_0001_PLUGIN_LOAD_FAILED" ) ); //$NON-NLS-1$
    }

    try {
      String slaveServerConfigFilename =
          "system" + File.separator + "pipelines" + File.separator + "slave-server-config.xml"; //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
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

  public static Map readProperties( final IPentahoSession session ) {

    Properties props = new Properties();
    String kettlePropsFilename = "system" + File.separator + "pipelines" + File.separator + "kettle.properties"; //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$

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

  public static void environmentInit( final IPentahoSession session ) throws KettleException {
    // init kettle without simplejndi
    KettleEnvironment.init( false );
  }

  public void shutdown() {
    // Nothing required
  }

  /** Kept for configurations that set it; the platform log file is now core's {@code KettleBaseSystemListener}'s. */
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
