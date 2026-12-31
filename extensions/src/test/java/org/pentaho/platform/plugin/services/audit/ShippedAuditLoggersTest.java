/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package org.pentaho.platform.plugin.services.audit;

import org.junit.BeforeClass;
import org.junit.Test;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import java.io.File;
import java.util.HashMap;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/**
 * The shipped log settings must keep audit lines. The root logger is ERROR, so an audit logger name with no INFO
 * logger above it loses every line it writes. This reads the war's log4j2.xml as XML (loading it with Log4j would
 * open its file appenders) and resolves each name to its nearest configured logger, as Log4j does.
 */
public class ShippedAuditLoggersTest {

  private static final File LOG4J2 = new File( "../assemblies/pentaho-war/src/main/webapp/WEB-INF/classes/log4j2.xml" );

  private static final Map<String, Element> LOGGERS = new HashMap<>();
  private static String rootLevel;

  @BeforeClass
  public static void read() throws Exception {
    DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
    factory.setFeature( XMLConstants.FEATURE_SECURE_PROCESSING, true );
    factory.setFeature( "http://apache.org/xml/features/disallow-doctype-decl", true );
    Element config = factory.newDocumentBuilder().parse( LOG4J2 ).getDocumentElement();
    NodeList loggers = config.getElementsByTagName( "Logger" );
    for ( int i = 0; i < loggers.getLength(); i++ ) {
      Element logger = (Element) loggers.item( i );
      LOGGERS.put( logger.getAttribute( "name" ), logger );
    }
    Element root = (Element) config.getElementsByTagName( "Root" ).item( 0 );
    assertNotNull( "log4j2.xml has a Root logger", root );
    rootLevel = root.getAttribute( "level" );
  }

  /** The nearest configured logger for a name, or null for the root logger. */
  private static Element nearest( String name ) {
    for ( String n = name; !n.isEmpty(); n = n.contains( "." ) ? n.substring( 0, n.lastIndexOf( '.' ) ) : "" ) {
      Element logger = LOGGERS.get( n );
      if ( logger != null ) {
        return logger;
      }
    }
    return null;
  }

  private static boolean keepsInfo( String name ) {
    Element logger = nearest( name );
    String level = logger == null ? rootLevel : logger.getAttribute( "level" );
    return org.apache.logging.log4j.Level.toLevel( level ).isLessSpecificThan( org.apache.logging.log4j.Level.INFO );
  }

  @Test
  public void helixAuditNamesAreKept() {
    for ( String name : new String[] { "helix.audit", "helix.audit.jndi", "helix.audit.security",
      "helix.audit.studio-dashboards", "helix.audit.studio-dashboards.embed", "helix.audit.studio-dashboards.comments",
      "helix.audit.some-new-plugin" } ) {
      assertTrue( name + " is written at INFO", keepsInfo( name ) );
    }
  }

  /** CWBA-574: the license line at start-up and its warnings are INFO and WARN; root ERROR dropped them on a live server. */
  @Test
  public void theLicenseLinesAreKept() {
    assertTrue( "the start-up listener's lines are written at INFO",
      keepsInfo( "com.crosswalkdata.helix.license.HelixLicenseSystemListener" ) );
    assertTrue( "HelixLicense is written at INFO", keepsInfo( "com.crosswalkdata.helix.license.HelixLicense" ) );
  }

  @Test
  public void helixAuditGoesWhereThePlatformsAuditLinesGo() {
    Element helix = LOGGERS.get( "helix.audit" );
    Element platform = LOGGERS.get( "org.pentaho.helix.audit.roles" );
    assertNotNull( helix );
    assertNotNull( platform );
    assertEquals( "same additivity", platform.getAttribute( "additivity" ), helix.getAttribute( "additivity" ) );
    assertEquals( "same appenders", platform.getElementsByTagName( "AppenderRef" ).getLength()
      + platform.getElementsByTagName( "appender-ref" ).getLength(),
      helix.getElementsByTagName( "AppenderRef" ).getLength() + helix.getElementsByTagName( "appender-ref" ).getLength() );
  }

  @Test
  public void thePlatformsOwnAuditNamesStayKept() {
    for ( String name : new String[] { "org.pentaho.helix.audit.connectors", "org.pentaho.helix.audit.roles",
      "org.pentaho.helix.audit.grants", "org.pentaho.helix.audit.plugins", "org.pentaho.helix.audit.reports",
      "org.pentaho.helix.audit.legacy-samples" } ) {
      assertTrue( name + " is written at INFO", keepsInfo( name ) );
    }
  }

  /**
   * Audit loggers named before helix.audit.* existed: kept by exact name (people may filter on them). Studio Pipelines'
   * two are under its own package since CWBA-1140; the old org.pentaho.studio names went with CWBA-1393.
   */
  @Test
  public void olderAuditNamesAreKeptLikeThePlatformsOwn() {
    Element platform = LOGGERS.get( "org.pentaho.helix.audit.roles" );
    for ( String name : new String[] { "org.pentaho.platform.scheduler.connector.audit", "org.pentaho.platform.ai.audit",
      "org.pentaho.platform.connectors.audit", "com.crosswalkdata.studio.pipelines.approvals.audit",
      "com.crosswalkdata.studio.pipelines.ai.AuditLog" } ) {
      Element logger = LOGGERS.get( name );
      assertNotNull( name + " has its own logger", logger );
      assertTrue( name + " is written at INFO", keepsInfo( name ) );
      assertEquals( name + " additivity", platform.getAttribute( "additivity" ), logger.getAttribute( "additivity" ) );
      assertEquals( name + " appenders", 0, logger.getElementsByTagName( "AppenderRef" ).getLength()
        + logger.getElementsByTagName( "appender-ref" ).getLength() );
    }
  }

  @Test
  public void otherLibrariesStayQuiet() {
    assertEquals( "ERROR", rootLevel.toUpperCase() );
    assertFalse( "a name that only starts with the same letters keeps the root level", keepsInfo( "helix.auditor.x" ) );
  }
}
