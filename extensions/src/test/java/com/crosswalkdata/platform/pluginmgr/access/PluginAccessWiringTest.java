/* SPDX-FileCopyrightText: 2027 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.platform.pluginmgr.access;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

import javax.xml.parsers.DocumentBuilderFactory;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;

/**
 * CWBA-1425: the server publishes exactly one plugin access, the real one, under its class and its interface (the
 * filter and the file services ask for {@link PluginAccess}, the scheduler for {@code IPluginAccess}). The allow-all
 * stand-in of CWBA-1375 is gone, with its class and its logger line.
 */
public class PluginAccessWiringTest {

  private static final Path SYSTEM = Paths.get( "../assemblies/pentaho-solutions/src/main/resources/pentaho-solutions/system" );
  private static final Path LOG4J2 = Paths.get( "../assemblies/pentaho-war/src/main/webapp/WEB-INF/classes/log4j2.xml" );

  private static List<Element> beans() throws Exception {
    DocumentBuilderFactory f = DocumentBuilderFactory.newInstance();
    f.setNamespaceAware( true );
    NodeList list = f.newDocumentBuilder().parse( SYSTEM.resolve( "pentahoObjects.spring.xml" ).toFile() )
      .getElementsByTagNameNS( "*", "bean" );
    List<Element> out = new ArrayList<>();
    for ( int i = 0; i < list.getLength(); i++ ) {
      out.add( (Element) list.item( i ) );
    }
    return out;
  }

  @Test
  public void exactlyOnePluginAccessIsPublishedAndItIsTheRealOne() throws Exception {
    List<Element> access = new ArrayList<>();
    for ( Element bean : beans() ) {
      String c = bean.getAttribute( "class" );
      if ( c.startsWith( "com.crosswalkdata.platform.pluginmgr.access." ) && c.endsWith( "PluginAccess" ) ) {
        access.add( bean );
      }
    }
    assertEquals( 1, access.size() );
    Element bean = access.get( 0 );
    assertEquals( PluginAccess.class.getName(), bean.getAttribute( "class" ) );
    NodeList publish = bean.getElementsByTagNameNS( "*", "publish" );
    assertEquals( 1, publish.getLength() );
    assertEquals( "ALL", ( (Element) publish.item( 0 ) ).getAttribute( "as-type" ) );
  }

  @Test
  public void theAllowAllStandInIsGone() throws Exception {
    for ( Element bean : beans() ) {
      assertFalse( bean.getAttribute( "class" ).endsWith( "AllowAllPluginAccess" ) );
    }
    assertFalse( Files.readString( LOG4J2 ).contains( "AllowAllPluginAccess" ) );
    boolean present;
    try {
      Class.forName( "com.crosswalkdata.platform.pluginmgr.access.AllowAllPluginAccess" );
      present = true;
    } catch ( ClassNotFoundException e ) {
      present = false;
    }
    assertFalse( "the allow-all class is removed", present );
    assertTrue( Files.isRegularFile( LOG4J2 ) );
  }
}
